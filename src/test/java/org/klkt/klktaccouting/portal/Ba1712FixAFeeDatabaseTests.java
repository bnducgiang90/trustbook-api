package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.*;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-BA-1712 / FIX-A: the purchase fee is in the stock value exactly once, and the stock value matches account 156. */
@ScratchDatabaseTest
class Ba1712FixAFeeDatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "95" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private Connection db;

    @BeforeEach void start() throws Exception {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        db = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        db.setAutoCommit(false);
        execute("""
            insert into purchase.unit(mst,name) values ('%1$s','FIXA');
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','author',false),('%1$s','reviewer',true);
            insert into purchase.period(mst,month,is_open) values ('%1$s','2026-01-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','author','accountant'),('%1$s','reviewer','accountant');
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['156','331','632','6422']) code;
            insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai,updated_by)
                values ('%1$s','SUP1','0101234567','Supplier 1',true,true,1,'test');
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
                values ('%1$s','156','K1','G1','VT1','Vat tu 1','kg',0,0,2026,1);
            """.formatted(mst));
    }

    @AfterEach void finish() throws Exception {
        if (db != null) try (Connection c = db) { c.rollback(); }
    }

    /** The screen has no fee field: the fee is a second entry, declared by the "fee" allocation. */
    @Test void feeAllocationToStockAccountEntersTheStockValueAndTheIssueCost() throws Exception {
        var req = voucher("VND", "1000000", "50000");
        var line = stock(req);
        allocate(line, "e1", "goods", "1000000");
        allocate(line, "e2", "fee", "50000");
        post(req);
        assertStockMatchesLedger("1050000");

        execute("""
            insert into public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_co,tk_co_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('X1','%s','HX1','2026-01-20','156','K1','VT1',10,0,0)
            """.formatted(mst));
        var preview = one("portal_v2.cost_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("from", "2026-01-01").put("to", "2026-01-31"));
        JsonNode issue = null;
        for (JsonNode move : preview.get("movements")) if ("X1".equals(move.get("lineId").asText())) issue = move;
        assertNotNull(issue);
        assertEquals("1050000", issue.get("computedAmount").asText());
    }

    @Test void chiPhiOnTheStockLineIsAddedOnceWithAndWithoutAllocations() throws Exception {
        var plain = voucher("VND", "1000000", "50000");
        stock(plain).put("chiPhi", "50000");
        post(plain);
        assertStockMatchesLedger("1050000");

        var declared = voucher("VND", "1000000", "50000");
        var line = stock(declared).put("chiPhi", "50000");
        allocate(line, "e1", "goods", "1000000");
        allocate(line, "e2", "fee", "50000");
        post(declared);
        assertStockMatchesLedger("2100000");

        var goodsOnly = voucher("VND", "1050000", null);
        allocate(stock(goodsOnly).put("thanhTien", "1000000").put("chiPhi", "50000"), "e1", "goods", "1050000");
        post(goodsOnly);
        assertStockMatchesLedger("3150000");
    }

    @Test void lineAmountThatAlreadyIncludesTheFeeIsNotChargedTwice() throws Exception {
        var req = voucher("VND", "1050000", null);
        stock(req).put("donGiaBan", "100000").put("thanhTien", "1050000").put("chiPhi", "50000");
        post(req);
        assertStockMatchesLedger("1050000");
    }

    /** 7 x 142.857 is not 1.000.000: a rounded unit price must not make the fee count twice. */
    @Test void includedFeeIsNotChargedTwiceWhenTheUnitPriceWasRounded() throws Exception {
        var req = voucher("VND", "1050000", null);
        stock(req).put("soLuong", "7").put("donGiaBan", "142857").put("chiPhi", "50000");
        post(req);
        assertStockMatchesLedger("1050000");
    }

    @Test void feeOutsideTheLineAmountIsAddedWhenTheUnitPriceWasRounded() throws Exception {
        var req = voucher("VND", "1000000", "50000");
        stock(req).put("soLuong", "7").put("donGiaBan", "142857").put("chiPhi", "50000");
        post(req);
        assertStockMatchesLedger("1050000");
    }

    @Test void includedFeeIsNotChargedTwiceInForeignCurrency() throws Exception {
        var req = voucher("USD", "105.00", null);
        ((ObjectNode) req.get("payload")).put("rate", "25000");
        stock(req).put("soLuong", "7").put("donGiaBan", "14.29").put("chiPhi", "5");
        post(req);
        assertStockMatchesLedger("2625000");
    }

    @Test void feeBookedToAnExpenseAccountStaysOutOfTheStockValue() throws Exception {
        var req = voucher("VND", "1000000", "50000");
        ((ObjectNode) req.get("payload").get("entries").get(1)).put("debit", "6422");
        var line = stock(req);
        allocate(line, "e1", "goods", "1000000");
        allocate(line, "e2", "fee", "50000");
        post(req);
        assertStockMatchesLedger("1000000");
    }

    @Test void foreignCurrencyRoundsTheFeeLikeItsOwnLedgerEntry() throws Exception {
        var req = voucher("USD", "100.02", "5.02");
        ((ObjectNode) req.get("payload")).put("rate", "25025");
        var line = stock(req);
        allocate(line, "e1", "goods", "100.02").put("currency", "USD");
        allocate(line, "e2", "fee", "5.02").put("currency", "USD");
        post(req);
        // 2503000.5 and 125625.5 are rounded one by one, like the two ledger entries.
        assertStockMatchesLedger("2628627");
    }

    @Test void feeWithoutQuantityIsStillRefused() throws Exception {
        var req = voucher("VND", "50000", null);
        stock(req).put("soLuong", "0").put("thanhTien", "0").put("chiPhi", "50000");
        assertThrows(SQLException.class, () -> post(req));
    }

    private ObjectNode voucher(String currency, String goods, String fee) {
        var req = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", "2026")
                .put("id", UUID.randomUUID().toString()).put("day", "2026-01-12").put("kind", "phieunhapvattucongcu")
                .put("title", "Nhap");
        var payload = req.putObject("payload").put("currency", currency).put("schemaVersion", 4);
        payload.putObject("header").put("tenDonVi", "Supplier 1");
        var entries = payload.putArray("entries");
        entries.addObject().put("lineId", "e1").put("debit", "156").put("credit", "331").put("amount", goods);
        if (fee != null) entries.addObject().put("lineId", "e2").put("debit", "156").put("credit", "331").put("amount", fee);
        return req;
    }

    private ObjectNode stock(ObjectNode req) {
        String goods = req.get("payload").get("entries").get(0).get("amount").asText();
        return ((ObjectNode) req.get("payload")).putArray("stockIn").addObject().put("maKhoNhap", "K1").put("maVatTu", "VT1")
                .put("tkNhap", "156").put("soLuong", "10").put("thanhTien", goods).put("dongHachToan", "1");
    }

    private ObjectNode allocate(ObjectNode line, String entry, String role, String amount) {
        ArrayNode allocations = line.has("allocations") ? (ArrayNode) line.get("allocations") : line.putArray("allocations");
        return allocations.addObject().put("entryId", entry).put("role", role).put("amount", amount);
    }

    private void post(ObjectNode req) throws Exception {
        one("portal_v2.review_submit_v1", req);
        var decide = json.createObjectNode().put("mst", mst).put("uid", "reviewer").put("id", req.get("id").asText())
                .put("year", "2026").put("validReason", true);
        one("portal_v2.review_decide_v1", decide.put("version", 1).put("action", "approve"));
        one("portal_v2.review_decide_v1", decide.put("version", 2).put("action", "post"));
    }

    private void assertStockMatchesLedger(String expected) throws SQLException {
        assertEquals(expected, scalar("select sum(thanh_tien)::bigint::text from public.tblchungtu_dtl_nhapvattu where mst='" + mst + "'"));
        assertEquals(expected, scalar("select sum(so_tien_no)::bigint::text from public.tblgiaodich_taikhoan where mst='" + mst
                + "' and sohieutk='156'"));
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

    private JsonNode one(String proc, ObjectNode params) throws Exception {
        try (var st = db.prepareStatement("call " + proc + "(?::text,'fixa'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        ObjectNode row = json.createObjectNode();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("fetch all from fixa")) {
            var meta = rs.getMetaData();
            assertTrue(rs.next(), proc);
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                String text = rs.getString(i);
                if (text != null && meta.getColumnTypeName(i).startsWith("json")) row.set(meta.getColumnLabel(i), json.readTree(text));
                else row.put(meta.getColumnLabel(i), text);
            }
        }
        execute("close fixa");
        return row;
    }
}
