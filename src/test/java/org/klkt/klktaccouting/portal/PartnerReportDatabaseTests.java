package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-PARTNER-MERGE-01 step 3: debt report, ledger, entries, partner screen and dashboard after the conversion. */
@ScratchDatabaseTest
class PartnerReportDatabaseTests {
    private final String mst = PartnerTestDb.newMst();
    private Connection db;

    @BeforeEach void start() throws Exception {
        db = PartnerTestDb.open();
        PartnerTestDb.seedOldCatalogues(db, mst);
    }

    @AfterEach void finish() throws Exception {
        if (db == null) return;
        try (Connection connection = db) { connection.rollback(); }
    }

    private String one(String sql) throws SQLException {
        return PartnerTestDb.scalar(db, sql.replace("$mst", "'" + mst + "'"));
    }

    private void migrate() throws SQLException {
        one("select portal_v2.partner_migrate_v1($mst)::text");
    }

    private ObjectNode params(String view) {
        return PartnerTestDb.JSON.createObjectNode().put("view", view).put("mst", mst).put("from", "2026-01-01")
                .put("to", "2026-12-31").put("ref", "").put("search", "").put("size", 500).put("offset", 0)
                .put("status", "").put("role", "");
    }

    private List<JsonNode> read(ObjectNode params) throws SQLException {
        var rows = new ArrayList<JsonNode>();
        PartnerTestDb.call(db, "portal_v2.read_view_v1", params).forEach(row -> { if (!row.path("code").isMissingNode()
                || !row.path("account").isMissingNode() || !row.path("documents").isMissingNode()
                || !row.path("date").isMissingNode()) rows.add(row); });
        return rows;
    }

    private static JsonNode only(List<JsonNode> rows, Predicate<JsonNode> wanted) {
        var found = rows.stream().filter(wanted).toList();
        assertEquals(1, found.size(), () -> "rows: " + rows);
        return found.get(0);
    }

    private static JsonNode debt(List<JsonNode> rows, String account, String object) {
        return only(rows, row -> row.path("account").asText().equals(account) && row.path("object").asText("").equals(object));
    }

    private String totals() throws SQLException {
        return one("""
            select string_agg(account||':'||debit||'/'||credit, ' ' order by account) from (
              select sohieutk account, coalesce(sum(so_tien_no),0)::text debit, coalesce(sum(so_tien_co),0)::text credit
              from public.tblgiaodich_taikhoan where mst=$mst and left(sohieutk,3) in ('131','331') group by 1) t""");
    }

    @Test void debtsAreGroupedByCommonPartnerAndAccountTotalsDoNotChange() throws Exception {
        String before = totals();
        migrate();
        var rows = read(params("DEBTS"));
        String anPhat = one("select portal_v2.partner_resolve($mst,'customer','5')");
        String binhMinh = one("select portal_v2.partner_resolve($mst,'supplier','5')");

        assertEquals("131:3880000/0 331:500000/4300000", before);
        for (String account : new String[]{"131", "331"}) {
            long debit = 0, credit = 0;
            for (JsonNode row : rows) if (row.path("account").asText().equals(account)) {
                debit += row.path("debit").asLong();
                credit += row.path("credit").asLong();
            }
            assertTrue(before.contains(account + ":" + debit + "/" + credit), "AC-04: " + account + " " + debit + "/" + credit);
        }
        // H3: the purchase screen's 331 code 5 is the customer card, the general entry's is the supplier card.
        assertEquals("1100000", debt(rows, "331", anPhat).get("credit").asText());
        assertEquals("500000", debt(rows, "331", anPhat).get("debit").asText());
        assertEquals("2200000", debt(rows, "331", binhMinh).get("credit").asText());
        // The merged pair is one line: 7 from the purchase screen and 9 from a general entry.
        var pair = debt(rows, "331", "7");
        assertEquals("1000000", pair.get("credit").asText());
        assertEquals("Công ty Cổ phần Cặp Đôi", pair.get("partner_name").asText());
        assertEquals("2000000007", pair.get("partner_tax_code").asText());
        assertEquals("400000", debt(rows, "131", "7").get("debit").asText(), "a line that stored the tax code");
        assertTrue(debt(rows, "131", anPhat).get("resolved").asBoolean(), "131 and 331 of one partner stay two lines");

        for (String unknown : new String[]{"999", "2000000008"}) {
            var row = debt(rows, "131", unknown);
            assertFalse(row.get("resolved").asBoolean(), "AC-14: " + unknown);
            assertTrue(row.get("partner_code").isNull() && row.get("partner_name").isNull());
        }
        assertEquals("70000", only(rows, row -> row.path("object").isNull()).get("debit").asText());

        var search = read(params("DEBTS").put("search", "bình minh"));
        assertEquals(binhMinh, only(search, row -> true).get("object").asText(), "names are searchable");
    }

