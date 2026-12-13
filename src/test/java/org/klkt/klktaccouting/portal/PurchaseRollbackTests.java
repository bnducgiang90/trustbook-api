package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.repository.purchase.PurchaseRepository;
import org.klkt.klktaccouting.service.purchase.PurchaseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ScratchDatabaseTest
class PurchaseRollbackTests {
    @Autowired PurchaseService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @MockBean PurchaseRepository repository;

    @Test void serviceRollsBackCheckedAndInvalidJsonResults() throws Exception {
        // The injected repository writes through the same Spring transaction as the real executor.
        String marker = "rollback_" + UUID.randomUUID().toString().replace("-", "");
        var context = mapper.createObjectNode().put("uid","test").put("id", UUID.randomUUID().toString());
        var command = mapper.createObjectNode().put("action","POST").put("version",3);
        jdbc.execute("create table public." + marker + "(id int)");
        try {
            when(repository.change(any())).thenAnswer(invocation -> {
                jdbc.update("insert into public." + marker + " values (1)");
                throw new SQLException("forced checked error", "P0001");
            }).thenAnswer(invocation -> {
                jdbc.update("insert into public." + marker + " values (2)");
                return mapper.readTree("[{\"error\":\"conflict\"}]");
            });
            assertThrows(SQLException.class, () -> service.change(context, command));
            assertEquals(0, jdbc.queryForObject("select count(*) from public." + marker, Integer.class));
            assertThrows(IllegalArgumentException.class, () -> service.change(context, command));
            assertEquals(0, jdbc.queryForObject("select count(*) from public." + marker, Integer.class));
        } finally {
            jdbc.execute("drop table public." + marker);
        }
    }
}
