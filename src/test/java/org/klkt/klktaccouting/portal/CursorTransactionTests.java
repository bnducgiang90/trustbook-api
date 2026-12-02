package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.SQLException;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
class CursorTransactionTests {
    @Autowired IDatabaseExecutor database;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test void cursorUsesCallerTransactionAndDoesNotCommitIt() {
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            jdbc.execute("create temp table cursor_marker (value int) on commit drop");
            jdbc.update("insert into cursor_marker values (42)");
            jdbc.execute("""
                    create procedure pg_temp.read_marker(inout result refcursor)
                    language plpgsql as $$ begin open result for select value from cursor_marker; end; $$
                    """);
            try {
                assertEquals(42, database.executeProcedure("pg_temp.read_marker", Map.of()).get(0).get("value"));
            } catch (SQLException e) {
                throw new AssertionError(e);
            }
            assertEquals(42, jdbc.queryForObject("select value from cursor_marker", Integer.class));
            status.setRollbackOnly();
        });
    }
}
