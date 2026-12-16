package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-PARTNER-MERGE-01 step 5: vouchers still carrying old codes are posted on the common partner. */
@ScratchDatabaseTest
class PartnerPostingDatabaseTests {
    private final String mst = PartnerTestDb.newMst();
    private Connection db;
    private String anPhat;
    private String binhMinh;

    @BeforeEach void start() throws Exception {
        db = PartnerTestDb.open();
        PartnerTestDb.seedOldCatalogues(db, mst);
        PartnerTestDb.execute(db, """
            insert into purchase.period(mst,month,is_open) values ('%1$s','2026-02-01',true);
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','author',false),('%1$s','reviewer',true);
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','reviewer','manager'),('%1$s','author','accountant');
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,(code in ('131','331'))::int,0,0
                from unnest(array['1111','1121','131','1331','156','331','511','642']) code;
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
                values ('%1$s','156','K','G','A','Item','kg',10,100000,2026,1);
            """.formatted(mst));
        one("select portal_v2.partner_migrate_v1($mst)::text");
        anPhat = one("select portal_v2.partner_resolve($mst,'customer','5')");
        binhMinh = one("select portal_v2.partner_resolve($mst,'supplier','5')");
    }

    @AfterEach void finish() throws Exception {
        if (db == null) return;
        try (Connection connection = db) { connection.rollback(); }
    }

    private String one(String sql) throws SQLException {
        return PartnerTestDb.scalar(db, sql.replace("$mst", "'" + mst + "'"));
    }

