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

/** FEAT-BA-1712 / TASK-BA-1712-UAT-9-FIX-BE regression tests against isolated trustbook_agent_test. Rolled back. */
@ScratchDatabaseTest
class Ba1712Uat9DatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "94" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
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
            insert into purchase.unit(mst,name) values ('%1$s','UAT9');
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','boss',true),('%1$s','staff',false);
            insert into purchase.period(mst,month,is_open) values ('%1$s','2026-01-01',true),('%1$s','2026-02-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager'),('%1$s','staff','accountant');
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',2026,1);
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['156','1331','331','632']) code;
            insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho,trang_thai) values
                ('%1$s','156','K1','Kho 1',1),('%1$s','156','K2','Kho 2',1),('%1$s','156','K3','Kho 3',1),
                ('%1$s','156','K9','Kho ngung',0);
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
            assertTrue(r.next(), sql);
            return r.getString(1);
        }
    }

    private ArrayNode call(String proc, ObjectNode params) throws Exception {
        try (var st = db.prepareStatement("call " + proc + "(?::text,'uat9'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("fetch all from uat9")) {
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
        execute("close uat9");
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

    private ObjectNode params(String uid) {
        return json.createObjectNode().put("mst", mst).put("uid", uid);
    }

    private String createItem(String code, String... accounts) throws Exception {
        var p = params("boss").put("code", code).put("name", "Item " + code).put("groupId", "G1").put("uom", "cai")
                .put("requestId", UUID.randomUUID().toString());
        var arr = p.putArray("accounts");
        for (String a : accounts) arr.add(a);
        return one("portal_v2.item_create_v1", p).get("id").asText();
    }

    private void setOpening(String wh, String itemId, String qty, String amount) throws Exception {
        var p = params("boss").put("warehouse", wh).put("itemId", itemId).put("year", 2026);
        p.putArray("balances").addObject().put("account", "156").put("qty", qty).put("amount", amount).put("confirmed", true);
        one("portal_v2.item_opening_save_v1", p);
    }

    private ObjectNode stockVoucher(boolean in, String day, String wh, String group, String code, int qty, long amount) {
        var req = params("staff").put("year", "2026").put("id", UUID.randomUUID().toString()).put("day", day)
                .put("kind", in ? "phieunhapvattucongcu" : "phieuxuatvattucongcu").put("title", "Kho " + day);
        var payload = req.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "NCC");
        payload.putArray("entries").addObject().put("debit", in ? "156" : "632").put("credit", in ? "331" : "156")
                .put("amount", amount);
        payload.putArray(in ? "stockIn" : "stockOut").addObject().put("maVatTu", code)
                .put(in ? "maKhoNhap" : "maKhoXuat", wh).put(in ? "tkNhap" : "tkXuat", "156").put("maNhom", group)
                .put("soLuong", qty).put("donGiaVon", amount / qty).put("thanhTien", amount).put("dongHachToan", 1);
        return req;
    }

    private String postVoucher(ObjectNode request) throws Exception {
        one("portal_v2.review_submit_v1", request);
        var decide = params("boss").put("id", request.get("id").asText()).put("year", "2026").put("validReason", true);
        one("portal_v2.review_decide_v1", decide.deepCopy().put("version", 1).put("action", "approve"));
        return one("portal_v2.review_decide_v1", decide.deepCopy().put("version", 2).put("action", "post"))
                .get("header_id").asText();
    }

    // ---- BUG-03 ----

    @Test void itemCardsWorkFromReceiptToIssueStockAndCost() throws Exception {
        String itemId = createItem("VT1", "156");
        var found = one("portal_v2.item_search_v1", params("staff").put("q", "VT1"));
        assertEquals("G1", found.get("groupCode").asText());
        assertEquals("G1", found.get("category").asText());
        setOpening("K1", itemId, "0", "0");

        String in = postVoucher(stockVoucher(true, "2026-01-05", "K1", "G1", "VT1", 10, 1_000_000));
        String out = postVoucher(stockVoucher(false, "2026-01-10", "K1", "G1", "VT1", 4, 400_000));
        assertEquals("G1", scalar("select tk_no_ma_nhom from public.tblchungtu_dtl_nhapvattu where mst='" + mst + "' and hdr_id='" + in + "'"));
        assertEquals("G1", scalar("select tk_co_ma_nhom from public.tblchungtu_dtl_xuatvattu where mst='" + mst + "' and hdr_id='" + out + "'"));
        // F-07: posting never writes the card back into the old catalogue.
        assertEquals("0", scalar("select count(*) from public.tbldmvattu_hanghoa where mst='" + mst + "'"));

        assertEquals("6", scalar("select trim_scale(closing_qty)::text from portal_v2.inventory_rows_v2('" + mst
                + "','2026-01-01','2026-01-31') where code='VT1' and warehouse='K1'"));
        var preview = one("portal_v2.cost_preview_v1", params("boss").put("from", "2026-01-01").put("to", "2026-01-31"));
        assertTrue(preview.get("blockers").isEmpty(), preview.get("blockers").toString());
        assertEquals("6", preview.get("rows").get(0).get("closingQty").asText());
        assertEquals("600000", preview.get("rows").get(0).get("closingAmount").asText());
        var applied = one("portal_v2.cost_apply_v1", params("boss").put("id", preview.get("id").asText())
                .put("requestId", UUID.randomUUID().toString()).put("version", 1)
                .put("sourceVersion", preview.get("sourceVersion").asText()));
        assertEquals("applied", applied.get("state").asText());
    }

    @Test void itemCardsWorkOnPurchaseReceipts() throws Exception {
        createItem("VT1", "156");
        execute("insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai,updated_by) values ('"
                + mst + "','NCC1','0100000001','NCC 1',false,true,1,'boss')");
        assertEquals("VT1", scalar("select item->>'sku' from jsonb_array_elements(purchase.workspace('staff','" + mst
                + "','2026-01-01')->'items') item where item->>'warehouse'='K1' and item->>'group'='G1'"));
        assertEquals("0", scalar("select count(*) from jsonb_array_elements(purchase.workspace('staff','" + mst
                + "','2026-01-01')->'items') item where item->>'warehouse'='K9'"));

        String id = UUID.randomUUID().toString();
        var save = params("staff").put("username", "staff").put("month", "2026-01-01").put("id", id)
                .put("version", 0).put("action", "SAVE");
        var draft = save.putObject("draft").put("supplier", "NCC1").put("date", "2026-01-12").put("note", "Mua")
                .put("series", "AB/26E").put("invoice", "0000123").put("invoiceDate", "2026-01-12");
        draft.putArray("lines").addObject().put("sku", "VT1").put("account", "156").put("warehouse", "K1")
                .put("group", "G1").put("qty", 2).put("price", 100000).put("vat", 10);
        one("purchase.change_v1", save);
        var step = params("staff").put("username", "staff").put("month", "2026-01-01").put("id", id);
        one("purchase.change_v1", step.deepCopy().put("version", 1).put("action", "SUBMIT"));
        step.put("uid", "boss").put("username", "boss");
        one("purchase.change_v1", step.deepCopy().put("version", 2).put("action", "APPROVE"));
        one("purchase.change_v1", step.deepCopy().put("version", 3).put("action", "POST"));
        assertEquals("Item VT1|G1|K1|156", scalar("select ten_vattu||'|'||tk_no_ma_nhom||'|'||tk_no_ma_kho||'|'||tk_no "
                + "from public.tblchungtu_dtl_nhapvattu where mst='" + mst + "'"));
    }

    @Test void unconvertedOldCardsStillWorkAndWrongOnesAreRefused() throws Exception {
        createItem("VT1", "156");
        String off = createItem("OFF1", "156");
        execute("update portal_v2.item set active=false where id='" + off + "'");
        // The old rows come after the cards: a new card may no longer take the code of an old one.
        execute("""
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,nam,trang_thai) values
                ('%1$s','156','K1','CU','OLD1','Cu 1','cai',2026,1),
                ('%1$s','156','K1','CU','OFF1','Cu 2','cai',2026,1);
            """.formatted(mst));

        one("portal_v2.review_submit_v1", stockVoucher(true, "2026-01-05", "K1", "CU", "OLD1", 1, 1000));
        String groupId = scalar("select id::text from portal_v2.item_group where mst='" + mst + "' and code='G1'");
        for (var refused : new ObjectNode[] {
                stockVoucher(true, "2026-01-05", "K1", groupId, "VT1", 1, 1000),   // group id instead of code
                stockVoucher(true, "2026-01-05", "K9", "G1", "VT1", 1, 1000),      // warehouse no longer in use
                stockVoucher(true, "2026-01-05", "K7", "G1", "VT1", 1, 1000),      // unknown warehouse
                stockVoucher(true, "2026-01-05", "K1", "CU", "OFF1", 1, 1000),     // deactivated card hides its old row
                stockVoucher(true, "2026-01-05", "K1", "G1", "NOPE", 1, 1000)}) {
            var error = fails("portal_v2.review_submit_v1", refused);
            assertEquals(400, error.get("status").asInt(), error.toString());
            assertTrue(error.get("message").asText().contains("Kiểm tra kho, nhóm và mã vật tư"), error.toString());
        }
    }

    // ---- BUG-01 ----

    private void transfer(String header, String day, String from, String to, int qty) throws SQLException {
        execute("""
            insert into public.tblchungtu_hdr(id,mst,loai_chungtu,ngay_ct,noi_dung)
                values ('%2$s-%1$s','%1$s','LC','%3$s','Dieu chuyen');
            insert into public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_co,tk_co_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
                values ('%2$s-%1$s-X','%1$s','%2$s-%1$s','%3$s','156','%4$s','VT1',%6$d,0,0);
            insert into public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
                values ('%2$s-%1$s-N','%1$s','%2$s-%1$s','%3$s','156','%5$s','VT1',%6$d,0,0);
            """.formatted(mst, header, day, from, to, qty));
    }

    /** K1 holds 10 units worth 1,000,000; K2 and K3 start empty. */
    private String transferStock() throws Exception {
        String itemId = createItem("VT1", "156");
        setOpening("K1", itemId, "10", "1000000");
        setOpening("K2", itemId, "0", "0");
        setOpening("K3", itemId, "0", "0");
        return itemId;
    }

    private JsonNode preview(String... warehouses) throws Exception {
        var p = params("boss").put("from", "2026-01-01").put("to", "2026-01-31");
        var ids = p.putArray("warehouseIds");
        for (String w : warehouses) ids.add(w);
        return one("portal_v2.cost_preview_v1", p);
    }

    private ObjectNode applyRequest(JsonNode preview) {
        return params("boss").put("id", preview.get("id").asText()).put("requestId", UUID.randomUUID().toString())
                .put("version", 1).put("sourceVersion", preview.get("sourceVersion").asText());
    }

    private String closing(JsonNode preview, String warehouse) {
        for (JsonNode row : preview.get("rows")) {
            if (row.get("warehouse").asText().equals(warehouse)) {
                return row.get("closingQty").asText() + "/" + row.get("closingAmount").asText();
            }
        }
        return "missing";
    }

    @Test void transfersBothWaysAreValuedInDateOrder() throws Exception {
        transferStock();
        transfer("LC1", "2026-01-10", "K1", "K2", 5);
        transfer("LC2", "2026-01-20", "K2", "K1", 2);

        var preview = preview();
        assertTrue(preview.get("blockers").isEmpty(), preview.get("blockers").toString());
        assertEquals("7/700000", closing(preview, "K1"));
        assertEquals("3/300000", closing(preview, "K2"));
        // Filtering on the receiving warehouse still values the source it depends on.
        var filtered = preview("K2");
        assertTrue(filtered.get("blockers").isEmpty(), filtered.get("blockers").toString());
        assertEquals("3/300000", closing(filtered, "K2"));

        var request = applyRequest(preview);
        var applied = one("portal_v2.cost_apply_v1", request);
        assertEquals("applied", applied.get("state").asText());
        // BUG-08: the first answer and the replay name the same, existing run.
        assertEquals(preview.get("id").asText(), applied.get("historyId").asText());
        assertEquals(applied.get("historyId").asText(), one("portal_v2.cost_apply_v1", request).get("historyId").asText());
        assertEquals("500000,500000,200000,200000", scalar("""
            select string_agg(amount::bigint::text, ',' order by id) from (
                select id, thanh_tien amount from public.tblchungtu_dtl_xuatvattu where mst='%1$s'
                union all select id, thanh_tien from public.tblchungtu_dtl_nhapvattu where mst='%1$s') l
            """.formatted(mst)));
    }

    @Test void sameDayTransferChainsWaitForTheStockTheyNeed() throws Exception {
        transferStock();
        // Voucher order is the reverse of the dependency: K2 sends before (by id) it has received.
        transfer("LCA", "2026-01-10", "K2", "K3", 3);
        transfer("LCB", "2026-01-10", "K1", "K2", 5);

        var preview = preview();
        assertTrue(preview.get("blockers").isEmpty(), preview.get("blockers").toString());
        assertEquals("5/500000", closing(preview, "K1"));
        assertEquals("2/200000", closing(preview, "K2"));
        assertEquals("3/300000", closing(preview, "K3"));
        for (JsonNode move : preview.get("movements")) assertFalse(move.get("provisional").asBoolean(), move.toString());
    }

    @Test void transfersThatWaitOnEachOtherAreBlockedAndWriteNothing() throws Exception {
        String itemId = transferStock();
        transfer("LC1", "2026-01-10", "K2", "K3", 1);
        transfer("LC2", "2026-01-10", "K3", "K2", 1);
        // An issue outside the cycle is still valued.
        execute("""
            insert into public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_co,tk_co_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
                values ('%1$s-S','%1$s','%1$s-S','2026-01-12','156','K1','VT1',2,0,0);
            """.formatted(mst));

        var preview = preview();
        assertEquals("transfer_cycle", preview.get("blockers").get(0).get("code").asText());
        assertEquals("8/800000", closing(preview, "K1"));
        assertEquals("1", scalar("select count(*) from portal_v2.cost_result where mst='" + mst + "'"));
        var refused = fails("portal_v2.cost_apply_v1", applyRequest(preview));
        assertEquals(409, refused.get("status").asInt());
        assertEquals("transfer_cycle", refused.get("code").asText());
        var reference = one("portal_v2.cost_reference_v1", params("boss").put("warehouse", "K2").put("itemId", itemId)
                .put("account", "156").put("date", "2026-01-31"));
        assertNotNull(reference.get("qty"));
    }

    @Test void missingOpeningAtTheSourceIsABlockerNotAFailure() throws Exception {
        String itemId = createItem("VT1", "156");
        setOpening("K2", itemId, "0", "0");
        transfer("LC1", "2026-01-10", "K1", "K2", 1);

        var preview = preview();
        assertEquals(1, preview.get("blockers").size(), preview.get("blockers").toString());
        assertEquals("opening_missing", preview.get("blockers").get(0).get("code").asText());
    }

    // ---- BUG-02 ----

    private void setOpening(int year, String itemId, String qty, String amount) throws Exception {
        var p = params("boss").put("warehouse", "K1").put("itemId", itemId).put("year", year);
        p.putArray("balances").addObject().put("account", "156").put("qty", qty).put("amount", amount).put("confirmed", true);
        one("portal_v2.item_opening_save_v1", p);
    }

    private String nextOpening() throws SQLException {
        return scalar("select trim_scale(qty)::text||'/'||trim_scale(amount)::text from portal_v2.item_opening "
                + "where mst='" + mst + "' and year=2027");
    }

    private void line(boolean in, String id, String day, int qty, long amount) throws SQLException {
        execute(("insert into public.tblchungtu_dtl_%sattu(id,mst,hdr_id,ngay_ct,%s,%s,ma_vattu,soluong,don_gia,thanh_tien) "
                + "values ('%s','%s','%s','%s','156','K1','VT1',%d,0,%d)").formatted(in ? "nhapv" : "xuatv",
                in ? "tk_no" : "tk_co", in ? "tk_no_ma_kho" : "tk_co_ma_kho", mst + id, mst, mst + id, day, qty, amount));
        if (!day.startsWith("2026")) return;
        execute("select portal_v2.mark_cost_dirty('" + mst + "','" + day + "','K1','VT1','156','voucher_post','" + id + "','boss')");
    }

    private JsonNode previewYear(int year, String to) throws Exception {
        return one("portal_v2.cost_preview_v1", params("boss").put("from", year + "-01-01").put("to", to));
    }

    /** 2026: opening 10 = 1,000,000, issue 5; costed and applied, so 2026 closes with 5 = 500,000. */
    private String costedYear(String nextQty, String nextAmount) throws Exception {
        String itemId = createItem("VT1", "156");
        setOpening("K1", itemId, "10", "1000000");
        line(false, "-S1", "2026-01-10", 5, 0);
        if (nextQty != null) setOpening(2027, itemId, nextQty, nextAmount);
        return itemId;
    }

    private void applyPreview(JsonNode preview) throws Exception {
        assertTrue(preview.get("blockers").isEmpty(), preview.get("blockers").toString());
        one("portal_v2.cost_apply_v1", applyRequest(preview));
    }

    @Test void backdatedReceiptCarriesIntoTheNextYearOpening() throws Exception {
        costedYear("5", "500000");
        var first = previewYear(2026, "2026-12-31");
        assertTrue(first.get("nextYearImpacts").isEmpty(), first.get("nextYearImpacts").toString());
        applyPreview(first);
        line(false, "-S2", "2027-01-10", 1, 0);
        applyPreview(previewYear(2027, "2027-12-31"));

        line(true, "-R1", "2026-01-03", 10, 2000000);
        var preview = previewYear(2026, "2026-12-31");
        var impact = preview.get("nextYearImpacts").get(0);
        assertEquals("update", impact.get("state").asText(), preview.toString());
        assertEquals("5/500000 -> 15/2250000", impact.get("oldQty").asText() + "/" + impact.get("oldAmount").asText()
                + " -> " + impact.get("newQty").asText() + "/" + impact.get("newAmount").asText());
        assertEquals("5/500000", nextOpening());
        applyPreview(preview);
        assertEquals("15/2250000", nextOpening());
        assertEquals("2027-01-01", scalar("select dirty_from::text from portal_v2.cost_dirty where mst='" + mst + "' and year=2027"));
        var next = previewYear(2027, "2027-12-31");
        assertEquals("150000", next.get("movements").get(0).get("computedAmount").asText());
        var read = one("portal_v2.cost_read_v1", params("boss").put("id", preview.get("id").asText()));
        assertEquals("update", read.get("nextYearImpacts").get(0).get("state").asText());
    }

    @Test void handEnteredNextYearOpeningIsNeverOverwritten() throws Exception {
        costedYear("7", "700000");
        var preview = previewYear(2026, "2026-12-31");
        assertEquals("next_year_opening_conflict", preview.get("blockers").get(0).get("code").asText(), preview.toString());
        assertEquals("conflict", preview.get("nextYearImpacts").get(0).get("state").asText());
        var refused = fails("portal_v2.cost_apply_v1", applyRequest(preview));
        assertEquals("next_year_opening_conflict", refused.get("code").asText());
        assertEquals("7/700000", nextOpening());
    }

    @Test void closedNextYearRejectsTheWholeRun() throws Exception {
        costedYear("5", "500000");
        applyPreview(previewYear(2026, "2026-12-31"));
        line(true, "-R1", "2026-01-03", 10, 2000000);
        var open = previewYear(2026, "2026-12-31");
        execute("insert into purchase.period(mst,month,is_open) values ('" + mst + "','2027-01-01',false)");
        // Closed between preview and apply: nothing is written.
        assertEquals("next_year_locked", fails("portal_v2.cost_apply_v1", applyRequest(open)).get("code").asText());
        var preview = previewYear(2026, "2026-12-31");
        assertEquals("next_year_locked", preview.get("blockers").get(0).get("code").asText(), preview.toString());
        assertEquals("next_year_locked", fails("portal_v2.cost_apply_v1", applyRequest(preview)).get("code").asText());
        assertEquals("5/500000", nextOpening());
        assertEquals("500000", scalar("select thanh_tien::bigint::text from public.tblchungtu_dtl_xuatvattu where mst='" + mst + "'"));
    }

    @Test void partialRangeAsksForTheWholeYearAndChangedOpeningMakesThePreviewStale() throws Exception {
        String itemId = costedYear("5", "500000");
        applyPreview(previewYear(2026, "2026-12-31"));
        line(true, "-R1", "2026-01-03", 10, 2000000);
        line(false, "-S3", "2026-02-10", 2, 0);
        var partial = previewYear(2026, "2026-01-31");
        assertEquals("next_year_needs_full_year", partial.get("blockers").get(0).get("code").asText(), partial.toString());

        var full = previewYear(2026, "2026-12-31");
        assertTrue(full.get("blockers").isEmpty(), full.get("blockers").toString());
        setOpening(2027, itemId, "8", "800000");
        assertEquals("preview_stale", fails("portal_v2.cost_apply_v1", applyRequest(full)).get("code").asText());
        assertEquals("8/800000", nextOpening());
    }
}
