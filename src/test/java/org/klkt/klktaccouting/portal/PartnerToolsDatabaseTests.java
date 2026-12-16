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
