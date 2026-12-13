package org.klkt.klktaccouting.commerce;

import org.klkt.klktaccouting.core.security.RegistrationRules;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class RegistrationCodeTests {
    @Test void codesHaveSixDigitsIncludingLeadingZeros() {
        var seen = new HashSet<String>();
        for (int i = 0; i < 2000; i++) {
            String code = RegistrationRules.newCode();
            assertTrue(code.matches("[0-9]{6}"), code);
            seen.add(code);
        }
        assertTrue(seen.size() > 1900, "codes are random");
    }

    @Test void digestDependsOnEmailAndCode() {
        String a = RegistrationRules.digest("a@example.test:123456:pepper");
        assertNotEquals(a, RegistrationRules.digest("b@example.test:123456:pepper"));
        assertNotEquals(a, RegistrationRules.digest("a@example.test:123457:pepper"));
        assertEquals(64, a.length());
    }

    @Test void phoneIsOptionalAtSignupAndCheckedWhenGiven() {
        assertNull(RegistrationRules.phone("  ", false));
        assertEquals("0900000000", RegistrationRules.phone("0900 000.000", false));
        assertEquals("02439999999", RegistrationRules.phone("024 3999 9999", true));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> RegistrationRules.phone("", true));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> RegistrationRules.phone("+84900000000", true));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> RegistrationRules.phone("090000", true));
    }

    @Test void passwordNeedsTwelveCharactersAndMayNotBeTheEmail() {
        RegistrationRules.password("mot-mat-khau-dai", "a@example.test");
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> RegistrationRules.password("ngan", "a@example.test"));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> RegistrationRules.password("A@Example.test", "a@example.test"));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class, () -> RegistrationRules.password("ă".repeat(37), "a@example.test"));
    }
}
