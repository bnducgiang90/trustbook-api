package org.klkt.klktaccouting.commerce;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Spec P4 (roles of the staff area) and P3 (short signup) rules that need no database. */
class StaffRulesTests {
    @Test void approverRolesIncludeTheirBaseRole() {
        assertEquals(Set.of("ops", "ops_approver"), OpsAccess.effective(List.of("ops_approver")));
        assertEquals(Set.of("sales", "sales_approver", "legal"), OpsAccess.effective(List.of("sales_approver", "legal")));
        assertEquals(Set.of("finance"), OpsAccess.effective(List.of("finance")));
        assertFalse(OpsAccess.effective(List.of("admin")).contains("ops_approver"), "admin does not approve money by itself");
    }

    @Test void rolesAreCheckedAndSorted() {
        assertEquals(List.of("legal", "ops"), StaffDesk.cleanRoles(List.of("ops", "legal", "ops")));
        assertThrows(ResponseStatusException.class, () -> StaffDesk.cleanRoles(List.of()));
        assertThrows(ResponseStatusException.class, () -> StaffDesk.cleanRoles(List.of("root")));
        assertEquals("Vận hành thanh toán, Pháp chế", StaffDesk.names(List.of("ops", "legal")));
        assertEquals("", StaffDesk.names(List.of()));
    }

    @Test void passDigestIsStableAndHidesThePass() {
        String d = OpsAccess.digest("pass-value-1234567890");
        assertEquals(64, d.length());
        assertEquals(d, OpsAccess.digest("pass-value-1234567890"));
        assertNotEquals(d, OpsAccess.digest("pass-value-1234567891"));
        assertEquals("a***@example.test", StaffDesk.mask("an@example.test"));
    }

    @Test void unitTaxCodeIsNormalized() {
        assertEquals("0101234567", SignupOrders.mst(" 0101234567 "));
        assertEquals("0101234567-001", SignupOrders.mst("0101234567001"));
        assertEquals("0101234567-001", SignupOrders.mst("0101234567-001"));
        assertThrows(ResponseStatusException.class, () -> SignupOrders.mst("12345"));
    }

    /** R3.4: open with the payment only when the buyer is the unit and the registry says the MST is active. */
    @Test void booksOpenWithPaymentOnlyWhenEveryConditionHolds() {
        var active = new CommercePartners.TaxRecord("0101234567", "Công ty A", "Hà Nội", "active");
        assertEquals(List.of(), SignupOrders.openBlockers("0101234567", "0101234567", active));
        assertEquals(List.of("Bên mua khác đơn vị dùng sổ."), SignupOrders.openBlockers("0101234567", "0309999999", active));
        assertEquals(List.of("Chưa tra cứu được trạng thái MST."), SignupOrders.openBlockers("0101234567", "0101234567", null));
        var ceased = new CommercePartners.TaxRecord("0101234567", "Công ty A", "Hà Nội", "ceased");
        assertEquals(List.of("Tra cứu MST không báo đang hoạt động."), SignupOrders.openBlockers("0101234567", "0101234567", ceased));
    }

    @Test void lookupTextIsValidJson() throws Exception {
        String quoted = SignupOrders.quote("Công ty \"A\"\nB\\C");
        var parsed = new com.fasterxml.jackson.databind.ObjectMapper().readValue(quoted, String.class);
        assertEquals("Công ty \"A\"\nB\\C", parsed);
        assertEquals("null", SignupOrders.quote(null));
    }
}
