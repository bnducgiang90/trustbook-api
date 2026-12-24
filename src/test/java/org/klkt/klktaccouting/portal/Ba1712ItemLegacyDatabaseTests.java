package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.voucher.VoucherErrors;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** FEAT-BA-1712 / TASK-BA-1712-ITEM-LEGACY-BE: the shared item list also reads old catalogue cards. Rolled back. */
@ScratchDatabaseTest
class Ba1712ItemLegacyDatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "95" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private final String other = "96" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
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
            insert into purchase.unit(mst,name) values ('%1$s','ITEM');
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','boss',true),('%1$s','staff',false);
            insert into purchase.period(mst,month,is_open) values ('%1$s','2026-01-01',true),('%1$s','2026-02-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager'),('%1$s','staff','accountant');
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',2026,1);
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['156','1331','331','632']) code;
            insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho,trang_thai) values
                ('%1$s','156','K1','Kho 1',1),('%1$s','156','K2','Kho 2',1),('%1$s','156','K3','Kho 3',1);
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
        try (var st = db.prepareStatement("call " + proc + "(?::text,'item'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("fetch all from item")) {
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
        execute("close item");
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

    private ObjectNode search(String uid) {
        return params(uid).put("year", "2026").put("date", "2026-01-31");
    }

    private static List<String> codes(ArrayNode rows) {
        var found = new ArrayList<String>();
        rows.forEach(r -> found.add(r.get("code").asText()));
        return found;
    }

    private static JsonNode card(ArrayNode rows, String code) {
        for (JsonNode r : rows) if (r.get("code").asText().equals(code)) return r;
        return fail("no card " + code + " in " + rows);
    }

    /** One row of the old catalogue; year, quantity and value are SQL literals so that NULL can be given. */
    private void oldCard(String unit, String warehouse, String code, String year, String qty, String amount, int state)
            throws SQLException {
        execute("insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,nam,luong_dau_ky,"
                + "gia_tri_dau_ky,trang_thai) values ('" + unit + "','156','" + warehouse + "','CU','" + code + "','Hang " + code
                + "','cai'," + year + "," + qty + "," + amount + "," + state + ")");
    }

    private ObjectNode itemRequest(String code) {
        var p = params("boss").put("code", code).put("name", "New " + code).put("groupId", "G1").put("uom", "cai")
                .put("requestId", UUID.randomUUID().toString());
        p.putArray("accounts").add("156");
        return p;
    }

    private ObjectNode stockVoucher(boolean in, String day, String wh, String code, int qty, long amount) {
        var req = params("staff").put("year", "2026").put("id", UUID.randomUUID().toString()).put("day", day)
                .put("kind", in ? "phieunhapvattucongcu" : "phieuxuatvattucongcu").put("title", "Kho " + day);
        var payload = req.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "NCC");
        payload.putArray("entries").addObject().put("debit", in ? "156" : "632").put("credit", in ? "331" : "156")
                .put("amount", amount);
        payload.putArray(in ? "stockIn" : "stockOut").addObject().put("maVatTu", code)
                .put(in ? "maKhoNhap" : "maKhoXuat", wh).put(in ? "tkNhap" : "tkXuat", "156").put("maNhom", "CU")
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

    private void catalogue() throws Exception {
        oldCard(mst, "K1", "A1", "null", "5", "500000", 1);
        oldCard(mst, "K1", "B1", "2026", "10", "1000000", 1);
        oldCard(mst, "K2", "B1", "2026", "2", "200000", 1);
        oldCard(mst, "K1", "OLD25", "2025", "1", "1000", 1);
        oldCard(mst, "K1", "STOP", "2026", "1", "1000", 0);
        oldCard(mst, "K1", "DUP", "2026", "1", "1000", 1);
        oldCard(mst, "K1", "OFF", "2026", "1", "1000", 1);
        oldCard(mst, "K3", "SECRET", "2026", "1", "1000", 1);
        oldCard(other, "K1", "OTHER", "2026", "1", "1000", 1);
        for (String code : new String[] {"DUP", "OFF"}) {
            execute("insert into portal_v2.item(mst,code,name,group_id,uom,active,version,request_id,created_by) "
                    + "select '" + mst + "','" + code + "','New " + code + "',id,'cai'," + code.equals("DUP")
                    + ",1,gen_random_uuid(),'boss' from portal_v2.item_group where mst='" + mst + "' and code='G1'");
        }
    }

    @Test void oldCardsNotInTheNewCatalogueAreListedOncePerCode() throws Exception {
        catalogue();
        var rows = call("portal_v2.item_search_v1", search("boss"));
        // Another year, a stopped card, a card the new catalogue has (on or off) and another unit's card do not show.
        assertEquals(List.of("A1", "B1", "DUP", "SECRET"), codes(rows));
        rows.forEach(r -> assertEquals(4, r.get("total").asInt()));

        var both = card(rows, "B1");
        assertEquals("", both.get("id").asText());
        assertEquals("Hang B1", both.get("name").asText());
        assertEquals("CU", both.get("groupCode").asText());
        assertEquals("CU", both.get("category").asText());
        assertEquals("[\"156\"]", both.get("accounts").toString());
        assertTrue(both.get("warehouse").isNull(), "a code held in two warehouses names none");
        assertTrue(both.get("openingKnown").asBoolean());
        assertEquals("12", both.get("available").asText());

        var yearless = card(rows, "A1");
        assertEquals("K1", yearless.get("warehouse").asText());
        // An old card without a year does not say which year its opening belongs to.
        assertFalse(yearless.get("openingKnown").asBoolean());
        assertEquals("0", yearless.get("available").asText());

        assertFalse(card(rows, "DUP").get("id").asText().isEmpty());
        assertTrue(card(rows, "DUP").get("warehouse").isNull());
    }

    @Test void warehouseRightsSearchAndPagingApplyToOldCards() throws Exception {
        catalogue();
        var second = call("portal_v2.item_search_v1", search("boss").put("warehouse", "K2"));
        assertEquals(List.of("B1", "DUP"), codes(second));
        assertEquals("K2", card(second, "B1").get("warehouse").asText());
        assertEquals("2", card(second, "B1").get("available").asText());

        var byCode = call("portal_v2.item_search_v1", search("boss").put("q", "b1"));
        assertEquals(List.of("B1"), codes(byCode));
        assertEquals(1, byCode.get(0).get("total").asInt());
        assertEquals("12", byCode.get(0).get("available").asText());
        assertEquals(List.of("SECRET"), codes(call("portal_v2.item_search_v1", search("boss").put("q", "hang secret"))));

        var paged = call("portal_v2.item_search_v1", search("boss").put("page", 2).put("size", 2));
        assertEquals(List.of("DUP", "SECRET"), codes(paged));
        assertEquals(4, paged.get(0).get("total").asInt());

        execute("insert into portal_v2.warehouse_access(mst,user_id,warehouse) values ('" + mst + "','staff','K1')");
        var own = call("portal_v2.item_search_v1", search("staff"));
        assertEquals(List.of("A1", "B1", "DUP"), codes(own));
        assertEquals("10", card(own, "B1").get("available").asText());
        assertEquals("K1", card(own, "B1").get("warehouse").asText());
    }

    @Test void anOpeningThatIsOnlyPartlyRecordedIsNotKnown() throws Exception {
        oldCard(mst, "K1", "HALF", "2026", "3", "3000", 1);
        oldCard(mst, "K2", "HALF", "null", "4", "4000", 1);
        oldCard(mst, "K1", "EMPTY", "2026", "null", "null", 1);
        var rows = call("portal_v2.item_search_v1", search("boss"));
        assertFalse(card(rows, "HALF").get("openingKnown").asBoolean());
        assertFalse(card(rows, "EMPTY").get("openingKnown").asBoolean());
    }

    @Test void cardsOfAnotherYearShowOnlyWhenTheUnitHasNoneForTheYear() throws Exception {
        oldCard(mst, "K1", "OLD25", "2025", "1", "1000", 1);
        var rows = call("portal_v2.item_search_v1", search("boss"));
        assertEquals(List.of("OLD25"), codes(rows));
        assertFalse(rows.get(0).get("openingKnown").asBoolean());
        // The same rule decides what a voucher may name.
        one("portal_v2.review_submit_v1", stockVoucher(true, "2026-01-05", "K1", "OLD25", 1, 1000));

        oldCard(mst, "K1", "NOW", "2026", "1", "1000", 1);
        assertEquals(List.of("NOW"), codes(call("portal_v2.item_search_v1", search("boss"))));
    }

    @Test void aNewCardMayNotReuseTheCodeOfAnOldCard() throws Exception {
        oldCard(mst, "K1", "A1", "null", "5", "500000", 1);
        oldCard(mst, "K2", "A1", "2025", "1", "1000", 1);
        oldCard(mst, "K1", "STOP", "2026", "1", "1000", 0);
        oldCard(other, "K1", "OTHER", "2026", "1", "1000", 1);

        var refused = fails("portal_v2.item_create_v1", itemRequest("A1"));
        assertEquals(409, refused.get("status").asInt(), refused.toString());
        assertEquals("item_exists", refused.get("code").asText(), refused.toString());
        assertTrue(refused.get("message").asText().contains("A1"), refused.toString());
        assertTrue(refused.get("message").asText().contains("danh mục vật tư cũ"), refused.toString());
        var existing = refused.get("existing");
        assertEquals("", existing.get("id").asText());
        assertEquals("A1", existing.get("code").asText());
        assertEquals("Hang A1", existing.get("name").asText());
        assertEquals("CU", existing.get("groupCode").asText());
        assertEquals("cai", existing.get("uom").asText());
        assertEquals("[\"156\"]", existing.get("accounts").toString());
        assertEquals("0", scalar("select count(*) from portal_v2.item where mst='" + mst + "'"));

        // A stopped old card and another unit's card do not hold the code.
        var allowed = itemRequest("STOP");
        String id = one("portal_v2.item_create_v1", allowed).get("id").asText();
        one("portal_v2.item_create_v1", itemRequest("OTHER"));
        // A retry of a request that already made its card still answers with that card.
        oldCard(mst, "K2", "STOP", "2027", "1", "1000", 1);
        assertEquals(id, one("portal_v2.item_create_v1", allowed).get("id").asText());
    }

    @Test void oldCardsGoFromVoucherToStockAndCost() throws Exception {
        oldCard(mst, "K1", "B1", "2026", "10", "1000000", 1);
        oldCard(mst, "K1", "A1", "null", "5", "500000", 1);
        var picked = card(call("portal_v2.item_search_v1", search("staff")), "B1");
        String warehouse = picked.get("warehouse").asText();

        postVoucher(stockVoucher(true, "2026-01-05", warehouse, "B1", 10, 1_000_000));
        postVoucher(stockVoucher(false, "2026-01-10", warehouse, "B1", 4, 400_000));
        postVoucher(stockVoucher(true, "2026-01-06", "K1", "A1", 3, 300_000));
        postVoucher(stockVoucher(false, "2026-01-11", "K1", "A1", 1, 100_000));

        assertEquals("16", card(call("portal_v2.item_search_v1", search("staff")), "B1").get("available").asText());
        assertEquals("16", scalar("select trim_scale(closing_qty)::text from portal_v2.inventory_rows_v2('" + mst
                + "','2026-01-01','2026-01-31') where code='B1' and warehouse='K1'"));

        assertEquals("opening_missing", preview("2026").get("blockers").get(0).get("code").asText());
        onCatalogueScreen("A1", 2026, "5", "500000");
        var preview = preview("2026");
        assertTrue(preview.get("blockers").isEmpty(), preview.get("blockers").toString());
        var applied = one("portal_v2.cost_apply_v1", applyRequest(preview));
        assertEquals("applied", applied.get("state").asText());
        assertEquals("400000", scalar("select trim_scale(sum(thanh_tien))::text from public.tblchungtu_dtl_xuatvattu "
                + "where mst='" + mst + "' and ma_vattu='B1'"));
    }

    /** The old catalogue screen ("Quản lý vật tư"): one row per account, warehouse, group and code, holding one year. */
    private void onCatalogueScreen(String code, int year, String qty, String amount) throws Exception {
        var row = json.createObjectNode().put("table_code", "tbldmvattu_hanghoa").put("sohieutk", "156").put("ma_kho", "K1")
                .put("ma_nhom", "CU").put("ma_vattu", code).put("ten_vattu", "Hang " + code).put("dvt", "cai")
                .put("nam", year).put("luong_dau_ky", qty).put("gia_tri_dau_ky", amount).put("trang_thai", 1);
        row.putObject("user").put("tax_code", mst);
        try (var st = db.prepareStatement("call public.sp_cate_upsert(?::text, null)")) {
            st.setString(1, row.toString());
            st.execute();
        }
    }

    private JsonNode preview(String year) throws Exception {
        return one("portal_v2.cost_preview_v1", params("boss").put("from", year + "-01-01").put("to", year + "-01-31"));
    }

    private ObjectNode applyRequest(JsonNode preview) {
        return params("boss").put("id", preview.get("id").asText()).put("requestId", UUID.randomUUID().toString())
                .put("version", 1).put("sourceVersion", preview.get("sourceVersion").asText());
    }

    private void postIn2027(ObjectNode request) throws Exception {
        request.put("year", "2027");
        one("portal_v2.review_submit_v1", request);
        var decide = params("boss").put("id", request.get("id").asText()).put("year", "2027").put("validReason", true);
        one("portal_v2.review_decide_v1", decide.deepCopy().put("version", 1).put("action", "approve"));
        one("portal_v2.review_decide_v1", decide.deepCopy().put("version", 2).put("action", "post"));
    }

    private void year2027() throws SQLException {
        execute("insert into purchase.period(mst,month,is_open) values ('" + mst + "','2027-01-01',true)");
        execute("insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('" + mst + "',2027,1)");
    }

    private static final String NO_OPENING = "Chưa xác nhận tồn đầu kỳ năm %s cho vật tư A1 kho K1 TK 156. "
            + "Vào Quản lý vật tư, sửa thẻ của mã này ở kho K1: chọn Năm %s, nhập Lượng đầu kỳ và Giá trị đầu kỳ.";

    // REVIEW-ITEM38 C1: a card without a year is not the opening of every year.
    @Test void aCardWithoutAYearIsNoOpeningForAnyYear() throws Exception {
        year2027();
        oldCard(mst, "K1", "A1", "null", "5", "500000", 1);
        postVoucher(stockVoucher(false, "2026-01-11", "K1", "A1", 5, 500_000));
        postIn2027(stockVoucher(true, "2027-01-05", "K1", "A1", 10, 3_000_000));
        postIn2027(stockVoucher(false, "2027-01-06", "K1", "A1", 5, 1_000_000));
        for (String year : new String[] {"2026", "2027"}) {
            var blockers = preview(year).get("blockers");
            assertEquals("opening_missing", blockers.path(0).path("code").asText(), year + " " + blockers);
            assertEquals(NO_OPENING.formatted(year, year), blockers.get(0).get("message").asText());
        }
        // One row stating the year does not speak for another row of the same stock without one.
        execute("insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,nam,luong_dau_ky,"
                + "gia_tri_dau_ky,trang_thai) values ('" + mst + "','156','K1','KHAC','A1','Hang A1','cai',2027,1,100000,1)");
        assertEquals("opening_missing", preview("2027").get("blockers").path(0).path("code").asText());
    }

    @Test void theStatedYearIsUsedOnceAndAnEditAfterThePreviewIsCaught() throws Exception {
        year2027();
        oldCard(mst, "K1", "A1", "null", "5", "500000", 1);
        postVoucher(stockVoucher(false, "2026-01-11", "K1", "A1", 5, 500_000));
        onCatalogueScreen("A1", 2026, "5", "500000");
        var first = preview("2026");
        assertTrue(first.get("blockers").isEmpty(), first.get("blockers").toString());
        onCatalogueScreen("A1", 2026, "5", "750000");
        assertEquals("preview_stale", fails("portal_v2.cost_apply_v1", applyRequest(first)).get("code").asText());
        var second = preview("2026");
        assertEquals("applied", one("portal_v2.cost_apply_v1", applyRequest(second)).get("state").asText());
        assertEquals("750000", scalar("select trim_scale(sum(thanh_tien))::text from public.tblchungtu_dtl_xuatvattu "
                + "where mst='" + mst + "' and ma_vattu='A1'"));
        // The next year does not start again from this card.
        postIn2027(stockVoucher(true, "2027-01-05", "K1", "A1", 10, 3_000_000));
        assertEquals("opening_missing", preview("2027").get("blockers").path(0).path("code").asText());
    }

    // TASK-REVIEW-NAMES: the screen shows the opening the calculation really started from.
    @Test void theCostScreenShowsTheOpeningTakenFromAnOldCard() throws Exception {
        oldCard(mst, "K1", "A1", "2026", "5", "500000", 1);
        postVoucher(stockVoucher(true, "2026-01-06", "K1", "A1", 3, 300_000));
        postVoucher(stockVoucher(false, "2026-01-11", "K1", "A1", 2, 200_000));

        var january = preview("2026").get("rows").get(0);
        assertEquals("5", january.get("openingQty").asText());
        assertEquals("500000", january.get("openingAmount").asText());
        assertEquals("6", january.get("closingQty").asText());
        assertEquals("official", january.get("costStatus").asText());
        var february = one("portal_v2.cost_preview_v1", params("boss").put("from", "2026-02-01").put("to", "2026-02-28"))
                .get("rows").get(0);
        assertEquals("6", february.get("openingQty").asText());
        assertEquals("600000", february.get("openingAmount").asText());
    }

    // TASK-REVIEW-NAMES: without an opening there is no unit cost and nothing is "official".
    @Test void aRowBlockedForItsOpeningHasNoUnitCostAndNoLabel() throws Exception {
        oldCard(mst, "K1", "A1", "null", "5", "500000", 1);
        oldCard(mst, "K1", "B1", "2026", "10", "1000000", 1);
        for (String code : new String[] {"A1", "B1"}) {
            postVoucher(stockVoucher(true, "2026-01-06", "K1", code, 3, 720_000));
            postVoucher(stockVoucher(false, "2026-01-11", "K1", code, 1, 240_000));
        }

        var preview = preview("2026");
        assertEquals("opening_missing", preview.get("blockers").get(0).get("code").asText());
        for (JsonNode row : preview.get("rows")) {
            boolean blocked = row.get("itemCode").asText().equals("A1");
            assertEquals(blocked, row.get("unitCost").isNull(), row.toString());
            assertEquals(blocked, row.get("costStatus").isNull(), row.toString());
        }
        for (JsonNode movement : preview.get("movements")) {
            boolean blocked = movement.get("itemCode").asText().equals("A1");
            assertEquals(blocked, movement.get("status").isNull(), movement.toString());
            if (blocked) assertTrue(movement.get("unitCost").isNull(), movement.toString());
        }
        assertEquals(2, preview.get("rows").size());
    }

    /**
     * The rest of the test runs as a new role holding exactly what grants.sql gives the application, not as the
     * owner of the tables. The role and its grants are rolled back with the test.
     */
    private void asApplication() throws Exception {
        assumeTrue("t".equals(scalar("select rolcreaterole or rolsuper from pg_roles where rolname=current_user")),
                "needs CREATEROLE on the isolated test database");
        String role = "tb_app_" + mst;
        execute("create role " + role);
        execute("grant " + role + " to current_user");
        execute(Files.readString(Path.of("src/main/resources/db/grants.sql"))
                .replaceAll("(?im)^(BEGIN|COMMIT);[ \\t]*\\r?$", "").replace(":\"app_role\"", role));
        execute("set local role " + role);
        assertEquals(role, scalar("select current_user"));
    }

    private ObjectNode applyRequest(String uid, JsonNode preview) {
        return params(uid).put("id", preview.get("id").asText()).put("requestId", UUID.randomUUID().toString())
                .put("version", 1).put("sourceVersion", preview.get("sourceVersion").asText());
    }

    private JsonNode januaryPreview() throws Exception {
        var preview = one("portal_v2.cost_preview_v1", params("boss").put("from", "2026-01-01").put("to", "2026-01-31"));
        assertTrue(preview.get("blockers").isEmpty(), preview.get("blockers").toString());
        return preview;
    }

    private String refusedState(String sql) throws SQLException {
        Savepoint sp = db.setSavepoint();
        SQLException ex = assertThrows(SQLException.class, () -> execute(sql), sql);
        db.rollback(sp);
        return ex.getSQLState();
    }

    @Test void theApplicationRoleAppliesCostForOldAndNewCards() throws Exception {
        oldCard(mst, "K1", "B1", "2026", "10", "1000000", 1);
        String id = one("portal_v2.item_create_v1", itemRequest("NEW1")).get("id").asText();
        var opening = params("boss").put("warehouse", "K1").put("itemId", id).put("year", 2026);
        opening.putArray("balances").addObject().put("account", "156").put("qty", "10").put("amount", "2000000")
                .put("confirmed", true);
        one("portal_v2.item_opening_save_v1", opening);
        asApplication();

        // Placeholder amounts, so that applying the cost has to rewrite both issue lines.
        postVoucher(stockVoucher(false, "2026-01-10", "K1", "B1", 4, 4));
        var fresh = stockVoucher(false, "2026-01-11", "K1", "NEW1", 3, 3);
        ((ObjectNode) fresh.get("payload").get("stockOut").get(0)).put("maNhom", "G1");
        postVoucher(fresh);

        assertEquals("applied", one("portal_v2.cost_apply_v1", applyRequest("boss", januaryPreview())).get("state").asText());
        assertEquals("B1:400000,NEW1:600000", scalar("select string_agg(ma_vattu||':'||trim_scale(thanh_tien)::text, ',' "
                + "order by ma_vattu) from public.tblchungtu_dtl_xuatvattu where mst='" + mst + "'"));
    }

    @Test void theApplicationRoleChangesOnlyTheTwoCostColumnsAndKeepsTheRefusals() throws Exception {
        oldCard(mst, "K1", "B1", "2026", "10", "1000000", 1);
        postVoucher(stockVoucher(false, "2026-01-10", "K1", "B1", 4, 400_000));
        asApplication();

        String table = "public.tblchungtu_dtl_xuatvattu";
        for (String column : new String[] {"soluong", "thanh_tien_ban", "don_gia_ban", "tk_co", "ma_vattu", "mst"}) {
            assertEquals("42501", refusedState("update " + table + " set " + column + "=" + column + " where false"), column);
        }
        assertEquals("42501", refusedState("delete from " + table + " where false"));

        var preview = januaryPreview();
        execute("insert into portal_v2.warehouse_access(mst,user_id,warehouse) values ('" + mst + "','staff','K2')");
        assertEquals(403, fails("portal_v2.cost_apply_v1", applyRequest("staff", preview)).get("status").asInt());
        execute("update purchase.period set is_open=false where mst='" + mst + "' and month='2026-01-01'");
        assertEquals("period_locked", fails("portal_v2.cost_apply_v1", applyRequest("boss", preview)).get("code").asText());
    }

    @Test void aCardAddedOnTheCatalogueScreenShowsAtOnce() throws Exception {
        assertTrue(call("portal_v2.item_search_v1", search("boss")).isEmpty());
        // /dm-vatu-hanghoa writes the old catalogue with the working year.
        oldCard(mst, "K1", "MOI", "2026", "0", "0", 1);
        var rows = call("portal_v2.item_search_v1", search("boss"));
        assertEquals(List.of("MOI"), codes(rows));
        assertTrue(rows.get(0).get("openingKnown").asBoolean());
        assertEquals("0", rows.get(0).get("available").asText());
    }
}
