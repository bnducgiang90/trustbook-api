package org.klkt.klktaccouting.portal;

import java.util.Map;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.exception.CodedStatusException;
import org.klkt.klktaccouting.security.SubscriptionAccess;
import org.springframework.test.context.TestPropertySource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ScratchDatabaseTest
@TestPropertySource(properties = "TRUSTBOOK_EXPORT_DAYS=7")
@AutoConfigureMockMvc(addFilters = false)
@Transactional
@Sql(statements = {
        "create table if not exists public.k_orgs(id int, u_id text, tax_code text, k_name text, email text)",
        "create table if not exists public.k_users(u_id text default 'tester', username text, email text, hash_password text, password text, fullname text, org_id int, org_u_id text)",
        "create table if not exists public.tbldmnamtaichinh(mst text, namtc int)",
        "insert into public.k_orgs(id,u_id,tax_code,k_name,email) values (101,'org-home','test-home','Home','home@example.invalid'), (102,'org-client','test-client','Client','client@example.invalid')",
        "insert into portal_v2.unit_access(mst,user_id,role) values ('test-client','manager','manager')",
        "insert into public.tbldmnamtaichinh(mst,namtc) values ('test-client',2025), ('test-home',2024)"})
class PortalAccessTests {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    private final Map<String, Object> home = Map.of("tax_code", "test-home", "uid", "manager", "financialYear", 2024);

    @Autowired SubscriptionAccess subscription;
    @Autowired ObjectMapper mapper;

    @Test void discoveryAndLiveCheckAgreeAsAccessChanges() throws Exception {
        var workspace = UUID.randomUUID();
        jdbc.update("insert into commerce.workspace(id,name) values(?,'Access test')", workspace);
        jdbc.update("insert into commerce.unit(mst,workspace,opened,mode,name) values('test-client',?,current_date,'household','Client')",
                workspace);
        assertBook("active", false, false, false, null, null);
        jdbc.update("update commerce.unit set read_only=true where mst='test-client'");
        assertBook("read_only", false, false, true, "Đơn vị đang ở chế độ chỉ đọc vì vượt hạn mức của gói hiện tại.", "book_read_only");
        jdbc.update("update commerce.workspace set ends=now()-interval '1 day' where id=?", workspace);
        assertBook("expired", true, false, true, "Gói đã hết hạn. Chỉ xem và xuất dữ liệu trong thời hạn lưu sổ.", "book_subscription_expired");
        jdbc.update("update commerce.workspace set ends=now()-interval '7 days' where id=?", workspace);
        assertBook("archived", true, true, true, "Đã hết thời gian truy cập sổ.", "book_access_archived");
    }

    private void assertBook(String statusName, boolean expired, boolean archived, boolean readOnly,
                            String reason, String deniedCode) throws Exception {
        var response = mvc.perform(get("/api/portal/access/units").requestAttr("user", home))
                .andExpect(status().isOk()).andReturn().getResponse();
        var units = mapper.readTree(response.getContentAsByteArray());
        assertEquals(2, units.size());
        var client = units.get(0); // ORDER BY name: Client, Home
        assertEquals("test-client", client.path("mst").asText());
        assertEquals("manager", client.path("role").asText());
        assertEquals(statusName, client.path("book_status").asText());
        assertEquals(!archived, client.required("can_enter").booleanValue());
        assertEquals(expired, client.required("expired").booleanValue());
        assertEquals(archived, client.required("archived").booleanValue());
        assertEquals(readOnly, client.required("read_only").booleanValue());
        assertEquals(reason, client.required("book_reason").asText(null));
        var legacy = units.get(1);
        assertEquals("active", legacy.path("book_status").asText());
        assertTrue(legacy.path("can_enter").asBoolean());
        assertTrue(legacy.required("book_reason").isNull());
        for (boolean write : new boolean[]{false, true}) {
            if (archived || (write && deniedCode != null)) {
                var error = assertThrows(CodedStatusException.class, () -> subscription.check("test-client", write));
                assertEquals(403, error.getStatusCode().value());
                assertEquals(deniedCode, error.code());
            } else {
                subscription.check("test-client", write);
            }
        }
    }

