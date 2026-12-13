package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.core.text.OpeningColumns;
import org.klkt.klktaccouting.core.text.SheetNumbers;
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
        assertEquals(new BigDecimal("1250"), SheetNumbers.amount("1.250"));
        assertEquals(new BigDecimal("1500000"), SheetNumbers.amount("1.500.000"));
        assertEquals(new BigDecimal("12.5"), SheetNumbers.amount("12,5"));
        assertEquals(new BigDecimal("2500"), SheetNumbers.amount(2500));
        assertEquals(BigDecimal.ZERO, SheetNumbers.amount(""));
        assertEquals(BigDecimal.ZERO, SheetNumbers.amount(null));
        assertEquals(new BigDecimal("1500000"), SheetNumbers.amount("1.500.000 "));
        assertThrows(NumberFormatException.class, () -> SheetNumbers.amount("mười"));
    }

    @Test void everyTabHasATemplate() {
        for (String tab : OpeningColumns.TABS) {
            var spec = OpeningColumns.spec(tab);
            assertFalse(spec.required("columns").isEmpty(), tab);
            assertEquals(OpeningColumns.MAX_ROWS, spec.required("maxRows").intValue());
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