    @Test void ledgerAndEntriesShowTheNameOfTheObject() throws Exception {
        migrate();
        var ledger = read(params("LEDGER"));
        assertEquals("Công ty TNHH An Phát", only(ledger, row -> row.path("document_id").asText().endsWith("PN1")
                && row.path("account").asText().equals("331")).get("object_name").asText());
        assertEquals("Công ty TNHH Bình Minh", only(ledger, row -> row.path("document_id").asText().endsWith("NH1")
                && row.path("account").asText().equals("331")).get("object_name").asText());
        assertTrue(only(ledger, row -> row.path("object").asText().equals("999")).get("object_name").isNull());

        var entries = read(params("ENTRIES"));
        var sale = only(entries, row -> row.path("document_id").asText().endsWith("BH1"));
        assertEquals("Công ty TNHH An Phát", sale.get("debit_object_name").asText());
        assertTrue(sale.get("credit_object_name").isNull());
        assertEquals("CONG TY  CO PHAN CAP DOI".length() > 0 ? "Công ty Cổ phần Cặp Đôi" : "",
                only(entries, row -> row.path("document_id").asText().endsWith("NH2")).get("credit_object_name").asText(),
                "old supplier code 9 reads as the partner it was merged into");
    }

    @Test void partnerScreenListsCommonPartnersByRoleAndStatus() throws Exception {
        migrate();
        var all = read(params("PARTNERS"));
        assertEquals(9, all.size(), "merged partners never show");
        var pair = only(all, row -> row.path("partner_code").asText().equals("7"));
        assertEquals("Khách hàng / Nhà cung cấp", pair.get("kind").asText());
        assertEquals("7", pair.get("customer_id").asText());
        assertEquals("7", pair.get("supplier_id").asText());
        assertEquals("2000000007", pair.get("code").asText(), "code stays the tax code for the Dot 1 screens");
        assertEquals("700000", pair.get("customer_debit").asText());
        assertEquals("900000", pair.get("supplier_credit").asText());
        assertEquals("9", pair.get("old_codes").asText());
        assertEquals("7", only(read(params("PARTNERS").put("search", "9")),
                row -> row.path("old_codes").asText().equals("9")).get("partner_code").asText(), "old codes are searchable");

        var suppliers = read(params("PARTNERS").put("role", "supplier"));
        assertEquals(7, suppliers.size());
        assertTrue(suppliers.stream().allMatch(row -> row.get("is_supplier").asBoolean()));
        var customers = read(params("PARTNERS").put("role", "customer"));
        assertEquals(5, customers.size());
        var buyer = only(customers, row -> row.path("partner_code").asText().equals("8"));
        assertTrue(buyer.get("supplier_id").isNull() && !buyer.get("is_supplier").asBoolean());

        PartnerTestDb.execute(db, "update public.tblkhachhang_nhacungcap set trang_thai=0 where mst='" + mst + "' and id='8'");
        assertEquals(8, read(params("PARTNERS").put("status", "active")).size());
        assertFalse(only(read(params("PARTNERS")), row -> row.path("partner_code").asText().equals("8"))
                .get("active").asBoolean(), "without the filter inactive partners are listed and marked");

        var dashboard = read(params("DASHBOARD")).get(0);
        assertEquals(5, dashboard.get("customers").asInt());
        assertEquals(7, dashboard.get("suppliers").asInt());
        assertEquals("1400000", dashboard.get("supplier_credit").asText());
    }

    @Test void compareToolShowsNoDifferencePerAccountAndListsTheCodesThatMoved() throws Exception {
        migrate();
        String sql = Files.readString(Path.of("tools/partner_balance_compare.sql"));
        var results = PartnerTestDb.script(db, sql.substring(sql.indexOf("\\if :migrated") + 13, sql.indexOf("\\endif")));
        assertEquals(3, results.size());
        assertTrue(ofUnit(results.get(1)).isEmpty(), () -> "differences: " + ofUnit(results.get(1)));
        var moved = ofUnit(results.get(2)).stream().map(row -> row.get("code").asText()).distinct().sorted().toList();
        assertEquals(List.of("2000000007", "5", "9"), moved);
    }

    private List<JsonNode> ofUnit(ArrayNode rows) {
        var found = new ArrayList<JsonNode>();
        rows.forEach(row -> { if (mst.equals(row.path("mst").asText())) found.add(row); });
        return found;
    }

    /** AC-18, debt report half: 5,000 partners and 200,000 ledger lines in under two seconds. */
    @Test void debtReportOfABigUnitIsFast() throws Exception {
        PartnerTestDb.execute(db, """
            insert into public.tblkhachhang_nhacungcap(id,mst,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,updated_by)
              select 'P'||n,'%1$s',(3000000000+n)::text,'Đối tác số '||n,true,true,'test' from generate_series(1,5000) n;
            insert into public.tblgiaodich_taikhoan(mst,hdr_id,htoan_id,stt_gs,ngay_ct,sohieutk,doituong,so_tien_no,so_tien_co)
              select '%1$s','big'||(n/4),'big'||n,n,date '2026-03-01' + (n %% 28),case when n%%2=0 then '131' else '331' end,
                case when n%%10=0 then (3000000000+1+n%%5000)::text else 'P'||(1+n%%5000) end,1,0
              from generate_series(1,200000) n;
            analyze public.tblkhachhang_nhacungcap;
            analyze public.tblgiaodich_taikhoan;
            """.formatted(mst));
        long started = System.nanoTime();
        var page = read(params("DEBTS").put("size", 25));
        long millis = (System.nanoTime() - started) / 1_000_000;
        System.out.println("AC-18 debts page of 200000 lines and 5000 partners: " + millis + " ms");
        assertEquals(25, page.size());
        assertTrue(millis < 2000, millis + " ms");
    }
}
