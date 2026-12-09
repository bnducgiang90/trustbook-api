package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Spec R6.7: how a cell of the import file is read. */
class CatalogTransferTests {
    private static final CatalogTransfer.Spec PARTNERS = CatalogTransfer.spec("customers");
    private static final CatalogTransfer.Spec ASSETS = CatalogTransfer.spec("assets");

    @Test void numbersWrittenTheVietnameseWayOrByExcel() {
        assertEquals(new BigDecimal("1250000.5"), CatalogTransfer.number("1.250.000,5", "Số"));
        assertEquals(new BigDecimal("1250000"), CatalogTransfer.number("1,250,000", "Số"));
        assertEquals(new BigDecimal("12.5"), CatalogTransfer.number("12,5", "Số"));
        assertEquals(new BigDecimal("2500"), CatalogTransfer.number(2500, "Số"));
        assertThrows(IllegalArgumentException.class, () -> CatalogTransfer.number("mười", "Số"));
    }

    @Test void taxCodesAndRequiredCells() {
        var mst = PARTNERS.col("mst_kh_ncc");
        assertEquals("0101234567", CatalogTransfer.value(mst, " 0101234567 "));
        assertEquals("0101234567-001", CatalogTransfer.value(mst, "0101234567-001"));
        assertNull(CatalogTransfer.value(mst, "-"));
        var wrong = assertThrows(IllegalArgumentException.class, () -> CatalogTransfer.value(mst, "12345"));
        assertTrue(wrong.getMessage().startsWith("Mã số thuế gồm 10 chữ số"));
        var name = PARTNERS.col("ten_congty");
        assertEquals("Thiếu tên đối tác.", assertThrows(IllegalArgumentException.class, () -> CatalogTransfer.value(name, "  ")).getMessage());
    }

    @Test void datesAndCodes() {
        var day = ASSETS.col("ngaylap_the");
        assertEquals(LocalDate.of(2026, 1, 15), CatalogTransfer.value(day, "15/01/2026"));
        assertEquals(LocalDate.of(2026, 1, 15), CatalogTransfer.value(day, "2026-01-15T00:00:00"));
        assertThrows(IllegalArgumentException.class, () -> CatalogTransfer.value(day, "hôm qua"));
        var code = ASSETS.col("ma_taisan");
        assertThrows(IllegalArgumentException.class, () -> CatalogTransfer.value(code, "TS 01"));
        assertEquals("TS-01", CatalogTransfer.value(code, "TS-01"));
    }

    @Test void parentIsTheLongestPrefix() {
        assertEquals("112", CatalogTransfer.parent("1121", Set.of("111", "112", "11")));
        assertEquals("1121", CatalogTransfer.parent("11211", Set.of("112", "1121")));
        assertNull(CatalogTransfer.parent("111", Set.of("11")));
    }

    @Test void everyCatalogHasAnExampleForEachColumn() {
        for (var s : CatalogTransfer.SPECS.values())
            for (var c : s.fileCols()) assertTrue(s.example().containsKey(c.field()), s.key() + " example lacks " + c.field());
    }
}