    @Test void selectedUnitAndYearAreScopedToOneRequest() throws Exception {
        var result = mvc.perform(get("/api/portal/access/units").requestAttr("user", home)
                        .header("X-Portal-Unit", "test-client").header("X-Portal-Year", "2025"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2)).andReturn();
        var scoped = (Map<?, ?>) result.getRequest().getAttribute("user");
        assertEquals("test-client", scoped.get("tax_code"));
        assertEquals("test-home", scoped.get("home_mst"));
        assertEquals(2025, scoped.get("financialYear"));

        var next = mvc.perform(get("/api/portal/access/units").requestAttr("user", home))
                .andExpect(status().isOk()).andReturn();
        assertEquals(home, next.getRequest().getAttribute("user"));
    }

    @Test void accountRoutesRejectUnavailableUnitOrYearBeforeReadingData() throws Exception {
        mvc.perform(get("/api/dm/accounts").requestAttr("user", home).header("X-Portal-Unit", "unknown"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/dm/accounts/details").param("code", "111").requestAttr("user", home)
                        .header("X-Portal-Unit", "test-client").header("X-Portal-Year", "2024"))
                .andExpect(status().isBadRequest());
    }

    @Test void manualImportPreservesDecimalsBeyondDoublePrecision() throws Exception {
        String body = """
                {"seller":"test-home","form":"1","series":"P","number":"001","date":"2026-01-15",
                 "gross":12345678901234567.89,"currency":"VND"}
                """;
        mvc.perform(post("/api/portal/inbox/import").requestAttr("user", home)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.created").value(true));
        var gross = jdbc.queryForObject("""
                select gross from portal_v2.invoice_inbox
                where mst='test-home' and series='P' and number='001'
                """, java.math.BigDecimal.class);
        assertEquals(0, new java.math.BigDecimal("12345678901234567.89").compareTo(gross));
    }

    @Test void manualImportUsesSelectedUnitAndDeduplicates() throws Exception {
        String body = """
                {"seller":"test-client","form":"1","series":"AB","number":"123","date":"2026-01-15","gross":100,"currency":"VND"}
                """;
        for (boolean expected : new boolean[]{true, false}) {
            mvc.perform(post("/api/portal/inbox/import").requestAttr("user", home)
                            .header("X-Portal-Unit", "test-client").contentType("application/json").content(body))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.created").value(expected));
        }
        assertEquals("manager", jdbc.queryForObject("""
                select imported_by from portal_v2.invoice_inbox
                where mst='test-client' and seller='test-client' and series='AB' and form='1' and number='123'
                """, String.class));
        mvc.perform(post("/api/portal/inbox/import").requestAttr("user", home)
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
    }

    @Test void bothUserEndpointsUseTheSameProvisioningRules() throws Exception {
        var manager = Map.of("tax_code", "test-client", "uid", "manager");
        String portal = """
                {"username":"test.portal","password":"test-password-long","email":"one@example.test","name":"Portal"}
                """;
        String auth = """
                {"username":"test.auth","password":"test-password-long","email":"two@example.test"}
                """;
        mvc.perform(post("/api/portal/access/users").requestAttr("user", manager)
                        .contentType("application/json").content(portal))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/register").requestAttr("user", manager)
                        .contentType("application/json").content(auth))
                .andExpect(status().isCreated()).andExpect(content().string("User registered successfully"));
        assertEquals("test.auth", jdbc.queryForObject(
                "select fullname from public.k_users where username='test.auth'", String.class));
        for (String hash : jdbc.queryForList(
                "select hash_password from public.k_users where username in ('test.auth','test.portal')", String.class)) {
            assertTrue(passwords.matches("test-password-long", hash));
        }
        // SEC SP-1: the legacy plain text column stays empty for users made through either route.
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from public.k_users where username in ('test.auth','test.portal') and coalesce(password,'')<>''", Integer.class));
        mvc.perform(post("/api/auth/register").requestAttr("user", manager)
                        .contentType("application/json").content(auth))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/portal/access/users").requestAttr("user", home)
                        .contentType("application/json").content(portal.replace("test.portal", "test.denied")))
                .andExpect(status().isConflict());
        assertEquals(0, jdbc.queryForObject("select count(*) from public.k_users where username='test.denied'", Integer.class));
    }
}
