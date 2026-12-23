package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.voucher.VoucherErrors;

import java.sql.*;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-BA-1712 / TASK-C2-BE acceptance tests (WH01-06, R3-13, R3-14) on isolated trustbook_agent_test. */
@ScratchDatabaseTest
class Ba1712C2DatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "96" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private Connection db;
    private boolean committed;

    private static Connection open() throws SQLException {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        var c = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        c.setAutoCommit(false);
        return c;
    }

    @BeforeEach void start() throws Exception {
        db = open();
        execute("""
            insert into purchase.unit(mst,name) values ('%1$s','C2');
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',2026,1);
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','maker',false),('%1$s','reviewer',true);
            insert into purchase.period(mst,month,is_open) values
                ('%1$s','2026-01-01',true),('%1$s','2026-02-01',true),('%1$s','2027-01-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values
                ('%1$s','boss','manager'),('%1$s','maker','accountant'),('%1$s','viewer','accountant');
            insert into portal_v2.unit_permission(mst,user_id,permission,granted_by) values
                ('%1$s','maker','item.write','boss');
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['1331','152','156','331','511','632']) code;
            insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai,updated_by)
                values ('%1$s','SUP1','0109998887','NCC 1',true,true,1,'test');
            insert into portal_v2.item_group(mst,code,name,created_by) values ('%1$s','G1','Nhom 1','boss');
            """.formatted(mst));
    }

    @AfterEach void finish() throws Exception {
        if (db == null) return;
        try (Connection c = db) {
            c.rollback();
            if (committed) cleanup();
        }
    }

    private void cleanup() throws SQLException {
        execute("""
            do $$
            declare t record;
            begin
                for pass in 1..3 loop
                    for t in select c.table_schema s, c.table_name n from information_schema.columns c
                        join information_schema.tables x using (table_schema, table_name)
                        where c.column_name='mst' and x.table_type='BASE TABLE' and c.table_schema in ('public','portal_v2','purchase') loop
                        begin
                            execute format('delete from %%I.%%I where mst=%%L', t.s, t.n, '%s');
                        exception when others then null;
                        end;
                    end loop;
                end loop;
            end $$
            """.formatted(mst));
        db.commit();
    }

    private void execute(String sql) throws SQLException {
        try (Statement s = db.createStatement()) { s.execute(sql); }
    }

    private String scalar(String sql) throws SQLException {
        try (Statement s = db.createStatement(); ResultSet r = s.executeQuery(sql)) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    private ArrayNode call(Connection conn, String proc, ObjectNode params) throws Exception {
        try (var st = conn.prepareStatement("call " + proc + "(?::text,'c2'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("fetch all from c2")) {
            var meta = rs.getMetaData();
            while (rs.next()) {
                var row = rows.addObject();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    String name = meta.getColumnLabel(i), type = meta.getColumnTypeName(i), text = rs.getString(i);
                    if (text == null) row.putNull(name);
                    else if (type.startsWith("json")) row.set(name, json.readTree(text));
                    else if (type.equals("bool")) row.put(name, rs.getBoolean(i));
                    else if (type.equals("int4") || type.equals("int8")) row.put(name, rs.getLong(i));
                    else row.put(name, text);
                }
            }
        }
        try (Statement st = conn.createStatement()) { st.execute("close c2"); }
        return rows;
    }

    private JsonNode one(String proc, ObjectNode params) throws Exception {
        var rows = call(db, proc, params);
        assertEquals(1, rows.size(), proc);
        return rows.get(0);
    }

    private ObjectNode fails(String proc, ObjectNode params) throws Exception {
        Savepoint sp = db.setSavepoint();
        SQLException ex = assertThrows(SQLException.class, () -> call(db, proc, params));
        db.rollback(sp);
        var resp = new VoucherErrors().database(ex);
        return ((ObjectNode) resp.getBody()).put("status", resp.getStatusCode().value());
    }

    @Test void itemQuickAddPermissionsDistinctCodesAndIdempotentLegacyMigration() throws Exception {
        // WH01, WH02, WH03: '1' vs '01' never merge; unauthorized user creates 0; repeat legacy migration creates 0 dupes
        var noPerm = json.createObjectNode().put("mst", mst).put("uid", "viewer").put("code", "01")
                .put("name", "Hang 01").put("groupId", "G1").put("uom", "kg").put("requestId", UUID.randomUUID().toString());
        noPerm.putArray("accounts").add("156");
        assertEquals(403, fails("portal_v2.item_create_v1", noPerm).get("status").asInt());

        var c1 = noPerm.deepCopy().put("uid", "maker").put("code", "01").put("requestId", UUID.randomUUID().toString());
        var item01 = one("portal_v2.item_create_v1", c1);
        assertEquals("01", item01.get("code").asText());
        assertFalse(item01.get("openingKnown").asBoolean());

        var c2 = noPerm.deepCopy().put("uid", "maker").put("code", "1").put("name", "Hang 1").put("requestId", UUID.randomUUID().toString());
        var item1 = one("portal_v2.item_create_v1", c2);
        assertEquals("1", item1.get("code").asText());
        assertNotEquals(item01.get("id").asText(), item1.get("id").asText());

        // Duplicate code returns 409 item_exists
        var dup = noPerm.deepCopy().put("uid", "maker").put("code", "01").put("requestId", UUID.randomUUID().toString());
        var dupErr = fails("portal_v2.item_create_v1", dup);
        assertEquals(409, dupErr.get("status").asInt());
        assertEquals("item_exists", dupErr.get("code").asText());

        // Legacy migration with warehouse '1' vs '01', run twice -> 0 duplicates
        execute("""
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
            values ('%1$s','156','1','G1','VT9','Vat tu 9','cai',5,50000,2026,1),
                   ('%1$s','156','01','G1','VT9','Vat tu 9','cai',3,30000,2026,1);
            """.formatted(mst));
        var m1 = one("portal_v2.item_migrate_legacy_v1", json.createObjectNode().put("mst", mst).put("uid", "boss"));
        assertEquals(2, m1.get("migrated").asInt());
        one("portal_v2.item_migrate_legacy_v1", json.createObjectNode().put("mst", mst).put("uid", "boss"));
        assertEquals("1", scalar("select count(*) from portal_v2.item where mst='" + mst + "' and code='VT9'"));
        assertEquals("2", scalar("select count(*) from portal_v2.item_opening where mst='" + mst + "' and year=2026 and warehouse in ('1','01')"));
    }

    @Test void concurrentQuickAddCreatesExactlyOneItemCard() throws Exception {
        // WH03 concurrency: 2 simultaneous creates for same code -> 1 wins, 1 gets 409 item_exists
        db.commit();
        committed = true;
        var barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> task = () -> {
                try (Connection c = open()) {
                    barrier.await();
                    var p = json.createObjectNode().put("mst", mst).put("uid", "maker").put("code", "RACE01")
                            .put("name", "Race Item").put("groupId", "G1").put("uom", "kg")
                            .put("requestId", UUID.randomUUID().toString());
                    p.putArray("accounts").add("156");
                    try {
                        call(c, "portal_v2.item_create_v1", p);
                        c.commit();
                        return "ok";
                    } catch (SQLException e) {
                        c.rollback();
                        return "err:" + e.getSQLState();
                    }
                }
            };
            Future<String> f1 = pool.submit(task);
            Future<String> f2 = pool.submit(task);
            String r1 = f1.get(15, TimeUnit.SECONDS);
            String r2 = f2.get(15, TimeUnit.SECONDS);
            assertTrue((r1.equals("ok") && r2.equals("err:V0409")) || (r2.equals("ok") && r1.equals("err:V0409")),
                    "Expected 1 ok and 1 V0409, got " + r1 + " / " + r2);
            assertEquals("1", scalar("select count(*) from portal_v2.item where mst='" + mst + "' and code='RACE01'"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void unifiedOpeningBalancesYearScopedLockAndCostDirtyOnPostMovementEdit() throws Exception {
        // WH05, R3-13, R3-14
        var create = json.createObjectNode().put("mst", mst).put("uid", "boss").put("code", "VT100")
                .put("name", "Vat tu 100").put("groupId", "G1").put("uom", "cai").put("requestId", UUID.randomUUID().toString());
        create.putArray("accounts").add("156").add("152");
        var item = one("portal_v2.item_create_v1", create);
        String itemId = item.get("id").asText();

        // Separate opening permission: maker has item.write ONLY, NOT item.opening.write -> 403
        var opMaker = json.createObjectNode().put("mst", mst).put("uid", "maker").put("warehouse", "K1")
                .put("itemId", itemId).put("year", 2026);
        opMaker.putArray("balances").addObject().put("account", "156").put("qty", "0").put("amount", "0").put("confirmed", true);
        assertEquals(403, fails("portal_v2.item_opening_save_v1", opMaker).get("status").asInt());

        // Boss saves confirmed 0 on K1/2026 and non-zero on K2/2026; K3 remains undeclared
        var opBoss = opMaker.deepCopy().put("uid", "boss");
        one("portal_v2.item_opening_save_v1", opBoss);
        var searchK1 = call(db, "portal_v2.item_search_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("warehouse", "K1").put("date", "2026-01-15").put("q", "VT100"));
        assertTrue(searchK1.get(0).get("openingKnown").asBoolean());
        assertEquals("0", searchK1.get(0).get("available").asText());
        var searchK3 = call(db, "portal_v2.item_search_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("warehouse", "K3").put("date", "2026-01-15").put("q", "VT100"));
        assertFalse(searchK3.get(0).get("openingKnown").asBoolean());

        // R3-13: C180 opening_save_v1 writes ONLY to portal_v2.item_opening (0 rows in legacy tbldmvattu_hanghoa)
        var c180 = json.createObjectNode().put("mst", mst).put("uid", "boss").put("year", 2026).put("tab", "stock");
        c180.putArray("rows").addObject().put("code", "VT100").put("warehouse", "K2").put("account", "156")
                .put("x", 10).put("y", 100000).put("confirmed", true);
        one("portal_v2.opening_save_v1", c180);
        assertEquals("0", scalar("select count(*) from public.tbldmvattu_hanghoa where mst='" + mst + "' and ma_vattu='VT100'"));
        var rows2026 = call(db, "portal_v2.opening_rows_v1", json.createObjectNode().put("mst", mst).put("uid", "boss").put("year", 2026).put("tab", "stock"));
        assertEquals(2, rows2026.size());

        // R3-14: Lock year 2026 -> 2026 blocked, 2027 still editable!
        one("portal_v2.opening_change_v1", json.createObjectNode().put("mst", mst).put("uid", "boss").put("year", 2026).put("locked", true));
        assertEquals("opening_locked", fails("portal_v2.item_opening_save_v1", opBoss).get("code").asText());
        var op2027 = opBoss.deepCopy().put("year", 2027);
        one("portal_v2.item_opening_save_v1", op2027); // succeeds for 2027!

        // Unlock 2026, insert a movement in 2026, edit opening -> marks cost_dirty from 2026-01-01!
        one("portal_v2.opening_change_v1", json.createObjectNode().put("mst", mst).put("uid", "boss").put("year", 2026).put("locked", false).put("reason", "Dieu chinh ton dau"));
        execute("""
            insert into public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('MOV1','%1$s','HDR1','2026-01-20','156','K1','VT100',5,1000,5000);
            """.formatted(mst));
        var editAfterMove = json.createObjectNode().put("mst", mst).put("uid", "boss").put("warehouse", "K1")
                .put("itemId", itemId).put("year", 2026).put("version", 1);
        editAfterMove.putArray("balances").addObject().put("account", "156").put("qty", "2").put("amount", "2000").put("confirmed", true);
        one("portal_v2.item_opening_save_v1", editAfterMove);
        assertEquals("2026-01-01", scalar("select dirty_from::text from portal_v2.cost_dirty where mst='" + mst + "' and year=2026 and warehouse='K1' and item_code='VT100' and account='156'"));
    }

    @Test void purchaseNonDeductibleVatAddsToStockAndPostsZeroTo1331() throws Exception {
        // WH06: Purchase 1,000,000 VAT 10% non-deductible -> stock 1,100,000, Debit 156 = 1,100,000, Debit 1331 = 0
        execute("""
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
            values ('%1$s','156','K1','G1','SKU1','Hang 1','cai',0,0,2026,1);
            """.formatted(mst));
        String docId = UUID.randomUUID().toString();
        var draft = json.createObjectNode().put("date", "2026-01-15").put("invoiceDate", "2026-01-15")
                .put("supplier", "SUP1").put("series", "1C26T").put("invoice", "000999").put("note", "WH06");
        draft.putArray("lines").addObject().put("sku", "SKU1").put("account", "156").put("warehouse", "K1")
                .put("group", "G1").put("qty", 10).put("price", 100000).put("vat", 10).put("nonDeductible", true);

        var save = json.createObjectNode().put("uid", "maker").put("username", "maker").put("mst", mst)
                .put("month", "2026-01-01").put("id", docId).put("version", 0).put("action", "SAVE");
        save.set("draft", draft);
        one("purchase.change_v1", save);
        one("purchase.change_v1", json.createObjectNode().put("uid", "maker").put("username", "maker").put("mst", mst)
                .put("month", "2026-01-01").put("id", docId).put("version", 1).put("action", "SUBMIT"));
        one("purchase.change_v1", json.createObjectNode().put("uid", "reviewer").put("username", "reviewer").put("mst", mst)
                .put("month", "2026-01-01").put("id", docId).put("version", 2).put("action", "APPROVE"));
        one("purchase.change_v1", json.createObjectNode().put("uid", "reviewer").put("username", "reviewer").put("mst", mst)
                .put("month", "2026-01-01").put("id", docId).put("version", 3).put("action", "POST"));

        String hdrId = scalar("select header_id from purchase.receipt where id='" + docId + "'");
        assertEquals("1100000", scalar("select thanh_tien::bigint::text from public.tblchungtu_dtl_nhapvattu where mst='" + mst + "' and hdr_id='" + hdrId + "'"));
        assertEquals("0", scalar("select count(*) from public.tblchungtu_dtl_hachtoan where mst='" + mst + "' and hdr_id='" + hdrId + "' and tk_no='1331'"));
        assertEquals("1100000", scalar("select so_tien::bigint::text from public.tblchungtu_dtl_hachtoan where mst='" + mst + "' and hdr_id='" + hdrId + "' and tk_no='156'"));
        assertEquals("t", scalar("select khong_khau_tru from public.tblchungtu_dtl_hoadon where mst='" + mst + "' and hdr_id='" + hdrId + "'"));
    }
}
