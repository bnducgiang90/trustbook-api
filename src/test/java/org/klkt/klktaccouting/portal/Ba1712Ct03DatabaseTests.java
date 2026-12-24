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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/** CT03 (Human, 23/12/2026): purchase invoices against the entries. Made-up data, rolled back after each test. */
@ScratchDatabaseTest
class Ba1712Ct03DatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "97" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private Connection db;
    private int invoices;

    @BeforeEach void start() throws Exception {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        db = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        db.setAutoCommit(false);
        execute("""
            insert into purchase.unit(mst,name) values ('%1$s','CT03');
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','author',false),('%1$s','reviewer',true),('%1$s','second',true);
            insert into purchase.period(mst,month,is_open) values ('%1$s','2026-01-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager'),('%1$s','author','accountant');
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['1111','1121','1331','156','211','331','515','6422']) code;
            """.formatted(mst));
    }

    @AfterEach void finish() throws Exception {
        if (db == null) return;
        try (Connection connection = db) {
            connection.rollback();
        }
    }

    // ---- the QA case: invoice 1.100.000, entries 100

    @Test void theQaCaseIsRefusedAtEveryStepFromSubmit() throws Exception {
        var bad = payment(entry("6422", "1111", 100), invoice(1_000_000, 100_000));
        var refused = fails("portal_v2.review_submit_v1", bad);
        assertEquals(400, refused.get("status").asInt(), refused.toString());
        assertTrue(codes(refused.get("errors")).contains("invoice_tax_mismatch") || codes(refused.get("errors")).contains("invoice_goods_mismatch"),
                refused.toString());
        var direct = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", "2026").put("kind", "phieuchitienmat")
                .put("day", "2026-01-05").put("sourceId", UUID.randomUUID().toString());
        direct.set("payload", payment(entry("6422", "1111", 100), invoice(1_000_000, 100_000)).get("payload"));
        assertEquals(400, fails("portal_v2.core_direct_prepare_v1", direct).get("status").asInt());
        assertEquals("0", scalar("select count(*) from portal_v2.voucher_number_registry where mst='" + mst + "'"));

        // Vouchers stored before the rule: approve, sign and post check again; return stays open.
        var pending = goodPayment();
        one("portal_v2.review_submit_v1", pending);
        spoil(pending);
        assertBlocked(decision(pending, 1, "approve"));
        assertEquals("pending|1", scalar(state(pending)));
        var returned = one("portal_v2.review_decide_v1", decision(pending, 1, "return"));
        assertEquals("returned", returned.get("state").asText());

        var approved = goodPayment();
        one("portal_v2.review_submit_v1", approved);
        one("portal_v2.review_decide_v1", decision(approved, 1, "approve"));
        spoil(approved);
        assertBlocked(decision(approved, 2, "post"));
        execute("insert into portal_v2.voucher_signer(mst,uid) values ('" + mst + "','second')");
        execute("update portal_v2.voucher_review set signing_required=true where id='" + approved.get("id").asText() + "'");
        assertBlocked(decision(approved, 2, "sign").put("uid", "second"));
        assertEquals("approved|2", scalar(state(approved)));
        assertEquals("0", scalar("select count(*) from public.tblchungtu_hdr where mst='" + mst + "'"));
    }

    @Test void aDraftKeepsAMismatchAndSubmitTakesTheFixedVoucherOnce() throws Exception {
        var request = payment(entry("6422", "1111", 100), invoice(1_000_000, 100_000));
        var saved = one("portal_v2.work_save_v1", draft(request, 0));
        assertEquals(1, saved.get("version").asInt());
        assertEquals(400, fails("portal_v2.review_submit_v1", request).get("status").asInt());
        ((ObjectNode) request.get("payload")).set("entries", goodPayment().at("/payload/entries"));
        assertEquals("pending", one("portal_v2.review_submit_v1", request).get("state").asText());
        assertEquals("1", scalar("select count(*) from portal_v2.voucher_review where mst='" + mst + "'"));
    }

    @Test void aPostedVoucherIsNotCheckedAgain() throws Exception {
        var request = goodPayment();
        one("portal_v2.review_submit_v1", request);
        one("portal_v2.review_decide_v1", decision(request, 1, "approve"));
        one("portal_v2.review_decide_v1", decision(request, 2, "post"));
        spoil(request);
        assertEquals("posted", one("portal_v2.review_decide_v1", decision(request, 2, "post")).get("state").asText());
    }

    // ---- the table of the approval, through the preview procedure

    @Test void theRefusedRowsNameTheCellAndTheFigures() throws Exception {
        var goods = invoice(1_000_000, 100_000);
        // 1: no tax line
        assertIssue(check("phieunhapvattucongcu", doc(List.of(entry("156", "331", 1_000_000)), goods)), "error",
                "invoice_tax_mismatch", "invoiceIn", 1, "tienThue", "100000", "0",
                "Hóa đơn có thuế 100.000 nhưng chưa có dòng Nợ 133. Thêm dòng thuế hoặc đánh dấu Không khấu trừ.");
        // 2: one dong off
        assertIssue(check("phieunhapvattucongcu", doc(List.of(entry("156", "331", 1_000_000), entry("1331", "331", 99_999)), goods)),
                "error", "invoice_tax_mismatch", "entries", 2, "amount", "100000", "99999",
                "Thuế trên hóa đơn là 100.000, hạch toán Nợ 133 là 99.999, lệch 1.");
        // 3: goods short
        assertIssue(check("phieuchitienmat", doc(List.of(entry("156", "1111", 999_999), entry("1331", "1111", 100_000)), goods)),
                "error", "invoice_goods_mismatch", "entries", 1, "amount", "1000000", "999999",
                "Tiền hàng trên hóa đơn là 1.000.000, hạch toán mới có 999.999.");
        // 4: one goods line too large
        assertIssue(check("chungtunganhang", doc(List.of(entry("156", "1121", 10_000_000), entry("1331", "1121", 100_000)), goods)),
                "error", "invoice_goods_mismatch", "entries", 1, "amount", "1000000", "10000000",
                "Tiền hàng trên hóa đơn là 1.000.000, hạch toán là 10.000.000. Nếu có khoản không có hóa đơn, tách thành dòng riêng.");
        // 12: a journal voucher with the wrong tax
        assertIssue(check("chungtughiso", doc(List.of(entry("1331", "331", 10_000)), goods)),
                "error", "invoice_tax_mismatch", "entries", 1, "amount", "100000", "10000", null);
        // 15: an asset increase short of the invoice
        assertIssue(check("tangtaisan", doc(List.of(entry("211", "331", 40_000_000), entry("1331", "331", 5_000_000)),
                        invoice(50_000_000, 5_000_000))),
                "error", "invoice_goods_mismatch", "entries", 1, "amount", "50000000", "40000000", null);
    }

    @Test void theWarningRowsGoOn() throws Exception {
        var goods = invoice(1_000_000, 100_000);
        // 5: several cost lines, more than the invoice
        assertWarning(check("phieunhapvattucongcu",
                        doc(List.of(entry("156", "331", 1_000_000), entry("1331", "331", 100_000), entry("156", "1111", 50_000)), goods)),
                "invoice_goods_mismatch");
        // 8: a payment of a debt that carries an invoice
        var debt = check("chungtunganhang", doc(List.of(entry("331", "1121", 1_100_000)), goods));
        assertWarning(debt, "invoice_tax_mismatch");
        assertWarning(debt, "invoice_goods_mismatch");
        // 13: the goods arrived earlier, the journal voucher books only the tax
        assertWarning(check("chungtughiso", doc(List.of(entry("1331", "331", 100_000)), goods)), "invoice_goods_mismatch");
        // 14: a negative adjustment invoice
        assertWarning(check("phieuchitienmat", doc(List.of(entry("6422", "1111", 1_000)), invoice(-200_000, -20_000))),
                "invoice_tax_mismatch");
        // The same four pass a real submit.
        for (var request : List.of(
                voucher("phieuchitienmat", doc(List.of(entry("6422", "1111", 1_000_000), entry("1331", "1111", 100_000),
                        entry("6422", "1111", 50_000)), invoice(1_000_000, 100_000))),
                voucher("chungtunganhang", doc(List.of(entry("331", "1121", 1_100_000)), invoice(1_000_000, 100_000))),
                voucher("chungtughiso", doc(List.of(entry("1331", "331", 100_000)), invoice(1_000_000, 100_000))),
                voucher("phieuchitienmat", doc(List.of(entry("6422", "1111", 1_000)), invoice(-200_000, -20_000))))) {
            assertEquals("pending", one("portal_v2.review_submit_v1", request).get("state").asText());
        }
    }

    @Test void theAllowedRowsAreSilent() throws Exception {
        var goods = invoice(1_000_000, 100_000);
        // 6: bought and partly paid in the same voucher
        assertClean(check("phieunhapvattucongcu", doc(List.of(entry("156", "331", 1_000_000), entry("1331", "331", 100_000),
                entry("331", "1111", 300_000)), goods)));
        // 7: paying an old debt, no invoice
        assertClean(check("phieuchitienmat", doc(List.of(entry("331", "1111", 300_000)))));
        // 9: two invoices, compared by their totals
        assertClean(check("phieunhapvattucongcu", doc(List.of(entry("156", "331", 3_000_000), entry("1331", "331", 300_000)),
                goods, invoice(2_000_000, 200_000))));
        // 10: tax that cannot be deducted
        assertClean(check("phieuchitienmat", doc(List.of(entry("6422", "1111", 1_000_000).put("thueKhongKhauTru", 100_000)),
                invoice(1_000_000, 100_000).put("khongKhauTru", true))));
        // 11: import duty and import VAT
        assertClean(check("phieunhapvattucongcu", doc(List.of(entry("156", "331", 1_000_000), entry("156", "3333", 200_000),
                entry("1331", "33312", 120_000), entry("1331", "331", 100_000)), goods)));
        // A discount on the invoice, a payment discount, an internal transfer and the month-end offset in one voucher.
        assertClean(check("phieuchitienmat", doc(List.of(entry("6422", "1111", 900_000), entry("1331", "1111", 90_000),
                        entry("331", "515", 9_000), entry("211", "241", 5_000_000), entry("3331", "1331", 40_000)),
                invoice(1_000_000, 90_000).put("giamTru", 100_000).put("tongTien", 990_000))));
    }

    // Posting adds non-deductible tax to the cost by itself: booking it as well must not be advised as "its own line".
    @Test void nonDeductibleTaxBookedInTheEntriesIsExplained() throws Exception {
        var bill = invoice(1_000_000, 100_000).put("khongKhauTru", true);
        String say = "Thuế không khấu trừ 100.000 được tự cộng khi ghi sổ. Hạch toán chỉ nhập tiền hàng 1.000.000, bỏ phần thuế.";
        // The entries carry the mark posting reads; the amounts also hold the tax, in one line or in a line of its own.
        var one = check("phieuchitienmat", doc(List.of(entry("6422", "1111", 1_100_000).put("thueKhongKhauTru", 100_000)), bill));
        assertIssue(one, "error", "invoice_goods_mismatch", "entries", 1, "amount", "1000000", "1100000", say);
        assertEquals(1, one.get("issues").size(), one.toString());
        var split = check("phieuchitienmat", doc(List.of(entry("6422", "1111", 1_000_000).put("thueKhongKhauTru", 100_000),
                entry("6422", "1111", 100_000)), bill));
        assertWarning(split, "invoice_goods_mismatch");
        assertEquals(say, split.at("/warnings/0/message").asText(), split.toString());
        // Any other excess keeps the usual sentence.
        assertIssue(check("phieuchitienmat", doc(List.of(entry("6422", "1111", 1_150_000)), bill)),
                "error", "invoice_goods_mismatch", "entries", 1, "amount", "1000000", "1150000",
                "Tiền hàng trên hóa đơn là 1.000.000, hạch toán là 1.150.000. Nếu có khoản không có hóa đơn, tách thành dòng riêng.");
    }

    // The goods amount of an import invoice or declaration may already include the import duty (Có 3333).
    @Test void theImportGoodsAmountMayIncludeTheImportDuty() throws Exception {
        var entries = List.of(entry("156", "331", 1_000_000), entry("156", "3333", 200_000), entry("1331", "33312", 120_000));
        assertClean(check("phieunhapvattucongcu", doc(entries, invoice(1_200_000, 120_000))));
        assertClean(check("phieunhapvattucongcu", doc(entries, invoice(1_000_000, 120_000))));
        assertIssueCode(check("phieunhapvattucongcu", doc(entries, invoice(1_100_000, 120_000))), "error", "invoice_goods_mismatch");
        // Only the import duty: another tax credited in the same voucher is not added.
        assertIssueCode(check("phieunhapvattucongcu", doc(List.of(entry("156", "331", 1_000_000), entry("156", "3332", 200_000),
                entry("1331", "33312", 120_000)), invoice(1_200_000, 120_000))), "error", "invoice_goods_mismatch");
    }

    @Test void foreignCurrencyComparesToTheCent() throws Exception {
        var request = doc(List.of(entry("156", "331", "99.99"), entry("1331", "331", "10.00")), invoice("99.99", "10.00", "109.99"));
        request.put("currency", "USD").put("rate", 25000);
        assertClean(check("phieunhapvattucongcu", request));
        ((ObjectNode) request.at("/entries/0")).put("amount", "99.98");
        assertIssue(check("phieunhapvattucongcu", request), "error", "invoice_goods_mismatch", "entries", 1, "amount", "99.99", "99.98",
                "Tiền hàng trên hóa đơn là 99,99, hạch toán mới có 99,98.");
    }

    @Test void vouchersWithAllocationsAreCheckedToo() throws Exception {
        // The goods are allocated, the tax of the invoice is not booked anywhere.
        var goodsOnly = invoice(1_000_000, 100_000);
        allocate(goodsOnly, "goods", "a", 1_000_000);
        var request = doc(List.of(entry("156", "331", 1_000_000).put("lineId", "a")), goodsOnly);
        request.put("schemaVersion", 4);
        assertIssueCode(check("phieunhapvattucongcu", request), "error", "invoice_tax_mismatch");
        // One invoice allocated, a second one with nothing.
        var first = invoice(1_000_000, 100_000);
        allocate(first, "goods", "a", 1_000_000);
        allocate(first, "tax_deductible", "b", 100_000);
        var two = doc(List.of(entry("156", "331", 1_000_000).put("lineId", "a"), entry("1331", "331", 100_000).put("lineId", "b")),
                first, invoice(5_000_000, 500_000));
        two.put("schemaVersion", 4);
        assertIssueCode(check("phieunhapvattucongcu", two), "error", "invoice_tax_mismatch");
    }

    @Test void theNonDeductibleMarkIsReadWhenAbsentFalseOrTrue() throws Exception {
        var entries = List.of(entry("156", "331", 1_000_000), entry("1331", "331", 100_000));
        assertClean(check("phieunhapvattucongcu", doc(entries, invoice(1_000_000, 100_000))));
        assertClean(check("phieunhapvattucongcu", doc(entries, invoice(1_000_000, 100_000).put("khongKhauTru", false))));
        assertIssueCode(check("phieunhapvattucongcu", doc(entries, invoice(1_000_000, 100_000).put("khongKhauTru", true))),
                "error", "invoice_tax_mismatch");
    }

    // SA, 23/12/2026: a line with tax or a total needs its goods amount.
    @Test void anInvoiceLineNeedsItsGoodsAmount() throws Exception {
        var entries = List.of(entry("156", "331", 1_000_000), entry("1331", "331", 100_000));
        var missing = invoice(1_000_000, 100_000);
        missing.remove("tienHang");
        var result = check("phieunhapvattucongcu", doc(entries, missing));
        assertIssue(result, "error", "invoice_goods_missing", "invoiceIn", 1, "tienHang", null, null, "Nhập tiền hàng trên hóa đơn");
        assertEquals(1, result.get("issues").size(), result.toString());
        assertEquals(400, fails("portal_v2.review_submit_v1", voucher("phieuchitienmat", doc(entries, missing))).get("status").asInt());
        var totalOnly = json.createObjectNode().put("soHoaDon", "3").put("tongTien", 1_100_000);
        assertIssueCode(check("phieunhapvattucongcu", doc(entries, totalOnly)), "error", "invoice_goods_missing");
        // An explicit zero is a value; a line without any money is not checked.
        assertClean(check("phieuchitienmat", doc(List.of(entry("1331", "1111", 100_000)), invoice(0, 100_000))));
        assertClean(check("phieuchitienmat", doc(List.of(entry("6422", "1111", 5)), json.createObjectNode().put("soHoaDon", "4"))));
    }

    @Test void anUnreadableNumberIsABadRequest() throws Exception {
        var entries = List.of(entry("6422", "1111", 100));
        for (var payload : List.of(
                doc(entries, invoice(100, 10).put("tienThue", "abc")),
                doc(entries, invoice(100, 10).put("giamTru", "1.100.000")),
                doc(List.of(entry("6422", "1111", "1.100.000")), invoice(100, 10)))) {
            var result = check("phieuchitienmat", payload);
            assertFalse(result.get("ok").asBoolean(), result.toString());
            assertTrue(codes(result.get("issues")).contains("invalid_number"), result.toString());
            var refused = fails("portal_v2.review_submit_v1", voucher("phieuchitienmat", payload));
            assertEquals(400, refused.get("status").asInt(), refused.toString());
        }
        var allocated = invoice(100, 10).put("giamTru", "abc");
        allocate(allocated, "goods", "a", 100);
        var request = doc(List.of(entry("6422", "1111", 100).put("lineId", "a")), allocated);
        request.put("schemaVersion", 4);
        assertEquals(400, fails("portal_v2.review_submit_v1", voucher("phieuchitienmat", request)).get("status").asInt());
    }

    @Test void onlyPurchaseInvoicesOfTheKindsWithTheTabAreChecked() throws Exception {
        // A purchase of the Mua hàng screen is built by the server and is not judged here.
        assertClean(check("purchase.receipt", doc(List.of(entry("156", "331", 100)), invoice(1_000_000, 100_000))));
        // Sales invoices are not checked in this version.
        var sale = doc(List.of(entry("131", "511", 100)));
        sale.putArray("invoiceOut").add(invoice(1_000_000, 100_000));
        assertClean(check("banhangthutiensau", sale));
        // A draft is never stopped by the rule.
        var draft = check("phieuchitienmat", doc(List.of(entry("6422", "1111", 100)), invoice(1_000_000, 100_000)), "draft");
        assertTrue(draft.get("ok").asBoolean(), draft.toString());
    }

    // The reviewer reads warnings from the history, as for stock; the screen takes the newest of these events.
    @Test void theWarningsReachTheReviewerInTheHistory() throws Exception {
        var request = voucher("chungtughiso", doc(List.of(entry("1331", "331", 100_000)), invoice(1_000_000, 100_000)));
        var sent = one("portal_v2.review_submit_v1", request);
        assertEquals(List.of("invoice_goods_mismatch"), codes(sent.get("warnings")), sent.toString());
        one("portal_v2.review_decide_v1", decision(request, 1, "return"));
        one("portal_v2.review_submit_v1", request.deepCopy().put("version", 2));
        var approved = one("portal_v2.review_decide_v1", decision(request, 3, "approve"));
        assertEquals(List.of("invoice_goods_mismatch"), codes(approved.get("warnings")), approved.toString());
        one("portal_v2.review_decide_v1", decision(request, 4, "post"));

        var history = json.readTree(scalar("select history::text from portal_v2.voucher_review where id='"
                + request.get("id").asText() + "'"));
        var seen = new ArrayList<String>();
        for (var event : history) {
            String action = event.get("action").asText();
            if (action.equals("return")) continue;
            seen.add(action);
            assertEquals(List.of("invoice_goods_mismatch"), codes(event.get("warnings")), action + " " + event);
            assertEquals("Tiền hàng trên hóa đơn là 1.000.000, hạch toán chưa có dòng tiền hàng.",
                    event.at("/warnings/0/message").asText());
        }
        assertEquals(List.of("submit", "resubmit", "approve", "post"), seen);
    }

    // ---- fixtures

    private ObjectNode entry(String debit, String credit, Object amount) {
        var line = json.createObjectNode().put("debit", debit).put("credit", credit);
        line.set("amount", json.valueToTree(amount));
        return line;
    }

    private ObjectNode invoice(long goods, long tax) {
        return invoice(String.valueOf(goods), String.valueOf(tax), String.valueOf(goods + tax));
    }

    private ObjectNode invoice(String goods, String tax, String total) {
        return json.createObjectNode().put("soHoaDon", String.valueOf(++invoices)).put("kyHieu", "C26").put("ngayHoaDon", "2026-01-05")
                .put("maSoThue", "0123456789").put("nguoiMuaBan", "Seller").put("tienHang", goods).put("thueSuat", 10)
                .put("tienThue", tax).put("tongTien", total);
    }

    private void allocate(ObjectNode line, String role, String entryId, long amount) {
        var list = line.has("allocations") ? (ArrayNode) line.get("allocations") : line.putArray("allocations");
        list.addObject().put("role", role).put("entryId", entryId).put("amount", amount);
    }

    private ObjectNode doc(List<ObjectNode> entries, ObjectNode... invoices) {
        var payload = json.createObjectNode().put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "Seller").put("maSoThue", "0123456789");
        var lines = payload.putArray("entries");
        entries.forEach(line -> lines.add(line.deepCopy()));
        if (invoices.length > 0) {
            var list = payload.putArray("invoiceIn");
            for (var invoice : invoices) list.add(invoice.deepCopy());
        }
        return payload;
    }

    private ObjectNode voucher(String kind, ObjectNode payload) {
        var request = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", "2026")
                .put("id", UUID.randomUUID().toString()).put("day", "2026-01-05").put("kind", kind).put("title", "CT03");
        request.set("payload", payload);
        return request;
    }

    private ObjectNode payment(ObjectNode entry, ObjectNode invoice) {
        return voucher("phieuchitienmat", doc(List.of(entry), invoice));
    }

    private ObjectNode goodPayment() {
        return voucher("phieuchitienmat", doc(List.of(entry("6422", "1111", 1_000_000), entry("1331", "1111", 100_000)),
                invoice(1_000_000, 100_000)));
    }

    /** A voucher stored with a mismatch, as one accepted before this rule. */
    private void spoil(ObjectNode request) throws SQLException {
        execute("update portal_v2.voucher_review set payload=jsonb_set(payload,'{entries,0,amount}','100') where id='"
                + request.get("id").asText() + "'");
    }

    private String state(ObjectNode request) {
        return "select concat_ws('|',state,version) from portal_v2.voucher_review where id='" + request.get("id").asText() + "'";
    }

    private ObjectNode decision(ObjectNode request, int version, String action) {
        return json.createObjectNode().put("mst", mst).put("uid", "reviewer").put("id", request.get("id").asText())
                .put("year", "2026").put("version", version).put("action", action).put("validReason", true).put("reason", "CT03");
    }

    private ObjectNode draft(ObjectNode request, int version) {
        var draft = json.createObjectNode().put("mst", mst).put("owner", "author").put("category", "vouchers")
                .put("id", request.get("id").asText()).put("title", "Draft").put("date", "2026-01-05").put("version", version);
        var details = (ObjectNode) request.get("payload").deepCopy();
        details.put("kindKey", request.get("kind").asText());
        draft.set("details", details);
        return draft;
    }

    private JsonNode check(String kind, ObjectNode payload) throws Exception {
        return check(kind, payload, "submit");
    }

    private JsonNode check(String kind, ObjectNode payload, String mode) throws Exception {
        var params = json.createObjectNode().put("mst", mst).put("kind", kind).put("day", "2026-01-05").put("mode", mode);
        params.set("payload", payload);
        return one("portal_v2.voucher_check_v1", params);
    }

    // ---- assertions

    private static List<String> codes(JsonNode issues) {
        var codes = new ArrayList<String>();
        issues.forEach(issue -> codes.add(issue.path("code").asText()));
        return codes;
    }

    private void assertClean(JsonNode result) {
        assertTrue(result.get("ok").asBoolean(), result.toString());
        for (String list : new String[]{"issues", "warnings"}) {
            assertTrue(codes(result.get(list)).stream().noneMatch(code -> code.startsWith("invoice_")), result.toString());
        }
    }

    private void assertWarning(JsonNode result, String code) {
        assertTrue(result.get("ok").asBoolean(), result.toString());
        assertTrue(codes(result.get("warnings")).contains(code), result.toString());
    }

    private JsonNode assertIssueCode(JsonNode result, String severity, String code) {
        assertFalse(result.get("ok").asBoolean(), result.toString());
        for (var issue : result.get("issues")) {
            if (code.equals(issue.path("code").asText())) {
                assertEquals(severity, issue.path("severity").asText(), issue.toString());
                return issue;
            }
        }
        return fail("no " + code + ": " + result);
    }

    private void assertIssue(JsonNode result, String severity, String code, String tab, int row, String field,
                             String expected, String actual, String message) {
        var issue = assertIssueCode(result, severity, code);
        assertEquals(tab + "|" + row + "|" + field, issue.path("tab").asText() + "|" + issue.path("row").asInt() + "|"
                + issue.path("field").asText(), issue.toString());
        if (expected != null) assertEquals(expected, issue.path("expected").asText(), issue.toString());
        if (actual != null) assertEquals(actual, issue.path("actual").asText(), issue.toString());
        if (message != null) assertEquals(message, issue.path("message").asText());
        assertTrue(issue.has("currency") && issue.has("entryId") && issue.has("delta"), issue.toString());
    }

    private void assertBlocked(ObjectNode decision) throws Exception {
        var refused = fails("portal_v2.review_decide_v1", decision);
        assertEquals(400, refused.get("status").asInt(), refused.toString());
        assertTrue(codes(refused.get("errors")).stream().anyMatch(code -> code.startsWith("invoice_")), refused.toString());
    }

    // ---- database

    private void execute(String sql) throws SQLException {
        try (Statement statement = db.createStatement()) { statement.execute(sql); }
    }

    private String scalar(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet row = statement.executeQuery(sql)) {
            assertTrue(row.next(), sql);
            return row.getString(1);
        }
    }

    private JsonNode one(String procedure, ObjectNode params) throws Exception {
        try (var statement = db.prepareStatement("call " + procedure + "(?::text,'ct03'::refcursor)")) {
            statement.setString(1, params.toString());
            statement.execute();
        }
        var rows = json.createArrayNode();
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery("fetch all from ct03")) {
            var meta = result.getMetaData();
            while (result.next()) {
                var row = rows.addObject();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    String name = meta.getColumnLabel(i), type = meta.getColumnTypeName(i), text = result.getString(i);
                    if (text == null) row.putNull(name);
                    else if (type.startsWith("json")) row.set(name, json.readTree(text));
                    else if (type.equals("bool")) row.put(name, result.getBoolean(i));
                    else if (type.equals("int4") || type.equals("int8")) row.put(name, result.getLong(i));
                    else row.put(name, text);
                }
            }
        }
        execute("close ct03");
        assertEquals(1, rows.size(), procedure);
        return rows.get(0);
    }

    /** Runs a call that must fail and returns the HTTP body the API would send, plus its status. */
    private ObjectNode fails(String procedure, ObjectNode params) throws Exception {
        Savepoint point = db.setSavepoint();
        SQLException error = assertThrows(SQLException.class, () -> one(procedure, params));
        db.rollback(point);
        var response = new VoucherErrors().database(error);
        return ((ObjectNode) response.getBody()).put("status", response.getStatusCode().value());
    }
}
