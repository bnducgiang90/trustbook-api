package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** FEAT-PARTNER-MERGE-01, SPEC 4.4: the read only tools find exactly the cases built into the fake data. */
@ScratchDatabaseTest
class PartnerToolsDatabaseTests {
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

    private List<JsonNode> ofUnit(ArrayNode rows) {
        var found = new ArrayList<JsonNode>();
        rows.forEach(row -> { if (mst.equals(row.path("mst").asText())) found.add(row); });
        return found;
    }

    @Test void auditCountsEveryTrapOfTheSpec() throws Exception {
        var results = PartnerTestDb.script(db, Files.readString(Path.of("tools/partner_audit.sql")));
        assertEquals(3, results.size());

        JsonNode unit = ofUnit(results.get(0)).get(0);
        assertEquals(5, unit.get("customers").asInt());
        assertEquals(5, unit.get("suppliers").asInt());
        assertEquals(1, unit.get("auto_pairs").asInt());
        assertEquals(2, unit.get("review_groups").asInt(), "same tax code with another address, same name without tax code");
        assertEquals(1, unit.get("shared_codes").asInt());
        assertEquals(3, unit.get("payable_lines_mixed").asInt(), "H3: code 5 on TK 331 is two companies");
        assertEquals(2, unit.get("unresolved_lines").asInt(), "H2: unknown code 999 and a tax code two companies share");
        assertEquals(1, unit.get("lines_without_code").asInt());

        var risk = ofUnit(results.get(1));
        assertEquals(1, risk.size());
        assertEquals("5", risk.get(0).get("code").asText());
        assertEquals(2, risk.get(0).get("purchase_lines").asInt());
        assertEquals(1, risk.get(0).get("other_lines").asInt());

        var pairs = ofUnit(results.get(2));
        assertEquals(1, pairs.size());
        assertEquals("7", pairs.get(0).get("customer_id").asText());
        assertEquals("9", pairs.get(0).get("supplier_id").asText());
    }

    @Test void auditRunsBeforeTheCommonTableExists() throws Exception {
        // UAT has no tblkhachhang_nhacungcap until the migration: the audit is the first thing run there.
        PartnerTestDb.execute(db, "drop table public.tblkhachhang_nhacungcap cascade");
        var results = PartnerTestDb.script(db, Files.readString(Path.of("tools/partner_audit.sql")));
        assertEquals(3, results.size());
        assertEquals(0, ofUnit(results.get(0)).get(0).get("rows_already_in_target").asInt());
    }

    private static final String ROLE_LINE = "'trustbook_uat_app'::text AS app_role";

    /** tools/app_role_check.sql for one role name; it only reads the catalogue. */
    private List<JsonNode> roleCheck(String role) throws Exception {
        String sql = Files.readString(Path.of("tools/app_role_check.sql"));
        assertEquals(1, sql.split(java.util.regex.Pattern.quote(ROLE_LINE), -1).length - 1, "the role is named in one place");
        var rows = new ArrayList<JsonNode>();
        PartnerTestDb.script(db, sql.replace(ROLE_LINE, "'" + role + "'::text AS app_role")).get(0).forEach(rows::add);
        return rows;
    }

    private static JsonNode row(List<JsonNode> rows, String kind, String what) {
        return rows.stream().filter(r -> r.get("loại").asText().equals(kind) && r.get("quyền").asText().startsWith(what))
                .findFirst().orElseThrow(() -> new AssertionError(kind + " / " + what));
    }

    @Test void appRoleCheckIsReadOnlyAndNamesTheRoleOnce() throws Exception {
        String sql = Files.readString(Path.of("tools/app_role_check.sql"));
        assertTrue(sql.stripTrailing().endsWith("ROLLBACK;") && sql.contains("BEGIN TRANSACTION READ ONLY;"));
        assertFalse(sql.lines().anyMatch(line -> line.startsWith("\\")), "runs in DBeaver too: no psql command");
        assertFalse(java.util.regex.Pattern.compile("(?im)^\\s*(insert|update|delete|create|alter|drop|grant|revoke|truncate)\\b")
                .matcher(sql.replaceAll("(?m)--.*$", "")).find(), "reads the catalogue only");
        assertEquals(0, sql.substring(sql.indexOf("BEGIN TRANSACTION"), sql.lastIndexOf("ROLLBACK;")).lines()
                .filter(String::isBlank).count(), "one statement, so DBeaver does not split it at a blank line");
    }

