package org.klkt.klktaccouting.commerce;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class OrderRulesTests {
    @Test void buyerKindIsRequiredAndDecidesWhetherAnMstIsNeeded() {
        CommerceService.buyerRules("company", "0101234567");
        CommerceService.buyerRules("household", "8000000001");
        CommerceService.buyerRules("person", "");
        assertThrows(ResponseStatusException.class, () -> CommerceService.buyerRules(null, "0101234567"));
        assertThrows(ResponseStatusException.class, () -> CommerceService.buyerRules("shop", "0101234567"));
        assertThrows(ResponseStatusException.class, () -> CommerceService.buyerRules("company", ""));
        assertThrows(ResponseStatusException.class, () -> CommerceService.buyerRules("household", " "));
    }

    @Test void phoneIsRequiredOnOrders() {
        assertThrows(ResponseStatusException.class, () -> Registration.phone(null, true));
        assertEquals("0912345678", Registration.phone("0912 345 678", true));
    }

    @Test void transferTimeMayNotBeInTheFuture() {
        Payments.paidAt(java.time.Instant.now().minusSeconds(60).toString());
        Payments.paidAt(java.time.OffsetDateTime.now().minusHours(1).toString());
        assertThrows(ResponseStatusException.class, () -> Payments.paidAt(java.time.Instant.now().plusSeconds(3600).toString()));
        assertThrows(ResponseStatusException.class, () -> Payments.paidAt("hôm qua"));
        assertThrows(ResponseStatusException.class, () -> Payments.paidAt(""));
    }

    @Test void csvCellsAreQuotedAndFormulaSafe() {
        assertEquals("TB123456", OpsPayments.csv("TB123456"));
        assertEquals("\"a,b\"", OpsPayments.csv("a,b"));
        assertEquals("\"'=SUM(A1)\"", OpsPayments.csv("=SUM(A1)"));
    }
}
