package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-PARTNER-MERGE-01 helpers: made-up units in the isolated test database only. */
final class PartnerTestDb {
    static final ObjectMapper JSON = new ObjectMapper();
    private static final String SEED_MST = "9800000002";

    private PartnerTestDb() {}

    static Connection open() throws SQLException {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertEquals("jdbc:postgresql://localhost:5433/trustbook_agent_test", url);
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        var connection = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        connection.setAutoCommit(false);
        return connection;
    }

    static String newMst() {
        return "98" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    }

    /** The shipped seed, moved to another unit so that a test never depends on what is already in the database. */
    static void seedOldCatalogues(Connection db, String mst) throws IOException, SQLException {
        String tag = "s" + mst.substring(2);
        String sql = Files.readString(Path.of("src/test/resources/db-test/seed-partner-data.sql"))
                .replace(SEED_MST, mst).replace("seed2-", tag + "-")
                .replace("98000000-0000-4000-8000-000000000", "98" + mst.substring(4) + "-0000-4000-8000-000000000")
                .replaceAll("(?m)^(BEGIN|COMMIT);\\s*$", "");
        execute(db, sql);
    }

    /** Every result set of one of the tools/*.sql files; psql lines and the transaction wrapper are dropped. */
    static List<ArrayNode> script(Connection db, String sql) throws SQLException {
        String body = sql.replaceAll("(?m)^(\\\\.*|BEGIN TRANSACTION READ ONLY;|ROLLBACK;)\\s*$", "");
        var results = new ArrayList<ArrayNode>();
        try (Statement statement = db.createStatement()) {
            boolean isRows = statement.execute(body);
            while (isRows || statement.getUpdateCount() != -1) {
                if (isRows) try (ResultSet rows = statement.getResultSet()) { results.add(rows(rows)); }
                isRows = statement.getMoreResults();
            }
        }
        return results;
    }

    static ArrayNode rows(ResultSet result) throws SQLException {
        var rows = JSON.createArrayNode();
        var meta = result.getMetaData();
        while (result.next()) {
            ObjectNode row = rows.addObject();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                String name = meta.getColumnLabel(i), type = meta.getColumnTypeName(i), text = result.getString(i);
                if (text == null) row.putNull(name);
                else if (type.startsWith("json")) row.set(name, tree(text));
                else if (type.equals("bool")) row.put(name, result.getBoolean(i));
                else if (type.equals("int2") || type.equals("int4") || type.equals("int8")) row.put(name, result.getLong(i));
                else row.put(name, text);
            }
        }
        return rows;
    }

    private static com.fasterxml.jackson.databind.JsonNode tree(String text) throws SQLException {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new SQLException(e);
        }
    }

    /** Calls a procedure of the application contract: JSON text in, refcursor out. */
    static ArrayNode call(Connection db, String procedure, ObjectNode params) throws SQLException {
        try (var statement = db.prepareStatement("call " + procedure + "(?::text,'partner_test'::refcursor)")) {
            statement.setString(1, params.toString());
            statement.execute();
        }
        ArrayNode found = query(db, "fetch all from partner_test");
        execute(db, "close partner_test");
        return found;
    }

    static ArrayNode query(Connection db, String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            return rows(result);
        }
    }

    static void execute(Connection db, String sql) throws SQLException {
        try (Statement statement = db.createStatement()) { statement.execute(sql); }
    }

    static String scalar(Connection db, String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet row = statement.executeQuery(sql)) {
            assertTrue(row.next(), sql);
            return row.getString(1);
        }
    }
}