    private ObjectNode voucher(String debit, String credit, String debitObject, String creditObject) {
        var request = PartnerTestDb.JSON.createObjectNode().put("mst", mst).put("uid", "author").put("year", "2026")
                .put("id", UUID.randomUUID().toString()).put("day", "2026-02-10").put("kind", "chungtughiso").put("title", "Entry");
        var payload = request.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "Buyer");
        var line = payload.putArray("entries").addObject().put("debit", debit).put("credit", credit).put("amount", 100);
        if (debitObject != null) line.put("chiTietNo", debitObject);
        if (creditObject != null) line.put("chiTietCo", creditObject);
        return request;
    }

    private JsonNode review(String procedure, ObjectNode params) throws SQLException {
        return PartnerTestDb.call(db, "portal_v2." + procedure, params).get(0);
    }

    private String post(ObjectNode request) throws SQLException {
        var state = review("review_submit_v1", request);
        for (String action : new String[]{"approve", "post"}) {
            state = review("review_decide_v1", PartnerTestDb.JSON.createObjectNode().put("mst", mst).put("uid", "reviewer")
                    .put("id", request.get("id").asText()).put("year", "2026").put("version", state.get("version").asInt())
                    .put("action", action).put("validReason", true).put("reason", "Entry"));
        }
        return state.get("header_id").asText();
    }

    private String object(String header, String account) throws SQLException {
        return one("select doituong from public.tblgiaodich_taikhoan where mst=$mst and hdr_id='" + header
                + "' and sohieutk='" + account + "'");
    }

    private String roles(String partner) throws SQLException {
        return one("select concat_ws('/',khach_hang::text,nha_cungcap::text,version::text) "
                + "from public.tblkhachhang_nhacungcap where mst=$mst and id='" + partner + "'");
    }

    private String earlierRows() throws SQLException {
        String old = "'s" + mst.substring(2) + "-%'";
        return one("""
            select concat_ws('#',
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tblgiaodich_taikhoan t where mst=$mst and hdr_id like %1$s),
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tblchungtu_hdr t where mst=$mst and id like %1$s),
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tblchungtu_dtl_hachtoan t where mst=$mst and hdr_id like %1$s))"""
                .formatted(old));
    }

    private JsonNode decide(ObjectNode request, JsonNode state, String action) throws SQLException {
        return review("review_decide_v1", PartnerTestDb.JSON.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("id", request.get("id").asText()).put("year", "2026").put("version", state.get("version").asInt())
                .put("action", action).put("validReason", true).put("reason", "Entry"));
    }

    private void partnerCards(String... idAndTax) throws SQLException {
        for (int i = 0; i < idAndTax.length; i += 2) {
            PartnerTestDb.execute(db, "insert into public.tblkhachhang_nhacungcap"
                    + "(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,updated_by) values ('" + mst + "','"
                    + idAndTax[i] + "','" + idAndTax[i + 1] + "','Thử MST',true,true,'test')");
        }
    }

    private JsonNode refusedSubmit(ObjectNode request) throws Exception {
        var before = db.setSavepoint();
        var refused = assertThrows(SQLException.class, () -> review("review_submit_v1", request));
        db.rollback(before);
        assertEquals("V0400", refused.getSQLState(), refused.getMessage());
        var server = ((org.postgresql.util.PSQLException) refused).getServerErrorMessage();
        var detail = (ObjectNode) PartnerTestDb.JSON.readTree(server.getDetail());
        return detail.put("message", server.getMessage());
    }

    @Test void aTaxCodeOfSeveralPartnersCannotBeSubmitted() throws Exception {
        partnerCards("A", "4000000009", "B", "4000000009");
        var second = voucher("131", "331", "A", "4000000009");
        var error = refusedSubmit(second);
        assertEquals("validation_failed", error.get("code").asText());
        assertTrue(error.get("message").asText().contains("Chi tiết Có TK 331: mã số thuế 4000000009 có nhiều đối tác"),
                error.toString());
        assertEquals("entries", error.at("/errors/0/tab").asText(), error.toString());
        assertEquals(1, error.at("/errors/0/line").asInt());
        assertEquals("chiTietCo", error.at("/errors/0/field").asText());
        assertEquals("chiTietNo", refusedSubmit(voucher("131", "511", "4000000009", null)).at("/errors/0/field").asText());
        // An account of the 131 group that asks for no detail still stores a partner code; other text passes as before.
        PartnerTestDb.execute(db, "insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,"
                + "chitiet_doituong,du_no_dau_ky,du_co_dau_ky) values ('" + mst + "','1318','1318',0,1,1,0,0,0)");
        refusedSubmit(voucher("1318", "511", "4000000009", null));
        assertEquals("pending", review("review_submit_v1", voucher("1318", "511", "ghi chú", null)).get("state").asText());
    }

    @Test void aVoucherSubmittedBeforeTheTaxCodeWasSharedStillPosts() throws Exception {
        partnerCards("A", "4000000009");
        var request = voucher("131", "511", "4000000009", null);
        var state = review("review_submit_v1", request);
        state = decide(request, state, "approve");
        partnerCards("B", "4000000009");
        String header = decide(request, state, "post").get("header_id").asText();
        assertEquals("4000000009", object(header, "131"), "the approved voucher is posted as it was written");
    }

    @Test void oldCodesAndATaxCodeOfOnePartnerAreSubmitted() throws Exception {
        partnerCards("A", "4000000009");
        assertEquals("A", object(post(voucher("131", "511", "4000000009", null)), "131"));
        assertEquals(binhMinh, object(post(voucher("331", "1111", "5", null)), "331"));
    }

    @Test void vouchersWithOldCodesPostOnTheCommonPartner() throws Exception {
        String before = earlierRows();
        var payable = voucher("331", "1111", "5", null);
        String paid = post(payable);
        assertEquals(binhMinh, object(paid, "331"), "AC-10: supplier code 5 of the old catalogue");
        assertEquals("5",one("select payload#>>'{entries,0,chiTietNo}' from portal_v2.voucher_review where mst=$mst and id='"
                + payable.get("id").asText() + "'"), "the submitted voucher is not rewritten");
        assertEquals(anPhat, object(post(voucher("131", "511", "5", null)), "131"), "customer code 5");

        var merged = voucher("642", "331", null, "9");
        ((ObjectNode) merged.at("/payload/header")).put("nhaCungCap", "9");
        String header = post(merged);
        assertEquals("7", object(header, "331"));
        assertEquals("7", one("select ma_dv from public.tblchungtu_hdr where mst=$mst and id='" + header + "'"));

        assertEquals(before, earlierRows(), "AC-06: posting touches no earlier line");

        var unknown = voucher("642", "331", null, "999");
        var refused = assertThrows(SQLException.class, () -> review("review_submit_v1", unknown));
        assertTrue(refused.getMessage().contains("không hợp lệ"), refused.getMessage());
    }

    @Test void choosingACustomerForTk331PostsAndAddsTheSupplierRole() throws Exception {
        String before = earlierRows();
        assertEquals("true/false/1", roles("8"));
        String header = post(voucher("642", "331", null, "8"));
        assertEquals("8", object(header, "331"));
        assertEquals("true/true/2", roles("8"), "AC-11");
        assertEquals("supplier/" + header, one("""
            select concat_ws('/',lich_su->0->>'role',lich_su->0->>'ref') from public.tblkhachhang_nhacungcap where mst=$mst and id='8'"""));
        post(voucher("642", "331", null, "8"));
        assertEquals("true/true/2", roles("8"), "a role is added once");
        assertEquals(before, earlierRows(), "AC-06: posting touches no earlier line");
    }

    private String change(UUID id, String action, int version, String supplier) throws SQLException {
        String body = """
            {"date":"2026-01-22","supplier":"%s","series":"AA","invoice":"99","invoiceDate":"2026-01-22","note":"Nhập",
             "lines":[{"account":"156","warehouse":"K","group":"G","sku":"A","qty":1,"price":1000,"vat":0}]}""".formatted(supplier);
        String actor = action.equals("SAVE") || action.equals("SUBMIT") ? "author" : "reviewer";
        return one("select purchase.change_receipt('" + actor + "','" + actor + "',$mst,date '2026-01-01','" + id + "',"
                + version + ",'" + action + "','" + body + "'::jsonb,'x')::text");
    }

    @Test void goodsReceiptAndItsPaymentPostOnTheCommonPartner() throws Exception {
        String before = earlierRows();
        UUID receipt = UUID.randomUUID();
        change(receipt, "SAVE", 0, "5");
        change(receipt, "SUBMIT", 1, "5");
        change(receipt, "APPROVE", 2, "5");
        change(receipt, "POST", 3, "5");
        String header = one("select header_id from purchase.receipt where id='" + receipt + "'");
        assertEquals(anPhat, object(header, "331"), "AC-02 and AC-10: the purchase screen's code 5 is the customer card");
        assertEquals(anPhat, one("select ma_dv from public.tblchungtu_hdr where mst=$mst and id='" + header + "'"));

        String payment = one("select purchase.pay('reviewer',$mst,date '2026-01-01','" + receipt + "','" + UUID.randomUUID()
                + "',date '2026-01-25',1000,'1121')");
        assertEquals(anPhat, object(payment, "331"));

        var workspace = PartnerTestDb.JSON.readTree(one("select purchase.workspace('reviewer',$mst,date '2026-01-01')::text"));
        for (JsonNode document : workspace.get("docs")) {
            if (document.get("id").asText().equals(receipt.toString())) assertEquals(anPhat, document.at("/body/supplier").asText());
        }
        for (JsonNode entry : workspace.get("entries")) {
            if (entry.get("id").asText().equals(receipt.toString())) assertEquals(anPhat, entry.get("supplier").asText());
        }
        var names = workspace.get("partners").findValuesAsText("id");
        assertTrue(names.contains(anPhat) && names.contains("10") && names.contains("7"), "partners with the supplier role");
        assertFalse(names.contains("8") || names.contains("9"), "no plain customer and no merged partner");
        assertEquals(before, earlierRows(), "AC-06");
    }
}
