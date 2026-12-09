package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.exception.GlobalExceptionHandler;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Spec P10 and P12: how opening amounts are read and how a database lock reaches the user. */
class OpeningRulesTests {
    @Test void amountsReadLikeTheCatalogImport() {
        assertEquals(new BigDecimal("1250"), OpeningBalances.amount("1.250"));
        assertEquals(new BigDecimal("1500000"), OpeningBalances.amount("1.500.000"));
        assertEquals(new BigDecimal("12.5"), OpeningBalances.amount("12,5"));
        assertEquals(new BigDecimal("2500"), OpeningBalances.amount(2500));
        assertEquals(BigDecimal.ZERO, OpeningBalances.amount(""));
        assertEquals(BigDecimal.ZERO, OpeningBalances.amount(null));
        assertEquals(new BigDecimal("1500000"), OpeningBalances.amount("1.500.000 "));
        assertThrows(NumberFormatException.class, () -> OpeningBalances.amount("mười"));
    }

    @Test void everyTabHasATemplate() {
        for (String tab : OpeningBalances.TABS) {
            Map<String, Object> spec = OpeningBalances.spec(tab);
            assertFalse(((List<?>) spec.get("columns")).isEmpty(), tab);
            assertEquals(OpeningBalances.MAX_ROWS, spec.get("maxRows"));
        }
    }

    @Test void lockMessageComesFromTheTrigger() {
        var sql = new SQLException("ERROR: Kỳ 3/2026 đã khóa sổ. Nhờ quản trị đơn vị mở khóa.\n  Where: PL/pgSQL function", "TBLCK");
        var wrapped = new RuntimeException("could not execute", new RuntimeException(sql));
        assertEquals("Kỳ 3/2026 đã khóa sổ. Nhờ quản trị đơn vị mở khóa.", GlobalExceptionHandler.guardMessage(wrapped));
        var response = new GlobalExceptionHandler().handleGlobalException(wrapped);
        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertNull(GlobalExceptionHandler.guardMessage(new RuntimeException(new SQLException("boom", "23505"))));
    }
}
