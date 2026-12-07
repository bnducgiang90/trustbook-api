package org.klkt.klktaccouting.commerce;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class RegistrationCodeTests {
    @Test void codesHaveSixDigitsIncludingLeadingZeros() {
        var seen = new HashSet<String>();
        for (int i = 0; i < 2000; i++) {
            String code = Registration.newCode();
            assertTrue(code.matches("[0-9]{6}"), code);
            seen.add(code);
        }
        assertTrue(seen.size() > 1900, "codes are random");
    }

    @Test void digestDependsOnEmailAndCode() {
        String a = Registration.digest("a@example.test:123456:pepper");
        assertNotEquals(a, Registration.digest("b@example.test:123456:pepper"));
        assertNotEquals(a, Registration.digest("a@example.test:123457:pepper"));
        assertEquals(64, a.length());
    }

    @Test void phoneIsOptionalAtSignupAndCheckedWhenGiven() {
        assertNull(Registration.phone("  ", false));
        assertEquals("0900000000", Registration.phone("0900 000.000", false));
        assertEquals("02439999999", Registration.phone("024 3999 9999", true));
        assertThrows(ResponseStatusException.class, () -> Registration.phone("", true));
        assertThrows(ResponseStatusException.class, () -> Registration.phone("+84900000000", true));
        assertThrows(ResponseStatusException.class, () -> Registration.phone("090000", true));
    }

    @Test void passwordNeedsTwelveCharactersAndMayNotBeTheEmail() {
        Registration.password("mot-mat-khau-dai", "a@example.test");
        assertThrows(ResponseStatusException.class, () -> Registration.password("ngan", "a@example.test"));
        assertThrows(ResponseStatusException.class, () -> Registration.password("A@Example.test", "a@example.test"));
        assertThrows(ResponseStatusException.class, () -> Registration.password("ă".repeat(37), "a@example.test"));
    }
}
