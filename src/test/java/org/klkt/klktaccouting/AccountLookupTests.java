package org.klkt.klktaccouting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.catalog.AccountLookupController;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class AccountLookupTests {
    @Autowired AccountLookupController controller;
    @Autowired ObjectMapper json;
    @Autowired IDatabaseExecutor database;

    @Test
    void readsCatalogAndObjectDetailsForSessionOrganization() throws Exception {
        var fixture = database.executeQuery("""
                select a.mst, a.sohieutk, a.du_no_dau_ky::text, a.du_co_dau_ky::text,
                       count(*) over (partition by a.mst) as accounts,
                       (select count(*) from public.tbldmtaikhoan_chitiet d
                        where d.mst=a.mst and d.sohieutk=a.sohieutk) as details
                from public.tbldmtaikhoan a order by details desc, a.mst, a.sohieutk limit 1
                """, Map.of());
        assumeFalse(fixture.isEmpty(), "Danh mục chưa có tài khoản để đối chiếu");
        var expected = fixture.get(0);
        var user = Map.of("tax_code", expected.get("mst"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        byte[] body = mvc.perform(get("/api/dm/accounts").requestAttr("user", user))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        JsonNode catalog = json.readTree(body);
        assertEquals(expected.get("mst"), catalog.path("mst").asText());
        assertEquals(((Number) expected.get("accounts")).intValue(), catalog.path("items").size());
        var account = java.util.stream.StreamSupport.stream(catalog.path("items").spliterator(), false)
                .filter(row -> row.path("sohieutk").asText().equals(expected.get("sohieutk")))
                .findFirst().orElseThrow();
        assertEquals(expected.get("du_no_dau_ky"), account.get("du_no_dau_ky").textValue());
        assertEquals(expected.get("du_co_dau_ky"), account.get("du_co_dau_ky").textValue());
        body = mvc.perform(get("/api/dm/accounts/details").requestAttr("user", user)
                        .param("code", expected.get("sohieutk").toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        JsonNode details = json.readTree(body);
        assertEquals(((Number) expected.get("details")).intValue(), details.size());
        var params = new java.util.LinkedHashMap<String, Object>();
        params.put("mst", expected.get("mst"));
        params.put("code", expected.get("sohieutk"));
        var amounts = database.executeQuery("""
                select ma_chitiet, du_no_dau_ky::text, du_co_dau_ky::text
                from public.tbldmtaikhoan_chitiet where mst=? and sohieutk=? order by ma_chitiet
                """, params);
        for (int i = 0; i < amounts.size(); i++) {
            for (String column : amounts.get(i).keySet()) {
                assertEquals(amounts.get(i).get(column), details.get(i).get(column).textValue());
            }
        }
    }

    @Test
    void requiresOrganizationInAuthenticatedContext() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(get("/api/dm/accounts").param("mst", "demo").requestAttr("user", Map.of()))
                .andExpect(status().isForbidden());
    }
}
