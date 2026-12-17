package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.portal.PartnerMergeController;
import org.klkt.klktaccouting.controller.voucher.VoucherErrors;
import org.klkt.klktaccouting.core.database.impl.PostgresExecutor;
import org.klkt.klktaccouting.repository.portal.PartnerMergeRepository;
import org.klkt.klktaccouting.service.portal.PartnerMergeService;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * FEAT-PARTNER-MERGE-01 step 6: the four merge routes through controller, service, repository, executor and the
 * procedures of the isolated test database.
 */
@ScratchDatabaseTest
class PartnerMergeDatabaseTests {
    private static final String BASE = "/api/portal/partner-merges";

    private final String mst = PartnerTestDb.newMst();
    private final String otherMst = PartnerTestDb.newMst();
    private Connection db;
    private MockMvc mvc;
    private String anPhat;
    private String binhMinh;

    private record Answer(int status, JsonNode body) {}

    @BeforeEach void start() throws Exception {
        db = PartnerTestDb.open();
        PartnerTestDb.seedOldCatalogues(db, mst);
        sql("""
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager'),('%1$s','author','accountant'),
                ('%2$s','boss','manager');
            insert into public.tblkhachhang_nhacungcap(mst,id,ten_congty,khach_hang,nha_cungcap,updated_by)
                values ('%2$s','OTHER1','Của đơn vị khác',true,false,'test'),('%2$s','OTHER2','Của đơn vị khác',true,false,'test');
            """.formatted(mst, otherMst));
        one("select portal_v2.partner_migrate_v1($mst)::text");
        anPhat = one("select portal_v2.partner_resolve($mst,'customer','5')");
        binhMinh = one("select portal_v2.partner_resolve($mst,'supplier','5')");
        var executor = new PostgresExecutor(new SingleConnectionDataSource(db, true));
        var controller = new PartnerMergeController(
                new PartnerMergeService(new PartnerMergeRepository(executor)), PartnerTestDb.JSON);
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new VoucherErrors()).build();
    }

    @AfterEach void finish() throws Exception {
        if (db == null) return;
        try (Connection connection = db) { connection.rollback(); }
    }

    private void sql(String text) throws SQLException {
        PartnerTestDb.execute(db, text);
    }

    private String one(String text) throws SQLException {
        return PartnerTestDb.scalar(db, text.replace("$mst", "'" + mst + "'"));
    }

    private Answer send(String unit, String uid, MockHttpServletRequestBuilder request) throws Exception {
        Savepoint point = db.setSavepoint();
        var response = mvc.perform(request.requestAttr("user", Map.of("tax_code", unit, "uid", uid)))
                .andReturn().getResponse();
        if (response.getStatus() >= 400) db.rollback(point);
        return new Answer(response.getStatus(), PartnerTestDb.JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8)));
    }

    private Answer postJson(String unit, String uid, String path, JsonNode body) throws Exception {
        return send(unit, uid, post(BASE + path).contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }

    private JsonNode ok(Answer answer) {
        assertEquals(200, answer.status(), String.valueOf(answer.body()));
        return answer.body();
    }

    private void refused(Answer answer, int status, String code) {
        assertEquals(status, answer.status(), String.valueOf(answer.body()));
        assertEquals(code, answer.body().path("code").asText(), String.valueOf(answer.body()));
    }

    private JsonNode list(String query) throws Exception {
        return ok(send(mst, "boss", get(BASE + query)));
    }

    private ObjectNode selection(String keep, String... merge) {
        var body = PartnerTestDb.JSON.createObjectNode().put("keep", keep);
        var others = body.putArray("merge");
        for (String id : merge) others.add(id);
        return body;
    }

    /** The preview a user has just seen, turned into the merge request. */
    private ObjectNode request(String keep, String... merge) throws Exception {
        var seen = ok(postJson(mst, "boss", "/preview", selection(keep, merge)));
        var body = selection(keep, merge).put("id", UUID.randomUUID().toString());
        body.set("versions", seen.get("versions"));
        return body;
    }

    private JsonNode merge(String keep, String... merge) throws Exception {
        return ok(postJson(mst, "boss", "", request(keep, merge)));
    }

    private Answer undo(String id) throws Exception {
        return postJson(mst, "boss", "/" + id + "/undo", PartnerTestDb.JSON.createObjectNode().put("reason", "Ghép nhầm"));
    }

    private String debts() throws SQLException {
        return one("""
            select string_agg(concat_ws(':',account,object,resolved,lines,debit,credit),';' order by account,object)
            from portal_v2.partner_debt_rows($mst,date '2026-01-01',date '2026-12-31')""");
    }

    private String accountTotals() throws SQLException {
        return one("""
            select string_agg(concat_ws(':',account,d,c),';' order by account) from (
                select account, sum(debit) d, sum(credit) c
                from portal_v2.partner_debt_rows($mst,date '2026-01-01',date '2026-12-31') group by account) t""");
    }

    private String books() throws SQLException {
        return one("""
            select concat_ws('#',
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tblgiaodich_taikhoan t where mst=$mst),
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tblchungtu_hdr t where mst=$mst),
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tblchungtu_dtl_hachtoan t where mst=$mst))""");
    }

    /** The parts of a card that a merge and its undo may change. */
    private String card(String id) throws SQLException {
        return one("""
            select concat_ws('/',coalesce(gop_vao,'-'),khach_hang,nha_cungcap,coalesce(du_no,0),coalesce(du_co,0),
                coalesce(du_no_ncc,0),coalesce(du_co_ncc,0),coalesce(ten_congty,''),coalesce(mst_kh_ncc,''),coalesce(dia_chi,''))
            from public.tblkhachhang_nhacungcap where mst=$mst and id='""" + id + "'");
    }

    private static List<String> ids(JsonNode partners) {
        var found = new ArrayList<String>();
        partners.forEach(partner -> found.add(partner.get("id").asText()));
        return found;
    }

    @Test void suggestionsAndHistoryShowWhatStillNeedsAPerson() throws Exception {
        var suggested = ok(send(mst, "author", get(BASE)));
        assertFalse(suggested.get("may_merge").asBoolean(), "an accountant only reads");
        assertEquals(2, suggested.get("total").asInt(), suggested.toString());
        var tax = suggested.at("/rows/0");
        assertEquals("tax_code", tax.get("reason").asText());
        assertFalse(tax.get("needs_check").asBoolean());
        assertEquals(List.of("10", "8"), ids(tax.get("partners")));
        assertTrue(tax.at("/partners/0/is_supplier").asBoolean());
        assertFalse(tax.at("/partners/0/is_customer").asBoolean());
        var name = suggested.at("/rows/1");
        assertEquals("name", name.get("reason").asText());
        assertTrue(name.get("needs_check").asBoolean(), "no tax code: only the same name");
        assertEquals(List.of("12", "13"), ids(name.get("partners")));

        assertEquals(1, list("?search=khong thue").get("total").asInt());
        assertEquals(1, list("?search=2000000008").get("total").asInt());
        assertEquals(1, list("?page=2&size=1").get("rows").size());
        refused(send(mst, "boss", get(BASE + "?tab=all")), 400, "validation_failed");
        refused(send(mst, "boss", get(BASE + "?size=0")), 400, "validation_failed");
        refused(send(mst, "boss", get(BASE + "?page=2147483647")), 400, "validation_failed");

        var done = list("?tab=done");
        assertEquals(1, done.get("total").asInt(), "the pair the migration merged by itself");
        var entry = done.at("/rows/0");
        assertEquals("migration", entry.get("actor").asText());
        assertEquals("7", entry.at("/kept/id").asText());
        assertEquals("9", entry.at("/merged/0/id").asText());
        assertTrue(entry.get("can_undo").asBoolean());
        assertTrue(entry.get("undone_at").isNull());
        assertEquals(1, list("?tab=done&search=cap doi").get("total").asInt());
        assertEquals(0, list("?tab=done&search=an phat").get("total").asInt());
        assertFalse(ok(send(mst, "author", get(BASE + "?tab=done"))).at("/rows/0/can_undo").asBoolean());

        var other = ok(send(otherMst, "boss", get(BASE)));
        assertEquals(List.of("OTHER1", "OTHER2"), ids(other.at("/rows/0/partners")), "only its own unit");
        assertEquals(0, ok(send(otherMst, "boss", get(BASE + "?tab=done"))).get("total").asInt());
    }

    @Test void previewComparesEachCardAndTheResultWithoutChangingAnything() throws Exception {
        String before = card(anPhat) + card(binhMinh) + card("8");
        var body = selection(anPhat, binhMinh, "8").put("mst", otherMst).put("uid", "nobody");
        var seen = ok(postJson(mst, "boss", "/preview", body));
        assertTrue(seen.get("may_merge").asBoolean(), "unit and user come from the session, not from the body");
        assertEquals(anPhat, seen.get("keep").asText());
        assertEquals(List.of(anPhat, binhMinh, "8"), ids(seen.get("partners")));
        assertEquals(3300000, seen.at("/partners/0/turnover/131/debit").asLong());
        assertEquals(2, seen.at("/partners/0/turnover/331/lines").asInt());
        assertEquals(2200000, seen.at("/partners/1/turnover/331/credit").asLong());
        assertEquals(0, seen.at("/partners/1/turnover/131/lines").asInt());
        assertEquals(3300000, seen.at("/after/turnover/131/debit").asLong());
        assertEquals(3300000, seen.at("/after/turnover/331/credit").asLong());
        assertEquals(500000, seen.at("/after/turnover/331/debit").asLong());
        assertEquals(500000, seen.at("/partners/1/du_co_ncc").asLong());
        assertEquals(100000, seen.at("/after/du_no").asLong());
        assertEquals(500000, seen.at("/after/du_co_ncc").asLong());
        assertTrue(seen.at("/after/is_customer").asBoolean() && seen.at("/after/is_supplier").asBoolean());
        var conflicts = new ArrayList<String>();
        seen.get("conflicts").forEach(conflict -> conflicts.add(conflict.get("field").asText()));
        assertEquals(List.of("name", "tax_code", "address"), conflicts);
        assertEquals(3, seen.at("/conflicts/0/values").size());
        assertEquals(1, seen.at("/versions/8").asInt());
        assertEquals(before, card(anPhat) + card(binhMinh) + card("8"));
        assertFalse(ok(postJson(mst, "author", "/preview", selection("8", "10"))).get("may_merge").asBoolean());
    }

    @Test void mergeAddsUpByAccountAndUndoGivesEverySideBack() throws Exception {
        String books = books();
        String debts = debts();
        String totals = accountTotals();
        String kept = card(anPhat);
        String supplier = card(binhMinh);

        var request = request(anPhat, binhMinh);
        request.putObject("values").put("name", "  An Phát Bình Minh ").put("address", "9 Cầu Giấy").putNull("phone");
        var merged = ok(postJson(mst, "boss", "", request));
        assertEquals(anPhat, merged.at("/partner/id").asText());
        assertEquals("An Phát Bình Minh", merged.at("/partner/name").asText());
        assertTrue(merged.at("/partner/is_customer").asBoolean() && merged.at("/partner/is_supplier").asBoolean());
        assertEquals(anPhat, one("select portal_v2.partner_resolve($mst,'supplier','5')"), "the old code follows");

        String after = debts();
        assertTrue(after.contains("131:" + anPhat + ":t:1:3300000:0"), after);
        assertTrue(after.contains("331:" + anPhat + ":t:3:500000:3300000"), "AC-05, one line per account: " + after);
        assertFalse(after.contains(binhMinh), after);
        assertEquals(totals, accountTotals(), "AC-04");
        assertEquals(books, books(), "AC-06");
        String opening = card(anPhat);

        assertEquals(merged, ok(postJson(mst, "boss", "", request)), "the same request answers the same");
        var changed = request.deepCopy();
        changed.putObject("values").put("name", "Khác");
        refused(postJson(mst, "boss", "", changed), 400, "validation_failed");
        assertEquals(opening, card(anPhat), "openings are added once");

        var undone = ok(undo(request.get("id").asText()));
        assertEquals(List.of(anPhat, binhMinh), ids(undone.get("partners")));
        assertEquals(debts, debts(), "AC-07");
        assertEquals(kept, card(anPhat));
        assertEquals(supplier, card(binhMinh));
        assertEquals(books, books(), "AC-06");
        assertEquals(undone, ok(undo(request.get("id").asText())), "a repeated undo answers the same");
        assertEquals("boss/Ghép nhầm", one("select concat_ws('/',undone_by,undo_reason) from portal_v2.partner_merge where id='"
                + request.get("id").asText() + "'"));
    }

    @Test void aRoleGainedByTheMergeStaysOnlyWhenItWasUsedAfterwards() throws Exception {
        var first = merge("8", "10");
        assertTrue(first.at("/partner/is_supplier").asBoolean());
        ok(undo(first.get("id").asText()));
        assertEquals("-/t/f", card("8").substring(0, 5), "no posting after the merge: customer only again");

        var second = merge("8", "10");
        sql("""
            insert into public.tblgiaodich_taikhoan(mst,hdr_id,htoan_id,stt_gs,ngay_ct,noi_dung,sohieutk,doituong,so_tien_no,so_tien_co)
                values ('%s','after-merge','after-merge-1',99,'2026-01-25','Ghi sau khi ghép','331','8',0,1000)""".formatted(mst));
        ok(undo(second.get("id").asText()));
        assertEquals("-/t/t", card("8").substring(0, 5), "AC-07: the line posted afterwards stays with the kept partner");
        assertEquals("8", one("select portal_v2.partner_resolve($mst,'supplier','8')"));
        assertEquals("10", one("select portal_v2.partner_resolve($mst,'supplier','10')"));
    }

    @Test void changesMadeAfterTheMergeSurviveTheUndo() throws Exception {
        var done = list("?tab=done").at("/rows/0/id").asText();
        sql("update public.tblkhachhang_nhacungcap set dien_thoai='0900', du_no=du_no+5 where mst='" + mst + "' and id='7'");
        ok(undo(done));
        assertEquals("0900", one("select dien_thoai from public.tblkhachhang_nhacungcap where mst=$mst and id='7'"));
        assertEquals("700005", one("select du_no::bigint::text from public.tblkhachhang_nhacungcap where mst=$mst and id='7'"));
        assertEquals("0", one("select coalesce(du_co_ncc,0)::bigint::text from public.tblkhachhang_nhacungcap where mst=$mst and id='7'"));
        assertEquals("900000", one("select du_co_ncc::bigint::text from public.tblkhachhang_nhacungcap where mst=$mst and id='9'"));
        assertEquals("-/t/f", card("7").substring(0, 5));
        assertEquals("-/f/t", card("9").substring(0, 5));
        one("select portal_v2.partner_migrate_v1($mst)::text");
        assertEquals("-", card("9").substring(0, 1), "running the migration again does not merge an undone pair");
    }

    @Test void aChainIsUndoneFromItsLastMerge() throws Exception {
        String books = books();
        var first = merge("10", "8");
        var second = merge(anPhat, "10");
        assertEquals(anPhat, one("select portal_v2.partner_resolve($mst,'customer','8')"), "AC-08");
        assertEquals(anPhat, one("select gop_vao from public.tblkhachhang_nhacungcap where mst=$mst and id='8'"));
        var done = list("?tab=done");
        assertEquals(3, done.get("total").asInt());
        assertEquals(second.get("id"), done.at("/rows/0/id"));
        assertTrue(done.at("/rows/0/can_undo").asBoolean());
        assertFalse(done.at("/rows/1/can_undo").asBoolean());

        refused(undo(first.get("id").asText()), 409, "merge_not_latest");
        ok(undo(second.get("id").asText()));
        assertEquals("10", one("select portal_v2.partner_resolve($mst,'customer','8')"));
        ok(undo(first.get("id").asText()));
        assertEquals("8", one("select portal_v2.partner_resolve($mst,'customer','8')"));
        assertEquals(books, books(), "AC-06");
    }

    /** What a tax code stored on a ledger line means; both lookup functions have to agree (SPEC 4.3 step 3). */
    private String byTax(String code) throws SQLException {
        String single = one("select coalesce(portal_v2.partner_resolve($mst,'customer','" + code + "'),'-')");
        assertEquals(single, one("select coalesce(partner_id,'-') from portal_v2.partner_resolve_set($mst,array['customer'],"
                + "array['" + code + "'])"), code);
        return single;
    }

    private void cards(String... idAndTax) throws SQLException {
        for (int i = 0; i < idAndTax.length; i += 2) {
            sql("insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,updated_by) "
                    + "values ('" + mst + "','" + idAndTax[i] + "','" + idAndTax[i + 1] + "','Thử MST',true,false,'test')");
        }
    }

    private void lines(String... codes) throws SQLException {
        for (String code : codes) {
            sql("insert into public.tblgiaodich_taikhoan(mst,hdr_id,htoan_id,stt_gs,ngay_ct,noi_dung,sohieutk,doituong,"
                    + "so_tien_no,so_tien_co) values ('" + mst + "','tax-" + code + "','tax-" + code + "-1',90,'2026-03-01',"
                    + "'MST','131','" + code + "',100,0)");
        }
    }

    @Test void linesStoredUnderATaxCodeFollowTheMergeAndComeBackOnUndo() throws Exception {
        cards("A", "4000000001", "B", "4000000002");
        lines("4000000001", "4000000002");
        assertEquals("A", byTax("4000000001"));
        assertEquals("B", byTax("4000000002"));
        var merged = merge("A", "B");
        assertEquals("A", byTax("4000000001"), "AC-14");
        assertEquals("A", byTax("4000000002"), "AC-14: the tax code of the card merged away");
        assertTrue(debts().contains("131:A:t:2:200:0"), debts());
        ok(undo(merged.get("id").asText()));
        assertEquals("A", byTax("4000000001"));
        assertEquals("B", byTax("4000000002"));
    }

    @Test void aTaxCodeASecondPartnerAlsoCarriesIsNeverGuessed() throws Exception {
        cards("A", "4000000001", "B", "4000000002", "C", "4000000002");
        lines("4000000001", "4000000002");
        assertEquals("-", byTax("4000000002"), "B and C");
        var merged = merge("A", "B");
        assertEquals("-", byTax("4000000002"), "AC-14: merging B away does not hand the line to C");
        assertEquals("A", byTax("4000000001"));
        assertTrue(debts().contains("131:4000000002:f:1:100:0"), debts());
        // Posting a voucher submitted earlier still accepts that tax code, though only the merged card's partner sells.
        sql("update public.tblkhachhang_nhacungcap set khach_hang=false,nha_cungcap=true where mst='" + mst + "' and id='C'");
        assertEquals("t", one("select portal_v2.account_detail_valid($mst,'131','4000000002')"));
        ok(undo(merged.get("id").asText()));
        assertEquals("-", byTax("4000000002"));
    }

    @Test void theTaxCodeAKeptPartnerHadBeforeTheMergeStillNamesIt() throws Exception {
        cards("A", "4000000001", "B", "4000000002", "D", "4000000004");
        var request = request("B", "D");
        request.putObject("values").put("tax_code", "4000000003");
        var first = ok(postJson(mst, "boss", "", request));
        assertEquals("B", byTax("4000000002"), "the tax code B had before this merge");
        assertEquals("B", byTax("4000000003"));
        assertEquals("B", byTax("4000000004"));
        var second = merge("A", "B");
        for (String code : new String[]{"4000000001", "4000000002", "4000000003", "4000000004"}) {
            assertEquals("A", byTax(code), code);
        }
        ok(undo(second.get("id").asText()));
        assertEquals("B", byTax("4000000002"));
        ok(undo(first.get("id").asText()));
        assertEquals("B", byTax("4000000002"));
        assertEquals("-", byTax("4000000003"), "an undone merge no longer counts");
        assertEquals("D", byTax("4000000004"));
        // Another partner taking that former tax code makes it ambiguous, not theirs.
        var again = merge("B", "D");
        sql("update public.tblkhachhang_nhacungcap set mst_kh_ncc='4000000005' where mst='" + mst + "' and id='B'");
        cards("E", "4000000002");
        assertEquals("-", byTax("4000000002"), again.toString());
    }

    @Test void refusesWrongRightsUnitsVersionsAndFields() throws Exception {
        var request = request("8", "10");
        refused(postJson(mst, "author", "", request), 403, "not_allowed");
        String history = list("?tab=done").at("/rows/0/id").asText();
        var reason = PartnerTestDb.JSON.createObjectNode().put("reason", "x");
        refused(postJson(mst, "author", "/" + history + "/undo", reason), 403, "not_allowed");
        // AC-15 and SPEC 7: another unit's codes and merges do not exist.
        refused(postJson(mst, "boss", "/preview", selection("8", "OTHER1")), 404, "not_found");
        refused(postJson(mst, "boss", "", selection("OTHER1", "OTHER2").put("id", UUID.randomUUID().toString())), 404, "not_found");
        refused(postJson(otherMst, "boss", "/" + history + "/undo", reason), 404, "not_found");
        refused(postJson(mst, "boss", "/khong-co/undo", reason), 404, "not_found");

        var stale = request.deepCopy().put("id", UUID.randomUUID().toString());
        ((ObjectNode) stale.get("versions")).put("10", 7);
        refused(postJson(mst, "boss", "", stale), 409, "version_conflict");
        var unseen = request.deepCopy();
        unseen.remove("versions");
        refused(postJson(mst, "boss", "", unseen), 400, "validation_failed");
        var unknown = request.deepCopy();
        unknown.putObject("values").put("du_no", "1");
        var answer = postJson(mst, "boss", "", unknown);
        refused(answer, 400, "validation_failed");
        assertEquals("values.du_no", answer.body().at("/errors/0/field").asText());
        var tooLong = request.deepCopy();
        tooLong.putObject("values").put("tax_code", "1234567890123456");
        refused(postJson(mst, "boss", "", tooLong), 400, "validation_failed");
        refused(postJson(mst, "boss", "/preview", selection("8", "8")), 400, "validation_failed");
        refused(postJson(mst, "boss", "/preview", selection("8")), 400, "validation_failed");
        refused(postJson(mst, "boss", "/preview", selection("8", "1", "2", "3", "4", "5", "6", "7", "11", "12", "13")),
                400, "validation_failed");
        var merged = postJson(mst, "boss", "/preview", selection("8", "9"));
        refused(merged, 409, "partner_merged");
        assertEquals("7", merged.body().at("/errors/0/kept_code").asText());
        refused(postJson(mst, "boss", "/" + history + "/undo", PartnerTestDb.JSON.createObjectNode().put("reason", " ")),
                400, "validation_failed");
    }

    @Test void twoOppositeMergesAtOnceLeaveOneResultAndNoCycle() throws Exception {
        String unit = PartnerTestDb.newMst();
        var pool = Executors.newSingleThreadExecutor();
        try {
            sql("""
                insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager');
                insert into public.tblkhachhang_nhacungcap(mst,id,ten_congty,khach_hang,nha_cungcap,updated_by)
                    values ('%1$s','A','Đồng thời',true,false,'test'),('%1$s','B','Đồng thời',false,true,'test');
                """.formatted(unit));
            db.commit();
            try (Connection second = PartnerTestDb.open()) {
                PartnerTestDb.call(db, "portal_v2.partner_merge_v1", opposite(unit, "A", "B"));
                Future<SQLException> waiting = pool.submit(() -> {
                    try {
                        PartnerTestDb.call(second, "portal_v2.partner_merge_v1", opposite(unit, "B", "A"));
                        second.commit();
                        return null;
                    } catch (SQLException refusal) {
                        second.rollback();
                        return refusal;
                    }
                });
                assertThrows(TimeoutException.class, () -> waiting.get(700, TimeUnit.MILLISECONDS),
                        "the second merge waits for the lock of the unit");
                db.commit();
                SQLException refusal = waiting.get(20, TimeUnit.SECONDS);
                assertNotNull(refusal, "AC-09: only one of the two succeeds");
                var error = new VoucherErrors().database(refusal);
                assertEquals(409, error.getStatusCode().value());
                assertEquals("partner_merged", error.getBody().get("code").asText());
            }
            assertEquals("A:-;B:A", PartnerTestDb.scalar(db, "select string_agg(concat_ws(':',id,coalesce(gop_vao,'-')),';' "
                    + "order by id) from public.tblkhachhang_nhacungcap where mst='" + unit + "'"));
        } finally {
            pool.shutdownNow();
            db.rollback();
            for (String table : new String[]{"public.tblkhachhang_nhacungcap", "portal_v2.partner_merge", "portal_v2.unit_access"}) {
                sql("delete from " + table + " where mst='" + unit + "'");
            }
            db.commit();
        }
    }

    private static ObjectNode opposite(String unit, String keep, String other) {
        var params = PartnerTestDb.JSON.createObjectNode().put("mst", unit).put("uid", "boss")
                .put("id", UUID.randomUUID().toString()).put("keep", keep);
        params.putArray("merge").add(other);
        params.putObject("versions").put(keep, 1).put(other, 1);
        return params;
    }

    @Test void suggestionsOfFiveThousandPartnersComeBackInTime() throws Exception {
        sql("""
            insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,updated_by)
                select '%s', 'P'||n, (3000000000 + n / 2)::text, 'Đối tác số '||n, n %% 2 = 0, n %% 2 = 1, 'test'
                from generate_series(1,5000) n""".formatted(mst));
        sql("analyze public.tblkhachhang_nhacungcap");
        long start = System.nanoTime();
        var suggested = list("?size=100");
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(suggested.get("total").asInt() > 2400, suggested.get("total").asText());
        assertEquals(100, suggested.get("rows").size());
        assertTrue(millis < 2000, "AC-18: " + millis + " ms");
        System.out.println("AC-18 merge suggestions: " + millis + " ms");
    }
}
