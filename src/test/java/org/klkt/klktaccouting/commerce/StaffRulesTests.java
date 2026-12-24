package org.klkt.klktaccouting.commerce;
import org.klkt.klktaccouting.web.security.OpsAccess;

import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.commerce.StaffDesk;
import org.klkt.klktaccouting.service.commerce.StaffService;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Spec P4 (roles of the staff area) and P3 (short signup) rules that need no database. */
class StaffRulesTests {
    private List<String> cleanRoles(List<String> roles) {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var result = StaffDesk.cleanRoles(mapper.valueToTree(roles));
        return mapper.convertValue(result, mapper.getTypeFactory().constructCollectionType(List.class, String.class));
    }

    private String names(List<String> roles) {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        return new StaffService(null,null,mapper).names(mapper.valueToTree(roles)).asText();
    }
    @Test void approverRolesIncludeTheirBaseRole() {
        assertEquals(Set.of("ops", "ops_approver"), OpsAccess.effective(List.of("ops_approver")));
        assertEquals(Set.of("sales", "sales_approver", "legal"), OpsAccess.effective(List.of("sales_approver", "legal")));
        assertEquals(Set.of("finance"), OpsAccess.effective(List.of("finance")));
        assertFalse(OpsAccess.effective(List.of("admin")).contains("ops_approver"), "admin does not approve money by itself");
    }

    @Test void rolesAreCheckedAndSorted() {
        assertEquals(List.of("legal", "ops"), cleanRoles(List.of("ops", "legal", "ops")));
        assertThrows(ResponseStatusException.class, () -> cleanRoles(List.of()));
        assertThrows(ResponseStatusException.class, () -> cleanRoles(List.of("root")));
        assertEquals("Vận hành thanh toán, Pháp chế", names(List.of("ops", "legal")));
        assertEquals("", names(List.of()));
    }

    @Test void passDigestIsStableAndHidesThePass() {
        String d = OpsAccess.digest("pass-value-1234567890");
        assertEquals(64, d.length());
        assertEquals(d, OpsAccess.digest("pass-value-1234567890"));
        assertNotEquals(d, OpsAccess.digest("pass-value-1234567891"));
        assertEquals("a***@example.test", StaffDesk.mask("an@example.test"));
    }

    private final com.fasterxml.jackson.databind.ObjectMapper json=new com.fasterxml.jackson.databind.ObjectMapper();
    private final org.klkt.klktaccouting.service.commerce.SignupService signup=
            new org.klkt.klktaccouting.service.commerce.SignupService(null,null,null,null,json);

    private com.fasterxml.jackson.databind.JsonNode inspect(String mst,String buyer,String status) {
        var input=json.createObjectNode().put("mst",mst).put("buyerTax",buyer);
        if (status!=null) input.putObject("record").put("status",status);
        return signup.inspect(input);
    }

    @Test void unitTaxCodeIsNormalized() {
        assertEquals("0101234567",inspect(" 0101234567 ",null,null).get("mst").asText());
        assertEquals("0101234567-001",inspect("0101234567001",null,null).get("mst").asText());
        assertEquals("0101234567-001",inspect("0101234567-001",null,null).get("mst").asText());
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class,()->inspect("12345",null,null));
    }

    @Test void booksOpenAtOnceAndStaffCheckAfter() {
        var active=inspect("9900000009","9900000009","active");
        assertTrue(active.required("blockers").isEmpty());
        assertTrue(active.required("later").isEmpty());
        var unknown=inspect("9900000009","0309999999",null);
        assertTrue(unknown.required("blockers").isEmpty());
        assertEquals(json.valueToTree(List.of("Bên mua khác đơn vị dùng sổ.", "Chưa tra cứu được MST, đối chiếu tên và địa chỉ với cơ quan thuế.")),unknown.get("later"));
        assertEquals(json.valueToTree(List.of("MST không khớp số kiểm tra, có thể gõ nhầm.")),inspect("0101234567","0101234567","active").get("later"));
        assertEquals(json.valueToTree(List.of("Tra cứu MST không báo đang hoạt động.")),inspect("9900000009","9900000009","ceased").get("blockers"));
    }

    @Test void taxCodeCheckDigit() {
        assertTrue(inspect("9900000009",null,null).get("valid").asBoolean());
        assertTrue(inspect("9900000009-001",null,null).get("valid").asBoolean());
        assertFalse(inspect("0101234567",null,null).get("valid").asBoolean());
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class,()->inspect("12345",null,null));
    }

    @Test void lookupTextIsValidJson() throws Exception {
        var lookup=json.createObjectNode().put("name","Công ty "+(char)34+"A"+(char)34+(char)10+"B"+(char)92+"C").putNull("address");
        var gateway=org.mockito.Mockito.mock(org.klkt.klktaccouting.integration.CommerceGateway.class);
        var record=lookup.deepCopy().put("taxCode","9900000009").put("status","active");
        org.mockito.Mockito.when(gateway.find(json.getNodeFactory().textNode("9900000009"))).thenReturn(record);
        var service=new org.klkt.klktaccouting.service.commerce.SignupService(null,gateway,null,null,json);
        var context=json.createObjectNode().put("trial",false).put("uid","server");
        var input=json.createObjectNode().put("requestId",java.util.UUID.randomUUID().toString())
                .put("trial",true).put("uid","client").put("sameBuyer",true).put("plan","Basic");
        input.putObject("unit").put("mst","9900000009").put("name","Lab").put("mode","sme").put("opened","2026-01-01");
        var prepared=service.prepare(context,input);
        assertEquals(lookup.put("status","active"),prepared.required("lookup"));
        assertTrue(record.has("taxCode"));
        assertEquals("server",prepared.required("uid").textValue());
        assertFalse(prepared.required("trial").booleanValue());
        assertTrue(prepared.required("open").booleanValue());
    }
}
