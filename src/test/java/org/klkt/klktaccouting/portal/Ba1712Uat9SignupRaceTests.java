package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.service.commerce.SignupService;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * UAT-9 BUG-05 (DT02): the buyer who loses a simultaneous trial signup gets the usual conflict message.
 * A raw connection holds the winning row uncommitted, so the loser passes the checks and hits the unique index.
 */
@ScratchDatabaseTest
class Ba1712Uat9SignupRaceTests {
    @Autowired SignupService signup;
    private final ObjectMapper json = new ObjectMapper();

    private static Connection open() throws SQLException {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        var c = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        c.setAutoCommit(false);
        return c;
    }

    @Test
    void sameTaxCodeAtTheSameTimeIsAConflict() throws Exception {
        String key = key();
        String mst = "94" + key;
        var lost = lose(mst, "race-" + key + "@example.test", """
                insert into commerce.trial_unit_relation(workspace, mst, normalized_mst, relation)
                values ('%s', '%s', '%s', 'primary')""", mst, mst);
        assertEquals("Mã số thuế này đã dùng thử. Đặt hàng để tiếp tục dùng TrustBook.", lost.getMessage());
    }

    @Test
    void sameEmailAtTheSameTimeIsAConflict() throws Exception {
        String key = key();
        String email = "race-" + key + "@example.test";
        var lost = lose("95" + key, email, """
                insert into commerce.trial_identity_claim(identity_type, identity_key, plan, workspace)
                values ('email', '%2$s', 'Basic', '%1$s')""", email);
        assertEquals("Email này đã dùng thử. Đặt hàng để tiếp tục dùng TrustBook.", lost.getMessage());
    }

    private static String key() {
        return String.valueOf(ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L));
    }

    private CommerceProblem lose(String mst, String email, String winningRow, Object... values) throws Exception {
        var winner = UUID.randomUUID();
        String loser = "race-loser-" + key();
        var params = json.createObjectNode().put("uid", loser).put("trial", true).put("plan", "Basic")
                .put("mst", mst).put("name", "Don vi dang ky cung luc").put("mode", "sme").put("address", "Ha Noi")
                .put("opened", LocalDate.now().withDayOfMonth(1).toString()).put("request", UUID.randomUUID().toString())
                .put("requestId", UUID.randomUUID().toString()).put("termsVersion", "uat-v1").put("email", email);
        var args = new Object[values.length + 1];
        args[0] = winner;
        System.arraycopy(values, 0, args, 1, values.length);
        try (Connection db = open(); Statement sql = db.createStatement()) {
            sql.execute("insert into commerce.workspace(id, name) values ('" + winner + "', 'Race winner')");
            sql.execute(winningRow.formatted(args));
            var attempt = CompletableFuture.supplyAsync(() -> create(params));
            try {
                waitUntilBlocked(sql, attempt);
                db.commit();
                var failed = assertThrows(ExecutionException.class, () -> attempt.get(30, TimeUnit.SECONDS));
                var cause = failed.getCause().getCause() == null ? failed.getCause() : failed.getCause().getCause();
                var problem = assertInstanceOf(CommerceProblem.class, cause, String.valueOf(cause));
                assertEquals(CommerceProblem.Reason.CONFLICT, problem.reason());
                // The loser is rolled back completely.
                try (var left = sql.executeQuery("select count(*) from commerce.membership where user_id = '" + loser + "'")) {
                    assertTrue(left.next());
                    assertEquals(0, left.getInt(1));
                }
                return problem;
            } finally {
                db.rollback();
                for (String table : new String[]{"trial_unit_relation", "trial_identity_claim"})
                    sql.execute("delete from commerce." + table + " where workspace = '" + winner + "'");
                sql.execute("delete from commerce.workspace where id = '" + winner + "'");
                db.commit();
            }
        }
    }

    private JsonNode create(JsonNode params) {
        try {
            return signup.create(params);
        } catch (SQLException error) {
            throw new IllegalStateException(error);
        }
    }

    private static void waitUntilBlocked(Statement sql, CompletableFuture<?> attempt) throws Exception {
        for (int i = 0; i < 300; i++) {
            assertFalse(attempt.isDone(), "The signup finished before it met the other one");
            sql.execute("select pg_stat_clear_snapshot()");
            try (var waiting = sql.executeQuery("select count(*) from pg_stat_activity where datname = current_database() "
                    + "and pid <> pg_backend_pid() and wait_event_type = 'Lock'")) {
                assertTrue(waiting.next());
                if (waiting.getInt(1) > 0) return;
            }
            Thread.sleep(50);
        }
        fail("The signup never waited on the unique index");
    }
}
