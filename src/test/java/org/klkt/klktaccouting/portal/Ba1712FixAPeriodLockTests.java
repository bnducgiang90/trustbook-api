package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-BA-1712 / FIX-A: posting and every other writer cannot slip past a period close running at the same time. */
@ScratchDatabaseTest
class Ba1712FixAPeriodLockTests {
    private static final List<String> CLOSERS = List.of(
            "portal_v2.period_change_v1", "portal_v2.review_period_v1", "commerce.book_period_v1");
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "95" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private Connection db;

    private static Connection open() throws SQLException {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        var connection = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        connection.setAutoCommit(false);
        try (Statement s = connection.createStatement()) { s.execute("set statement_timeout = '30s'"); }
        connection.commit();
        return connection;
    }

    @BeforeEach void start() throws Exception {
        db = open();
        execute(db, """
            insert into purchase.unit(mst,name) values ('%1$s','FIXA');
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','boss',true),('%1$s','author',false),('%1$s','reviewer',true);
            insert into purchase.period(mst,month,is_open) values ('%1$s','2026-01-01',true),('%1$s','2027-01-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values
                ('%1$s','boss','manager'),('%1$s','author','accountant'),('%1$s','reviewer','accountant');
            insert into portal_v2.unit_permission(mst,user_id,permission,granted_by) values ('%1$s','boss','voucher.reopen','boss');
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',2026,1),('%1$s',2027,1);
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['1111','1121','156','331','632']) code;
            insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai,updated_by)
                values ('%1$s','SUP1','0101234567','Supplier 1',true,true,1,'test');
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
                values ('%1$s','156','K1','G1','VT1','Vat tu 1','kg',10,100000,2026,1);
            insert into portal_v2.item_group(mst,code,name,created_by) values ('%1$s','G2','Group 2','boss');
            """.formatted(mst));
        db.commit();
    }

    @AfterEach void finish() throws Exception {
        pool.shutdownNow();
        pool.awaitTermination(40, TimeUnit.SECONDS);
        if (db == null) return;
        try (Connection connection = db) {
            connection.rollback();
            execute(connection, """
                do $$
                declare t record;
                begin
                    for pass in 1..3 loop
                        for t in select c.table_schema s, c.table_name n from information_schema.columns c
                            join information_schema.tables x using (table_schema, table_name)
                            where c.column_name='mst' and x.table_type='BASE TABLE'
                              and c.table_schema in ('public','portal_v2','purchase','commerce') loop
                            begin
                                execute format('delete from %%I.%%I where mst=%%L', t.s, t.n, '%s');
                            exception when others then null;
                            end;
                        end loop;
                    end loop;
                end $$
                """.formatted(mst));
            connection.commit();
        }
    }

