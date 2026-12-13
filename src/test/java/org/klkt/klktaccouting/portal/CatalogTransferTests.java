package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.text.CatalogColumns;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Spec R6.7: how a cell of the import file is read. */
class CatalogTransferTests {
    private static final JsonNode PARTNERS = CatalogColumns.spec("customers");
    private static final JsonNode ASSETS = CatalogColumns.spec("assets");

    @Test void numbersWrittenTheVietnameseWayOrByExcel() {
        assertEquals(new BigDecimal("1250000.5"), CatalogColumns.number("1.250.000,5", "Số"));
        assertEquals(new BigDecimal("1250000"), CatalogColumns.number("1,250,000", "Số"));
        assertEquals(new BigDecimal("12.5"), CatalogColumns.number("12,5", "Số"));
        assertEquals(new BigDecimal("2500"), CatalogColumns.number(2500, "Số"));
        assertThrows(IllegalArgumentException.class, () -> CatalogColumns.number("mười", "Số"));
    }

    @Test void taxCodesAndRequiredCells() {
        var mst = CatalogColumns.column(PARTNERS,"mst_kh_ncc");
        assertEquals("0101234567", CatalogColumns.value(mst, " 0101234567 "));
        assertEquals("0101234567-001", CatalogColumns.value(mst, "0101234567-001"));
        assertNull(CatalogColumns.value(mst, "-"));
        var wrong = assertThrows(IllegalArgumentException.class, () -> CatalogColumns.value(mst, "12345"));
        assertTrue(wrong.getMessage().startsWith("Mã số thuế gồm 10 chữ số"));
        var name = CatalogColumns.column(PARTNERS,"ten_congty");
        assertEquals("Thiếu tên đối tác.", assertThrows(IllegalArgumentException.class, () -> CatalogColumns.value(name, "  ")).getMessage());
    }

    @Test void datesAndCodes() {
        var day = CatalogColumns.column(ASSETS,"ngaylap_the");
        assertEquals(LocalDate.of(2026, 1, 15), CatalogColumns.value(day, "15/01/2026"));
        assertEquals(LocalDate.of(2026, 1, 15), CatalogColumns.value(day, "2026-01-15T00:00:00"));
        assertThrows(IllegalArgumentException.class, () -> CatalogColumns.value(day, "hôm qua"));
        var code = CatalogColumns.column(ASSETS,"ma_taisan");
        assertThrows(IllegalArgumentException.class, () -> CatalogColumns.value(code, "TS 01"));
        assertEquals("TS-01", CatalogColumns.value(code, "TS-01"));
    }

    @Test void parentIsTheLongestPrefix() {
        assertEquals("112", CatalogColumns.parent("1121", Set.of("111", "112", "11")));
        assertEquals("1121", CatalogColumns.parent("11211", Set.of("112", "1121")));
        assertNull(CatalogColumns.parent("111", Set.of("11")));
    }

    @Test void everyCatalogHasAnExampleForEachColumn() {
        for (var s : CatalogColumns.catalogs())
            for (var c : s.required("columns")) assertTrue(s.required("example").has(c.required("field").asText()), s.required("key") + " example lacks " + c.required("field"));
    }
}
