package org.klkt.klktaccouting.commerce;

import org.klkt.klktaccouting.core.security.RegistrationRules;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class OrderRulesTests {
    private void buyerRules(String kind,String tax) {
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        new org.klkt.klktaccouting.service.commerce.OrderService(null,null,mapper,72)
                .buyer(mapper.createObjectNode().put("buyerKind",kind).put("taxCode",tax));
    }
    @Test void buyerKindIsRequiredAndDecidesWhetherAnMstIsNeeded() {
        buyerRules("company", "0101234567");
        buyerRules("household", "8000000001");
        buyerRules("person", "");
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> buyerRules(null, "0101234567"));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> buyerRules("shop", "0101234567"));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> buyerRules("company", ""));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> buyerRules("household", " "));
    }

    @Test void phoneIsRequiredOnOrders() {
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> RegistrationRules.phone(null, true));
        assertEquals("0912345678", RegistrationRules.phone("0912 345 678", true));
    }

    @Test void transferTimeMayNotBeInTheFuture() {
        org.klkt.klktaccouting.controller.commerce.PaymentInput.paidAt(java.time.Instant.now().minusSeconds(60).toString());
        org.klkt.klktaccouting.controller.commerce.PaymentInput.paidAt(java.time.OffsetDateTime.now().minusHours(1).toString());
        assertThrows(ResponseStatusException.class, () -> org.klkt.klktaccouting.controller.commerce.PaymentInput.paidAt(java.time.Instant.now().plusSeconds(3600).toString()));
        assertThrows(ResponseStatusException.class, () -> org.klkt.klktaccouting.controller.commerce.PaymentInput.paidAt("hôm qua"));
        assertThrows(ResponseStatusException.class, () -> org.klkt.klktaccouting.controller.commerce.PaymentInput.paidAt(""));
    }

    @Test void csvCellsAreQuotedAndFormulaSafe() {
        assertEquals("TB123456", org.klkt.klktaccouting.controller.commerce.OpsPayments.csv("TB123456"));
        assertEquals("\"a,b\"", org.klkt.klktaccouting.controller.commerce.OpsPayments.csv("a,b"));
        assertEquals("\"'=SUM(A1)\"", org.klkt.klktaccouting.controller.commerce.OpsPayments.csv("=SUM(A1)"));
    }
}
