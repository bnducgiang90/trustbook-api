package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
class VoucherNumberingDatabaseTests {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    private final String mst = "99" + ThreadLocalRandom.current().nextInt(10000000, 99999999);

    private String number(String tenant, int year, String code, String source) {
        return jdbc.queryForObject("select portal_v2.next_voucher_number(?,?,?,'voucher_review',?)",
                String.class, tenant, year, code, source);
    }

    @Test @Transactional
    void independentCountersAndLiteralHistoricalSeeds() {
        jdbc.update("""
            insert into public.tblchungtu_hdr(mst,id,kyhieu_ct,ngay_ct,stt_gs,loai_chungtu)
            select ?, ? || n, num, day::date, stt, kind from (values
            (1,'PC25-12','2025-01-01',4,'PC'),(2,'TS+25-3','2025-01-01',5,'TS+'),
            (3,'TS25-99','2025-01-01',6,'TS+'),(4,'PC25-99','2024-01-01',100,'PC'),
            (5,'PT25-11','2025-01-01',7,'PT'),(6,'PT25-11','2025-01-01',8,'PT')
            ) as t(n,num,day,stt,kind)
            """, mst, mst);
        assertEquals("TT", jdbc.queryForObject("select portal_v2.voucher_kind_code('tangtaisan')", String.class));
        assertEquals("PC25-13", number(mst,2025,"PC","a"));
        assertEquals("TS+25-4", number(mst,2025,"TS+","b"));
        assertEquals("PT25-12", number(mst,2025,"PT","c"));
        assertEquals("PC26-1", number(mst,2026,"PC","d"));
        assertEquals("PC26-2", number(mst,2026,"PC","e"));
        assertEquals("PC25-1", number(mst+"001",2025,"PC","a"));
        assertEquals(9, jdbc.queryForObject("select portal_v2.next_book_stt(?,2025)", Integer.class,mst));
        assertEquals(1, jdbc.queryForObject("select portal_v2.next_book_stt(?,2026)", Integer.class,mst));
        assertEquals(2, jdbc.queryForObject("select count(*) from public.tblchungtu_hdr where mst=? and kyhieu_ct='PT25-11'",Integer.class,mst));
    }

