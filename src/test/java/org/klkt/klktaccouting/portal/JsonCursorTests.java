package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
class JsonCursorTests {
    @Autowired IDatabaseExecutor executor;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test void cursorIsAnOutParameterEvenWhenExecuteReturnsFalse() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.execute("""
                create procedure pg_temp.probe(in p_params text, inout result refcursor)
                language plpgsql as $$ begin
                  open result for select n, null::text as blank, date '2026-11-01' as day,
                    12345678901234567890.123456789::numeric as amount,
                    jsonb_build_object('items',jsonb_build_array('001',null,0.1234567890123456789)) as nested
                    from generate_series(1,(p_params::jsonb->>'count')::int) n order by n;
                end $$""");
            jdbc.execute((ConnectionCallback<Void>) connection -> {
                try (var stmt = connection.prepareCall("call pg_temp.probe(?,?)")) {
                    stmt.setString(1, "{\"count\":1}");
                    stmt.registerOutParameter(2, Types.REF_CURSOR);
                    assertFalse(stmt.execute());
                    try (ResultSet rows = (ResultSet) stmt.getObject(2)) {
                        assertTrue(rows.next());
                    }
                }
                return null;
            });
            try {
                for (int count : new int[]{0,1,3}) {
                    var rows = executor.executeProcedureToJson("pg_temp.probe", Map.of("p_params","{\"count\":"+count+"}"));
                    assertTrue(rows.isArray());
                    assertEquals(count, rows.size());
                    for (int i=0; i<count; i++) {
                        var row = rows.get(i);
                        assertEquals(i+1, row.path("n").intValue());
                        assertTrue(row.path("blank").isNull());
                        assertEquals("2026-11-01", row.path("day").textValue());
                        assertEquals(new BigDecimal("12345678901234567890.123456789"), row.path("amount").decimalValue());
                        assertEquals("001", row.at("/nested/items/0").textValue());
                        assertTrue(row.at("/nested/items/1").isNull());
                        assertEquals(new BigDecimal("0.1234567890123456789"), row.at("/nested/items/2").decimalValue());
                    }
                }
            } catch (SQLException e) {
                throw new AssertionError(e);
            }
            tx.setRollbackOnly();
        });
    }

    @Test void checkedFailureDoesNotCommitEarlierWrites() {
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(tx -> {
            jdbc.execute("create temp table marker(id int) on commit drop");
            jdbc.execute("""
                create procedure pg_temp.fail_write(inout result refcursor)
                language plpgsql as $$ begin
                  insert into marker values (1);
                  raise exception 'forced rollback' using errcode='P0001';
                end $$""");
            var error = assertThrows(SQLException.class,
                () -> executor.executeProcedureToJson("pg_temp.fail_write", Map.of()));
            assertEquals("P0001", error.getSQLState());
            assertTrue(tx.isRollbackOnly());
            tx.setRollbackOnly();
        });
    }
}