    @Test void appRoleCheckRefusesTheOwnerAndAMissingRole() throws Exception {
        var owner = roleCheck(System.getenv("TB_TEST_DB_USER"));
        assertEquals("LỖI", row(owner, "Role", "sở hữu").get("kết quả").asText(), "(d) the owner passes every check");
        assertTrue(owner.stream().noneMatch(r -> r.get("loại").asText().equals("Routine")), "nothing else is judged for an owner");
        assertEquals("TỔNG KẾT", owner.get(owner.size() - 1).get("loại").asText());
        assertEquals("LỖI", owner.get(owner.size() - 1).get("kết quả").asText());

        var missing = roleCheck("khong_co_role_" + mst);
        assertEquals(2, missing.size());
        assertEquals("LỖI", row(missing, "Role", "tồn tại").get("kết quả").asText());
    }

    @Test void appRoleCheckReportsEveryMissingPrivilegeOfARoleThatWasGrantedNothing() throws Exception {
        String bare = PartnerTestDb.scalar(db, "select coalesce((select rolname from pg_roles r where not rolsuper and not rolcreaterole "
                + "and not rolcreatedb and rolname !~ '^pg_' and not has_schema_privilege(r.oid, 'portal_v2', 'USAGE') "
                + "and not pg_has_role(r.oid, 'trustbook_agent', 'member') order by rolname limit 1), '')");
        assumeTrue(!bare.isEmpty(), "no existing role without privileges in this cluster");
        var rows = roleCheck(bare);
        assertEquals("LỖI", rows.get(0).get("kết quả").asText(), "errors come first");
        assertEquals("TỔNG KẾT", rows.get(rows.size() - 1).get("loại").asText());
        assertEquals("LỖI", rows.get(rows.size() - 1).get("kết quả").asText());
        assertTrue(rows.stream().anyMatch(r -> r.get("loại").asText().equals("Schema") && r.get("đối tượng").asText().equals("portal_v2")
                && r.get("quyền").asText().equals("USAGE") && r.get("kết quả").asText().equals("LỖI")));
        assertTrue(rows.stream().anyMatch(r -> r.get("loại").asText().equals("Routine")
                && r.get("đối tượng").asText().startsWith("commerce:") && r.get("kết quả").asText().equals("LỖI")));
        assertTrue(rows.stream().anyMatch(r -> r.get("đối tượng").asText().equals("public.tbldmkhachhang")
                && r.get("quyền").asText().equals("INSERT") && r.get("kết quả").asText().equals("ĐẠT")),
                "(b) the old catalogue stays closed to this role");
        var skipped = row(rows, "Routine cố ý không cấp", "EXECUTE");
        assertTrue(skipped.get("đối tượng").asText().contains("partner_migrate_v1"));
        assertEquals("ĐẠT", skipped.get("kết quả").asText());
        assertTrue(rows.stream().anyMatch(r -> r.get("loại").asText().startsWith("Lưu ý")), "known limits of the old paths are listed");
    }

    @Test void compareListsTheLedgerTotalsBeforeTheMigration() throws Exception {
        String sql = Files.readString(Path.of("tools/partner_balance_compare.sql"));
        var results = PartnerTestDb.script(db, sql.substring(0, sql.indexOf("SELECT to_regprocedure")));
        var accounts = ofUnit(results.get(0));
        assertEquals(2, accounts.size());
        assertEquals("131", accounts.get(0).get("account").asText());
        assertEquals("3880000", accounts.get(0).get("debit").asText());
        assertEquals("500000", accounts.get(1).get("debit").asText());
        assertEquals("4300000", accounts.get(1).get("credit").asText());
    }
}