    @Test void everyWriterWaitsWhileTheYearIsBeingClosed() throws Exception {
        String approved = approvedReceipt("2026-01-12");
        String reopenable = approvedReceipt("2026-01-13");
        String item = createItem();
        String renumberRun = UUID.randomUUID().toString();
        execute(db, """
            insert into portal_v2.renumber_run(id,mst,year,from_month,to_month,mode,reason,state,source_version,content_hash,expires_at,created_by)
            values ('%s','%s',2026,1,12,'number','x','approved','x','x',now()+interval '1 hour','boss')
            """.formatted(renumberRun, mst));
        db.commit();

        var writers = new java.util.LinkedHashMap<String, Call>();
        writers.put("submit", c -> call(c, "portal_v2.review_submit_v1", receipt(UUID.randomUUID().toString(), "2026-01-14")));
        writers.put("decide", c -> call(c, "portal_v2.review_decide_v1", decide(approved, 2, "post")));
        writers.put("reopen", c -> call(c, "portal_v2.review_reopen_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("id", reopenable).put("year", "2026").put("version", 2).put("reason", "x").put("requestId", UUID.randomUUID().toString())));
        writers.put("invoice", c -> call(c, "portal_v2.review_invoice_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("id", approved).put("year", "2026").put("line", 1).put("ngayHoaDon", "2026-01-12")));
        writers.put("direct", c -> call(c, "portal_v2.core_direct_prepare_v1", directReceipt("2026-01-20")));
        writers.put("purchase", c -> call(c, "purchase.change_v1", json.createObjectNode().put("uid", "author").put("username", "author")
                .put("mst", mst).put("month", "2026-01-01").put("id", UUID.randomUUID().toString()).put("version", 0).put("action", "SAVE")));
        writers.put("payment", c -> execute(c, "select purchase.pay('reviewer','%s','2026-01-01','%s','%s','2026-01-20',100,'1121')"
                .formatted(mst, UUID.randomUUID(), UUID.randomUUID())));
        writers.put("renumber", c -> call(c, "portal_v2.renumber_apply_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("id", renumberRun).put("requestId", UUID.randomUUID().toString()).put("version", 1)
                .put("sourceVersion", "x").put("reason", "x")));
        writers.put("itemOpening", c -> call(c, "portal_v2.item_opening_save_v1", itemOpening(item)));
        writers.put("opening", c -> {
            var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("year", "2026").put("tab", "accounts");
            p.putArray("rows");
            call(c, "portal_v2.opening_save_v1", p);
        });
        writers.put("cashEntry", c -> call(c, "commerce.book_lock_v1", json.createObjectNode().put("mst", mst)
                .put("year", 2026).put("month", "2026-01-01")));

        List<String> passed = new ArrayList<>();
        for (Map.Entry<String, Call> writer : writers.entrySet()) {
            try (Connection closing = open()) {
                closeLock(closing, 2026);
                Future<String> result = run(writer.getValue());
                if (!waits(result)) passed.add(writer.getKey() + " -> " + result.get());
                closing.rollback();
                result.get(20, TimeUnit.SECONDS);
            }
        }
        assertTrue(passed.isEmpty(), "Ran past a period close: " + passed);
    }

    @Test void movingADraftToAnotherYearWaitsForBothYears() throws Exception {
        String id = UUID.randomUUID().toString();
        call(db, "portal_v2.review_submit_v1", receipt(id, "2026-01-12"));
        execute(db, "update portal_v2.voucher_review set state='returned' where mst='" + mst + "'");
        db.commit();
        for (int year : new int[]{2026, 2027}) {
            try (Connection closing = open()) {
                closeLock(closing, year);
                Future<String> result = run(c -> call(c, "portal_v2.review_submit_v1",
                        receipt(id, "2027-01-12").put("version", 1)));
                assertTrue(waits(result), "did not wait for " + year);
                closing.rollback();
                result.get(20, TimeUnit.SECONDS);
            }
        }
    }

    /**
     * A second year lock taken after the first one can go against the ascending order, so a decision only ever
     * takes the lock of the working year, and then refuses a voucher that has left that year.
     */
    @Test void decideAndReopenLockOnlyTheWorkingYear() throws Exception {
        String approved = approvedReceipt("2026-01-12");
        execute(db, "update portal_v2.voucher_review set day='2025-12-20' where mst='" + mst + "'");
        db.commit();
        var reopen = json.createObjectNode().put("mst", mst).put("uid", "boss").put("id", approved).put("year", "2026")
                .put("version", 2).put("reason", "x").put("requestId", UUID.randomUUID().toString());
        try (Connection closing = open()) {
            closeLock(closing, 2025);
            for (Call writer : new Call[]{c -> call(c, "portal_v2.review_decide_v1", decide(approved, 2, "post")),
                    c -> call(c, "portal_v2.review_reopen_v1", reopen)}) {
                Future<String> result = run(writer);
                boolean waited = waits(result);
                if (waited) closing.rollback();
                assertEquals("fail:V0400", result.get(20, TimeUnit.SECONDS));
                assertFalse(waited, "waited for a year other than the working year");
            }
        }
    }

    @Test void everyClosingPathWaitsForAPostingAndThenSeesIt() throws Exception {
        for (String closer : CLOSERS) {
            String id = approvedReceipt("2026-01-12");
            try (Connection posting = open()) {
                call(posting, "portal_v2.review_decide_v1", decide(id, 2, "post"));
                Future<String> close = run(c -> call(c, closer, closeParams(closer)));
                assertTrue(waits(close), closer + " did not wait for the posting");
                posting.commit();
                assertEquals("fail:V0409", close.get(20, TimeUnit.SECONDS), closer);
            }
            clearPeriod();
        }
    }

    @Test void postingWaitsForEveryClosingPathAndThenIsRefused() throws Exception {
        for (String closer : CLOSERS) {
            String id = approvedReceipt("2026-01-12");
            try (Connection closing = open()) {
                call(closing, closer, closeParams(closer));
                Future<String> post = run(c -> call(c, "portal_v2.review_decide_v1", decide(id, 2, "post")));
                assertTrue(waits(post), "posting did not wait for " + closer);
                closing.commit();
                assertEquals("fail:V0400", post.get(20, TimeUnit.SECONDS), closer);
            }
            clearPeriod();
        }
    }

    @Test void thirtyRacesPerClosingPathNeverLetBothThrough() throws Exception {
        for (String closer : CLOSERS) {
            int posted = 0, closed = 0;
            for (int i = 0; i < 30; i++) {
                String id = approvedReceipt("2026-01-12");
                var barrier = new CyclicBarrier(2);
                // Each side gets a head start in turn so both orders happen.
                long postDelay = i % 2 == 0 ? 0 : 5 + i, closeDelay = i % 2 == 0 ? 5 + i : 0;
                Future<String> post = run(c -> {
                    barrier.await();
                    Thread.sleep(postDelay);
                    call(c, "portal_v2.review_decide_v1", decide(id, 2, "post"));
                });
                Future<String> close = run(c -> {
                    barrier.await();
                    Thread.sleep(closeDelay);
                    call(c, closer, closeParams(closer));
                });
                String p = post.get(30, TimeUnit.SECONDS), l = close.get(30, TimeUnit.SECONDS);
                if (p.equals("ok")) posted++;
                if (l.equals("ok")) closed++;
                assertTrue(p.equals("ok") != l.equals("ok"), closer + " run " + i + ": post=" + p + " close=" + l);
                assertTrue(p.equals("ok") || p.equals("fail:V0400"), p);
                assertTrue(l.equals("ok") || l.equals("fail:V0409"), l);
                clearPeriod();
            }
            System.out.println("race " + closer + ": posted=" + posted + " closed=" + closed);
        }
    }

    @Test void costApplyWaitingForAnOpeningEditDoesNotDeadlock() throws Exception {
        var preview = call(db, "portal_v2.cost_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("from", "2026-01-01").put("to", "2026-01-31"));
        db.commit();
        var apply = json.createObjectNode().put("mst", mst).put("uid", "boss").put("id", preview.get("id").asText())
                .put("requestId", UUID.randomUUID().toString()).put("version", 1)
                .put("sourceVersion", preview.get("sourceVersion").asText());
        try (Connection editing = open()) {
            execute(editing, "select portal_v2.period_write_lock('" + mst + "', date '2026-01-01')");
            Future<String> applied = run(c -> call(c, "portal_v2.cost_apply_v1", apply));
            assertTrue(waits(applied));
            execute(editing, "select portal_v2.invalidate_cost_previews('" + mst + "', 2026)");
            editing.commit();
            assertEquals("fail:V0409", applied.get(20, TimeUnit.SECONDS));
        }
    }

    private interface Call {
        void run(Connection connection) throws Exception;
    }

    /** Runs on its own connection and transaction; "ok", or "fail:SQLSTATE". */
    private Future<String> run(Call body) {
        return pool.submit(() -> {
            try (Connection c = open()) {
                try {
                    body.run(c);
                    c.commit();
                    return "ok";
                } catch (SQLException e) {
                    c.rollback();
                    return "fail:" + e.getSQLState();
                }
            }
        });
    }

    private static boolean waits(Future<String> future) throws Exception {
        try {
            future.get(700, TimeUnit.MILLISECONDS);
            return false;
        } catch (TimeoutException expected) {
            return true;
        }
    }

    private void closeLock(Connection c, int year) throws SQLException {
        execute(c, "select pg_advisory_xact_lock(hashtextextended(concat_ws('|','cost','" + mst + "','" + year + "'),0))");
    }

    private String approvedReceipt(String day) throws Exception {
        String id = UUID.randomUUID().toString();
        call(db, "portal_v2.review_submit_v1", receipt(id, day));
        call(db, "portal_v2.review_decide_v1", decide(id, 1, "approve"));
        db.commit();
        return id;
    }

    private ObjectNode receipt(String id, String day) {
        var req = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", day.substring(0, 4))
                .put("id", id).put("day", day).put("kind", "phieunhapvattucongcu").put("title", "Nhap");
        var payload = req.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "Supplier 1");
        payload.putArray("entries").addObject().put("debit", "156").put("credit", "331").put("amount", 100);
        payload.putArray("stockIn").addObject().put("maKhoNhap", "K1").put("maVatTu", "VT1").put("tkNhap", "156")
                .put("soLuong", "1").put("thanhTien", "100").put("dongHachToan", "1");
        return req;
    }

    private ObjectNode directReceipt(String day) {
        var req = receipt(UUID.randomUUID().toString(), day);
        req.put("sourceId", UUID.randomUUID().toString());
        return req;
    }

    private ObjectNode decide(String id, int version, String action) {
        return json.createObjectNode().put("mst", mst).put("uid", "reviewer").put("id", id).put("year", "2026")
                .put("version", version).put("action", action).put("validReason", true);
    }

    private ObjectNode closeParams(String closer) {
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("month", "2026-01-01").put("reason", "Close");
        if (closer.endsWith("period_change_v1")) p.put("locked", true);
        else if (closer.endsWith("review_period_v1")) p.put("open", false);
        else p.put("locked", true).put("mode", "enterprise");
        return p;
    }

    /** Reopens January and drops the pending cost markers so the next round starts clean. */
    private void clearPeriod() throws SQLException {
        execute(db, """
            delete from portal_v2.period_lock where mst='%1$s';
            update purchase.period set is_open=true where mst='%1$s';
            delete from portal_v2.cost_dirty where mst='%1$s';
            """.formatted(mst));
        db.commit();
    }

    private String createItem() throws Exception {
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("code", "VT2").put("name", "Item VT2")
                .put("groupId", "G2").put("uom", "cai").put("requestId", UUID.randomUUID().toString());
        p.putArray("accounts").add("156");
        return call(db, "portal_v2.item_create_v1", p).get("id").asText();
    }

    private ObjectNode itemOpening(String itemId) {
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("warehouse", "K1")
                .put("itemId", itemId).put("year", 2026);
        p.putArray("balances").addObject().put("account", "156").put("qty", "1").put("amount", "1").put("confirmed", true);
        return p;
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) { s.execute(sql); }
    }

    /** Calls a cursor procedure and returns its first row (an empty object when it has none). */
    private ObjectNode call(Connection c, String proc, ObjectNode params) throws SQLException {
        try (var st = c.prepareStatement("call " + proc + "(?::text,'fixa'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var row = json.createObjectNode();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("fetch all from fixa")) {
            var meta = rs.getMetaData();
            if (rs.next()) {
                for (int i = 1; i <= meta.getColumnCount(); i++) row.put(meta.getColumnLabel(i), rs.getString(i));
            }
        }
        execute(c, "close fixa");
        return row;
    }
}
