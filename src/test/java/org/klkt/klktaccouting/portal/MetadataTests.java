package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.catalog.KLKTCateController;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ScratchDatabaseTest
@Transactional
class MetadataTests {
    @Autowired KLKTCateController controller;
    @Autowired JdbcTemplate jdbc;
    MockMvc mvc;

    @BeforeEach void setup() {
        jdbc.execute("create table public.lab_catalog(id int, mst text, label text, primary key(id,mst))");
        jdbc.execute("insert into public.lab_catalog values (1,'A','First'),(2,'B','Second')");
        jdbc.execute("""
            insert into public.k_metadata(id,table_name,columns,column_types,column_searchs,column_primarys,column_dropdown_sources)
            values (-9801,'lab_catalog','{"id":true,"mst":true,"label":true}','{}','["label"]','["id"]',
            '[{"name":"choice","type":"dropdown","source_table":"lab_catalog","value_column":"id","label_column":"label"}]')
            """);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .defaultRequest(get("/").requestAttr("user",Map.of("tax_code","A")).contentType("application/json")).build();
    }

    @Test void readsOnlyCurrentOrganization() throws Exception {
        mvc.perform(get("/api/cate/metadata/lab_catalog")).andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.columns.id").value(true))
                .andExpect(jsonPath("$.dropdownValues.choice.length()").value(1))
                .andExpect(jsonPath("$.dropdownValues.choice[0].name").value("First"));
        mvc.perform(post("/api/cate/search/lab_catalog").content("""
                {"query":"IRS"}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$[0].label").value("First"));
        mvc.perform(get("/api/cate/get-all/lab_catalog")).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/cate/get-tables")).andExpect(status().isOk());
    }

    @Test void scopesAllMutationsAndIgnoresClientOrganization() throws Exception {
        mvc.perform(post("/api/cate/create/lab_catalog").content("""
                {"id":3,"label":"Created","mst":"B"}
                """)).andExpect(content().string("Created"));
        mvc.perform(put("/api/cate/update/lab_catalog/2").content("""
                {"label":"Other"}
                """)).andExpect(content().string("No match data update!"));
        mvc.perform(delete("/api/cate/delete/lab_catalog/2")).andExpect(content().string("No match data delete!"));
        mvc.perform(put("/api/cate/edit/lab_catalog").content("""
                {"id":3,"label":"Edited","primaryKeys":["mst"]}
                """)).andExpect(content().string("Updated"));
        mvc.perform(delete("/api/cate/remove/lab_catalog").content("""
                {"id":3}
                """)).andExpect(content().string("Deleted"));
        org.junit.jupiter.api.Assertions.assertEquals("Second",jdbc.queryForObject(
                "select label from public.lab_catalog where mst='B'",String.class));
    }

    @Test void rejectsUnknownTable() throws Exception {
        mvc.perform(get("/api/cate/get-all/unlisted")).andExpect(status().isNotFound());
    }

    @Test void rejectsUnknownColumn() throws Exception {
        mvc.perform(put("/api/cate/edit/lab_catalog").content("""
                {"id":1,"undefined":1}
                """)).andExpect(status().isBadRequest());
    }

    @Test void requiresSessionScope() throws Exception {
        mvc.perform(get("/api/cate/get-all/lab_catalog").requestAttr("user",Map.of()))
                .andExpect(status().isForbidden());
    }
}
