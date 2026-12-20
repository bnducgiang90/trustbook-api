package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.commerce.BookExport;
import org.klkt.klktaccouting.service.commerce.BookService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ScratchDatabaseTest
@Transactional
class BookTests {
    @Autowired JdbcTemplate jdbc;
    @Autowired BookService books;
    @Autowired BookExport export;
    @Autowired ObjectMapper mapper;
    final UUID wid=UUID.randomUUID();
    ObjectNode scope;

    @BeforeEach void prepare() {
        jdbc.update("insert into commerce.workspace(id,name,ends) values(?,'Lab',now()+interval '1 year')",wid);
        jdbc.update("insert into commerce.unit(mst,workspace,opened,mode,name) values('9900000001',?,'2026-01-01','household','Lab')",wid);
        jdbc.update("insert into portal_v2.unit_access values ('9900000001','lab-manager','manager',true)");
        // Closing a month needs the unit's fiscal year to be open; rolled back with the test.
        jdbc.update("insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('9900000001',2026,1)");
        scope=mapper.createObjectNode().put("mst","9900000001").put("uid","lab-manager")
                .put("wid",wid.toString()).put("write",true).put("start","2026-11-01").put("end","2026-12-01");
    }

    private ObjectNode bill() {
        return mapper.createObjectNode().put("id",UUID.randomUUID().toString()).put("direction","receipt")
                .put("amount",200).put("partner","Lab").put("day","2026-11-02");
    }

    @Test void retriesDoNotDuplicateDebtOrReceipt() throws Exception {
        var debt=bill();
        var receipt=bill().put("amount",125).put("memo","Lab").put("dueId",debt.get("id").asText());
        books.due(scope,debt);
        books.due(scope,debt);
        books.entry(scope,receipt);
        books.entry(scope,receipt);
        assertEquals(1,books.list(scope).size());
        assertEquals(75,books.dues(scope).at("/0/remaining").longValue());
        receipt.put("id",UUID.randomUUID().toString());
        assertEquals("TB409",assertThrows(SQLException.class,()->books.entry(scope,receipt)).getSQLState());
    }

    @Test void respectsLockedMonth() throws Exception {
        books.period(scope,mapper.createObjectNode().put("month","2026-11").put("locked",true));
        assertEquals("TB409",assertThrows(SQLException.class,()->books.due(scope,bill())).getSQLState());
    }

    @Test void refusesClosedYear() {
        assertEquals("TB400",assertThrows(SQLException.class,()->books.due(scope,bill().put("day","2099-11-02"))).getSQLState());
    }

    @Test void exportsEveryRelationAndCrossesBatchBoundary() throws Exception {
        jdbc.update("""
                insert into commerce.cash_entry(mst,id,day,direction,amount,memo,actor)
                select '9900000001',gen_random_uuid(),'2026-11-01','receipt',n,'sample','lab-manager'
                from generate_series(1,501) n
                """);
        var bytes=MockMvcBuilders.standaloneSetup(export).build().perform(
                get("/api/commerce/workspaces/"+wid+"/units/9900000001/export").requestAttr("user",Map.of("uid","lab-manager")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        Set<String> files=new HashSet<>();
        try (var zip=new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) {
                assertTrue(files.add(entry.getName()));
                String lines=new String(zip.readAllBytes(),StandardCharsets.UTF_8);
                if (entry.getName().equals("commerce.cash_entry.ndjson")) {
                    assertEquals(501,lines.lines().distinct().count());
                    for (var line : lines.lines().toList()) assertEquals("9900000001",mapper.readTree(line).required("mst").asText());
                }
            }
        }
        assertEquals(42,files.size());
        assertTrue(files.contains("manifest.json"));
        assertTrue(files.contains("commerce.cash_entry.ndjson"));
    }
}
