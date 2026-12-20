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
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-BA-1712 / TASK-C3-BE acceptance tests (GV01-GV10, R3-16) against isolated trustbook_agent_test. */
@ScratchDatabaseTest
class Ba1712C3DatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "95" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private Connection db;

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
            insert into purchase.unit(mst,name) values ('%1$s','C3');
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','boss',true),('%1$s','staff',false);
            insert into purchase.period(mst,month,is_open) values ('%1$s','2026-01-01',true),('%1$s','2026-02-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager'),('%1$s','staff','accountant');
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',2026,1);
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['152','156','1561','1562','632']) code;
            insert into portal_v2.item_group(mst,code,name,created_by) values ('%1$s','G1','Group 1','boss');
            """.formatted(mst));
    }

    @AfterEach void finish() throws Exception {
        if (db != null) try (Connection c = db) { c.rollback(); }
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

    private ArrayNode call(String proc, ObjectNode params) throws Exception {
        try (var st = db.prepareStatement("call " + proc + "(?::text,'c3'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("fetch all from c3")) {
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
        execute("close c3");
        return rows;
    }

    private JsonNode one(String proc, ObjectNode params) throws Exception {
        var rows = call(proc, params);
        assertEquals(1, rows.size(), proc);
        return rows.get(0);
    }

    private ObjectNode fails(String proc, ObjectNode params) throws Exception {
        Savepoint sp = db.setSavepoint();
        SQLException ex = assertThrows(SQLException.class, () -> call(proc, params));
        db.rollback(sp);
        var resp = new VoucherErrors().database(ex);
        return ((ObjectNode) resp.getBody()).put("status", resp.getStatusCode().value());
    }

    private String createItem(String code, String... accounts) throws Exception {
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("code", code)
                .put("name", "Item " + code).put("groupId", "G1").put("uom", "cai")
                .put("requestId", UUID.randomUUID().toString());
        var arr = p.putArray("accounts");
        for (String a : accounts) arr.add(a);
        return one("portal_v2.item_create_v1", p).get("id").asText();
    }

    private void setOpening(String wh, String itemId, String acc, String qty, String amt) throws Exception {
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("warehouse", wh)
                .put("itemId", itemId).put("year", 2026);
        p.putArray("balances").addObject().put("account", acc).put("qty", qty).put("amount", amt).put("confirmed", true);
        one("portal_v2.item_opening_save_v1", p);
    }

    @Test void movingWeightedAverageMatchesGv01Gv02AndGv08PerAccount() throws Exception {
        // GV01: 10x100,000 + 10x120,000 -> avg 110,000; out 5 = 550,000; in 5x130,000 -> closing 20 / 2,300,000 / 115,000
        String id1 = createItem("VT1", "156");
        setOpening("K1", id1, "156", "10", "1000000");
        execute("""
            insert into public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('N1','%1$s','H1','2026-01-05','156','K1','VT1',10,120000,1200000),
                   ('N2','%1$s','H3','2026-01-15','156','K1','VT1',5,130000,650000);
            insert into public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_co,tk_co_ma_kho,ma_vattu,soluong,don_gia,thanh_tien,don_gia_ban,thanh_tien_ban)
            values ('X1','%1$s','H2','2026-01-10','156','K1','VT1',5,0,0,200000,1000000);
            """.formatted(mst));

        var preview = one("portal_v2.cost_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("from", "2026-01-01").put("to", "2026-01-31"));
        assertTrue(preview.get("blockers").isEmpty());
        // QA-09: rows[] has scope summaries with pagination; movements[] has per-movement lines
        assertEquals(1, preview.get("rows").size());
        assertEquals(1, preview.get("totalRows").asInt());
        assertEquals("20", preview.get("rows").get(0).get("closingQty").asText());
        assertEquals("2300000", preview.get("rows").get(0).get("closingAmount").asText());
        var moves = preview.get("movements");
        assertEquals(3, moves.size());
        assertEquals("550000", moves.get(1).get("computedAmount").asText());
        assertEquals("20", moves.get(2).get("closingQty").asText());
        assertEquals("2300000", moves.get(2).get("closingAmount").asText());

        // Apply run -> updates cost to 550000, posts balanced GL 632/156 in tblgiaodich_taikhoan, leaves sales price untouched (GV02, GV07)
        String reqId = UUID.randomUUID().toString();
        var applied = one("portal_v2.cost_apply_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("id", preview.get("id").asText()).put("requestId", reqId).put("version", 1)
                .put("sourceVersion", preview.get("sourceVersion").asText()));
        assertEquals("applied", applied.get("state").asText());
        assertEquals("550000", scalar("select thanh_tien::bigint::text from public.tblchungtu_dtl_xuatvattu where mst='" + mst + "' and id='X1'"));
        assertEquals("1000000", scalar("select thanh_tien_ban::bigint::text from public.tblchungtu_dtl_xuatvattu where mst='" + mst + "' and id='X1'"));
        assertEquals("550000", scalar("select sum(so_tien_no)::bigint::text from public.tblgiaodich_taikhoan where mst='" + mst + "' and sohieutk='632' and htoan_id like 'COST-%'"));

        // Reference price after N2 is 115000
        var ref = one("portal_v2.cost_reference_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("warehouse", "K1").put("itemId", id1).put("account", "156").put("date", "2026-01-20"));
        assertEquals("20", ref.get("qty").asText());
        assertEquals("115000", ref.get("unitCost").asText());

        // GV08: Same warehouse & item across two inventory accounts 1561 (1x100) and 1562 (1x200)
        String id2 = createItem("VT2", "1561", "1562");
        setOpening("K1", id2, "1561", "1", "100");
        setOpening("K1", id2, "1562", "1", "200");
        execute("""
            insert into public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_co,tk_co_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('XA','%1$s','HA','2026-01-12','1561','K1','VT2',1,0,0);
            """.formatted(mst));
        var p2 = one("portal_v2.cost_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("from", "2026-01-01").put("to", "2026-01-31"));
        JsonNode rowA = null;
        for (JsonNode r : p2.get("movements")) if ("XA".equals(r.get("lineId").asText())) rowA = r;
        assertNotNull(rowA);
        assertEquals("100", rowA.get("computedAmount").asText());
        assertEquals("0", rowA.get("closingQty").asText());
        assertEquals("0", rowA.get("closingAmount").asText());
        // Reference without explicit account on multi-account item is blocked
        assertEquals("account_mapping_required", fails("portal_v2.cost_reference_v1", json.createObjectNode()
                .put("mst", mst).put("uid", "boss").put("warehouse", "K1").put("itemId", id2).put("date", "2026-01-20")).get("code").asText());
    }

    @Test void negativeStockProvisionalAndRetroactiveBackfillMatchesGv04() throws Exception {
        // GV04: Opening 2x100, issue 3 -> provisional 300; then receipt 2x130 -> recomputed issue = 330, closing 1x130
        String id = createItem("VT4", "156");
        setOpening("K1", id, "156", "2", "200");
        execute("""
            insert into public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_co,tk_co_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('XNEG','%1$s','HN1','2026-01-05','156','K1','VT4',3,0,0);
            """.formatted(mst));
        var provPreview = one("portal_v2.cost_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("from", "2026-01-01").put("to", "2026-01-10"));
        assertEquals("300", provPreview.get("movements").get(0).get("computedAmount").asText());
        assertTrue(provPreview.get("movements").get(0).get("provisional").asBoolean());
        assertEquals("provisional_cost", fails("portal_v2.cost_apply_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("id", provPreview.get("id").asText()).put("requestId", UUID.randomUUID().toString())
                .put("version", 1).put("sourceVersion", provPreview.get("sourceVersion").asText())).get("code").asText());

        // Add covering receipt 2 x 130 on 2026-01-12 -> issue becomes 330 (official!), closing 1 x 130
        execute("""
            insert into public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('NFILL','%1$s','HN2','2026-01-12','156','K1','VT4',2,130,260);
            """.formatted(mst));
        var resolved = one("portal_v2.cost_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("from", "2026-01-01").put("to", "2026-01-31"));
        assertTrue(resolved.get("blockers").isEmpty());
        assertEquals("330", resolved.get("movements").get(0).get("computedAmount").asText());
        assertFalse(resolved.get("movements").get(0).get("provisional").asBoolean());
        assertEquals("1", resolved.get("movements").get(1).get("closingQty").asText());
        assertEquals("130", resolved.get("movements").get(1).get("closingAmount").asText());
    }

    @Test void warehousePermissionRevocationAndAllThreePeriodClosePathsMatchGv09Gv10R316() throws Exception {
        // GV10: Transfer K1 -> K2; staff loses access to K2 -> preview/apply/read denied with 403 and 0 hidden warehouse leaked
        String id = createItem("VT10", "156");
        setOpening("K1", id, "156", "5", "500");
        setOpening("K2", id, "156", "0", "0");
        execute("""
            insert into public.tblchungtu_hdr(id,mst,loai_chungtu,ngay_ct,noi_dung) values ('LC1','%1$s','LC','2026-01-08','Transfer');
            insert into public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_co,tk_co_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('LC1X','%1$s','LC1','2026-01-08','156','K1','VT10',2,0,0);
            insert into public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('LC1N','%1$s','LC1','2026-01-08','156','K2','VT10',2,0,0);
            insert into portal_v2.warehouse_access(mst,user_id,warehouse,can_read,can_write)
            values ('%1$s','staff','K1',true,true),('%1$s','staff','K2',true,true);
            """.formatted(mst));

        var p = json.createObjectNode().put("mst", mst).put("uid", "staff").put("from", "2026-01-01").put("to", "2026-01-31");
        p.putArray("warehouseIds").add("K1");
        var preview = one("portal_v2.cost_preview_v1", p);
        assertEquals(2, preview.get("rows").size());
        assertEquals(2, preview.get("movements").size());
        assertEquals("200", preview.get("movements").get(1).get("computedAmount").asText()); // Transfer destination gets exact 200!

        // Revoke staff access to K2 between preview and apply -> apply & read both return 403 and do NOT mention "K2"
        execute("update portal_v2.warehouse_access set can_read=false, can_write=false where mst='" + mst + "' and user_id='staff' and warehouse='K2'");
        var applyDenied = fails("portal_v2.cost_apply_v1", json.createObjectNode().put("mst", mst).put("uid", "staff")
                .put("id", preview.get("id").asText()).put("requestId", UUID.randomUUID().toString())
                .put("version", 1).put("sourceVersion", preview.get("sourceVersion").asText()));
        assertEquals(403, applyDenied.get("status").asInt());
        assertFalse(applyDenied.get("message").asText().contains("K2"));
        var readDenied = fails("portal_v2.cost_read_v1", json.createObjectNode().put("mst", mst).put("uid", "staff")
                .put("id", preview.get("id").asText()));
        assertEquals(403, readDenied.get("status").asInt());

        // GV09 + R3-16: Dirty cost blocks ALL THREE period close paths (period_change_v1, review_period_v1, commerce.book_period_v1)
        execute("select portal_v2.mark_cost_dirty('" + mst + "','2026-01-08','K1','VT10','156','voucher_post','LC1','boss')");
        assertEquals("cost_recalc_required", fails("portal_v2.period_change_v1", json.createObjectNode()
                .put("mst", mst).put("uid", "boss").put("month", "2026-01-01").put("locked", true).put("reason", "Close")).get("code").asText());
        assertEquals("cost_recalc_required", fails("portal_v2.review_period_v1", json.createObjectNode()
                .put("mst", mst).put("uid", "boss").put("month", "2026-01-01").put("open", false)).get("code").asText());
        assertEquals("cost_recalc_required", fails("commerce.book_period_v1", json.createObjectNode()
                .put("mst", mst).put("month", "2026-01-01").put("locked", true).put("mode", "enterprise")).get("code").asText());

        // Applying stale preview after dirty change is rejected with 409 preview_stale (GV09)
        assertEquals("preview_stale", fails("portal_v2.cost_apply_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("id", preview.get("id").asText()).put("requestId", UUID.randomUUID().toString())
                .put("version", 1).put("sourceVersion", preview.get("sourceVersion").asText())).get("code").asText());

        // Boss creates a fresh preview and applies -> clears cost_dirty -> all 3 close paths succeed!
        var freshPreview = one("portal_v2.cost_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("from", "2026-01-01").put("to", "2026-01-31"));
        one("portal_v2.cost_apply_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("id", freshPreview.get("id").asText()).put("requestId", UUID.randomUUID().toString())
                .put("version", 1).put("sourceVersion", freshPreview.get("sourceVersion").asText()));
        assertTrue(one("portal_v2.cost_close_check_v1", json.createObjectNode().put("mst", mst).put("month", "2026-01-01")).get("ok").asBoolean());
        assertTrue(one("commerce.book_period_v1", json.createObjectNode().put("mst", mst).put("month", "2026-01-01")
                .put("locked", true).put("mode", "enterprise")).get("changed").asBoolean());
    }
}