    @Test void simultaneousIssuanceAndDuplicateDelivery() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (boolean duplicate : List.of(true,false)) {
                CountDownLatch ready = new CountDownLatch(2), start = new CountDownLatch(1);
                List<Future<String>> results = new ArrayList<>();
                for (String id : duplicate ? List.of("a","a") : List.of("b","c")) {
                    results.add(pool.submit(() -> {
                        ready.countDown();
                        assertTrue(start.await(10,TimeUnit.SECONDS));
                        return number(mst,2026,"PC",id);
                    }));
                }
                assertTrue(ready.await(10,TimeUnit.SECONDS));
                start.countDown();
                Set<String> issued = new HashSet<>();
                for (var result : results) issued.add(result.get(15,TimeUnit.SECONDS));
                assertEquals(duplicate ? Set.of("PC26-1") : Set.of("PC26-2","PC26-3"), issued);
            }
        } finally {
            pool.shutdownNow();
            // Scratch owner only. Remove the committed rows for this randomized fixture.
            jdbc.update("delete from portal_v2.voucher_number_registry where mst=?",mst);
            jdbc.update("delete from portal_v2.voucher_counter where mst=?",mst);
        }
    }

    @Test @Transactional
    void repeatedUpgradeAndRollback() throws Exception {
        for (int pass=0; pass<2; pass++) {
            for (String file : List.of("purchase-ledger","uat-workflow","portal-voucher-numbering-v1",
                    "portal-review-v1","purchase-api-v1","grants")) runScript(file);
            assertEquals(3, jdbc.queryForObject("""
                select count(*) from pg_trigger where tgname in
                ('period_number_guard','review_number_guard','receipt_number_guard')
                """,Integer.class));
            assertTrue(jdbc.queryForObject("""
                select bool_and(prosrc like '%next_book_stt%') from pg_proc
                where proname in ('post_voucher','post_receipt','pay') and pronamespace in
                ('portal_v2'::regnamespace,'purchase'::regnamespace)
                """,Boolean.class));
        }
        runScript("rollback/portal-voucher-numbering-v1-rollback");
        assertEquals(0,jdbc.queryForObject("select count(*) from pg_trigger where tgname='period_number_guard'",Integer.class));
    }

    private void runScript(String file) throws Exception {
        // Keep DDL and grants inside the test's rollback boundary, including the rollback script.
        String sql = Files.readString(Path.of("src/main/resources/db/"+file+".sql"))
                .replaceAll("(?im)^(BEGIN|COMMIT);[ \\t]*\\r?$","")
                .replace(":\"app_role\"","CURRENT_USER");
        jdbc.execute(sql);
    }

    private String scalar(Connection c, String sql, Object... args) throws SQLException {
        try (var statement = c.prepareStatement(sql)) {
            for (int i=0;i<args.length;i++) statement.setObject(i+1,args[i]);
            try (var rows=statement.executeQuery()) {
                assertTrue(rows.next(),sql);
                return rows.getString(1);
            }
        }
    }

    private JsonNode review(Connection c, String proc, JsonNode input) throws Exception {
        try (var call=c.prepareStatement("call portal_v2."+proc+"(?, 'decision')")) {
            call.setString(1,input.toString());
            call.execute();
        }
        try (var st=c.createStatement(); var row=st.executeQuery("fetch next from decision")) {
            assertTrue(row.next());
            var result=mapper.createObjectNode();
            for (int i=1;i<=row.getMetaData().getColumnCount();i++)
                result.put(row.getMetaData().getColumnLabel(i),row.getString(i));
            return result;
        } finally {
            try (var close=c.createStatement()) { close.execute("close decision"); }
        }
    }

    private JsonNode decide(Connection c, UUID id, int version, String action) throws Exception {
        var input=mapper.createObjectNode().put("mst",mst).put("id",id.toString()).put("year",2026)
                .put("uid",action.equals("sign") ? "signer" : "admin").put("action",action)
                .put("version",version).put("validReason",true);
        var result=review(c,"review_decide_v1",input);
        assertEquals(6,result.size());
        assertEquals(version+1,result.path("version").asInt());
        if (!action.equals("return")) assertEquals(result,review(c,"review_decide_v1",input));
        return result;
    }

    private void fixture(Connection c) throws SQLException {
        try (var st=c.createStatement()) {
            st.execute("""
                insert into purchase.unit values ('%1$s','B2');
                insert into purchase.period values ('%1$s','2026-01-01',true);
                insert into purchase.member values ('admin','%1$s',true),('author','%1$s',false),('signer','%1$s',true);
                insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0 from (values ('156'),('331'),('1121')) t(code);
                insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai,updated_by)
                values ('%1$s','%1$s','%1$s','B2',false,true,1,'test');
                insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,trang_thai)
                values ('%1$s','156','K','G','A','B2','kg',0,0,1)
                """.formatted(mst));
        }
    }

    private String change(Connection c, UUID id, String action, int version) throws SQLException {
        String body="""
                {"date":"2026-01-02","supplier":"%s","series":"B2","invoice":"1","invoiceDate":"2026-01-02",
                 "note":"B2","lines":[{"account":"156","warehouse":"K","group":"G","sku":"A","qty":1,"price":100,"vat":0}]}
                """.formatted(mst);
        String actor=Set.of("SAVE","SUBMIT").contains(action) ? "author" : "admin";
        return scalar(c,"select purchase.change_receipt(?,?,?,'2026-01-01',?,?,?,?::jsonb,'B2')",
                actor,actor,mst,id,version,action,body);
    }

    private void blocked(Connection c,String sql,String state) throws Exception {
        Savepoint before=c.setSavepoint();
        try (var st=c.createStatement()) {
            assertEquals(state,assertThrows(SQLException.class,()->st.execute(sql)).getSQLState());
        } finally {
            c.rollback(before);
        }
    }

    @Test void approvalSignatureFailedPostingAndBackdatedPurchaseShareOneBook() throws Exception {
        try (Connection c=dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (var st=c.createStatement()) {
                fixture(c);
                UUID id=UUID.randomUUID(), receipt=UUID.randomUUID();
                var input=mapper.createObjectNode().put("mst",mst).put("uid","author").put("year",2026)
                        .put("id",id.toString()).put("day","2026-01-15").put("kind","phieunhapvattucongcu").put("title","B2");
                input.putObject("payload").put("currency","VND").putObject("header").put("tenDonVi","B2");
                ((com.fasterxml.jackson.databind.node.ObjectNode) input.get("payload")).putArray("entries").addObject().put("debit","156").put("credit","331").put("amount",100);
                var pending=review(c,"review_submit_v1",input);
                assertTrue(pending.required("voucher_number").isNull());
                assertTrue(decide(c,id,1,"return").required("stt_gs").isNull());
                review(c,"review_submit_v1",input);
                UUID draft=UUID.randomUUID();
                assertEquals("1",change(c,draft,"SAVE",0));
                assertEquals(1,st.executeUpdate("delete from purchase.receipt where id='"+draft+"' and voucher_number is null and stt_gs is null"));
                assertEquals("0",scalar(c,"select count(*) from portal_v2.voucher_counter where mst=?",mst));

                st.execute("insert into portal_v2.voucher_signer values ('"+mst+"','signer')");
                st.execute("update portal_v2.voucher_review set signing_required=true where id='"+id+"'");
                assertTrue(decide(c,id,3,"approve").required("voucher_number").isNull());
                var signed=decide(c,id,4,"sign");
                assertEquals("PN26-1",signed.path("voucher_number").asText());
                assertTrue(signed.required("stt_gs").isNull());

                // Fail account validation after the header insert. Retry with the original approved voucher.
                st.execute("update public.tbldmtaikhoan set trang_thai=0 where mst='"+mst+"' and sohieutk='156'");
                Savepoint before=c.setSavepoint();
                assertEquals("V0400",assertThrows(SQLException.class,()->decide(c,id,5,"post")).getSQLState());
                c.rollback(before);
                assertEquals("PN26-1",scalar(c,"select voucher_number from portal_v2.voucher_review where id=?",id));
                assertEquals("0",scalar(c,"select count(*) from public.tblchungtu_hdr where mst=?",mst));
                st.execute("update public.tbldmtaikhoan set trang_thai=1 where mst='"+mst+"' and sohieutk='156'");
                var posted=decide(c,id,5,"post");
                assertEquals("PN26-1",posted.path("voucher_number").asText());
                assertEquals(1,posted.path("stt_gs").asInt());
                assertTrue(posted.path("header_id").asText().startsWith("TBV"));

                assertEquals("1",change(c,receipt,"SAVE",0));
                assertEquals("2",change(c,receipt,"SUBMIT",1));
                for (int i=0;i<2;i++) assertEquals("3",change(c,receipt,"APPROVE",2));
                assertEquals("PN26-2",scalar(c,"select voucher_number from purchase.receipt where id=?",receipt));
                for (int i=0;i<2;i++) assertEquals("4",change(c,receipt,"POST",3));
                assertEquals("PN26-2/2",scalar(c,"select voucher_number||'/'||stt_gs from purchase.receipt where id=?",receipt));
                UUID payment=UUID.randomUUID();
                String pay="select purchase.pay('admin',?,'2026-01-01',?,?,'2026-01-03',50,'1121')";
                String header=scalar(c,pay,mst,receipt,payment);
                assertTrue(header.startsWith("PC"));
                assertEquals(header,scalar(c,pay,mst,receipt,payment));
                assertEquals("UNC26-1/3",scalar(c,"select kyhieu_ct||'/'||stt_gs from public.tblchungtu_hdr where mst=? and id=?",mst,header));
                assertEquals("3",scalar(c,"""
                    select count(distinct l.stt_gs) from public.tblgiaodich_taikhoan l
                    join public.tblchungtu_hdr h on h.id=l.hdr_id and h.mst=l.mst and h.stt_gs=l.stt_gs where l.mst=?
                    """,mst));

                for (String table : List.of("portal_v2.voucher_review","purchase.receipt"))
                    for (String col : List.of("voucher_number","header_id","stt_gs"))
                        blocked(c,"update "+table+" set "+col+"=null where mst='"+mst+"'","TBLCK");
                for (boolean locked : List.of(false,true)) {
                    if (locked) st.execute("insert into portal_v2.period_lock(mst,month,locked_by) values ('"+mst+"','2026-01-01','admin')");
                    for (String assignment : List.of("mst='changed'","id='changed'","kyhieu_ct='new'","stt_gs=99"))
                        blocked(c,"update public.tblchungtu_hdr set "+assignment+" where mst='"+mst+"'","TBLCK");
                }
            } finally {
                c.rollback();
            }
        }
    }

    @Test void historicalApprovedReceiptAndSingleStepReview() throws Exception {
        try (Connection c=dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (var st=c.createStatement()) {
                fixture(c);
                UUID old=UUID.randomUUID(), id=UUID.randomUUID();
                change(c,old,"SAVE",0);
                st.execute("update purchase.receipt set status='APPROVED' where id='"+old+"'");
                assertNull(scalar(c,"select purchase.workspace('admin',?,'2026-01-01')#>>'{docs,0,voucher_number}'",mst));
                change(c,old,"POST",1);
                assertEquals("PN26-1",scalar(c,"select voucher_number from purchase.receipt where id=?",old));
                st.execute("""
                    insert into portal_v2.voucher_review(mst,id,author,day,kind,title,payload,state,version,history)
                    values ('%s','%s','author','2026-01-04','phieuchitienmat','B2','{}','pending',1,'[]')
                    """.formatted(mst,id));
                assertEquals("PC26-1",decide(c,id,1,"approve").path("voucher_number").asText());
                blocked(c,"select portal_v2.next_book_stt('',2026)","22023");
                blocked(c,"select portal_v2.next_voucher_number('x',2026,'?','voucher_review','x')","22023");
            } finally {
                c.rollback();
            }
        }
    }
}
