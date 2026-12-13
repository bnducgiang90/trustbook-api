package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.integration.mail.MailSender;
import org.klkt.klktaccouting.repository.commerce.QueueRepository;
import org.klkt.klktaccouting.service.commerce.QueueService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ScratchDatabaseTest
@Transactional
class QueueTests {
    @Autowired QueueRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    @Test void handlesAllDeliveryOutcomesWithoutTransport() throws Exception {
        var transport = mock(MailSender.class);
        var service = new QueueService(repository,transport);
        var range = mapper.createObjectNode().put("min",32123).put("max",32123);
        String address = UUID.randomUUID()+"@example.test";
        for (String outcome : new String[]{"sent","retry","blocked","obsolete","render","permanent","reject","bounced"}) {
            Long id = jdbc.queryForObject("""
                insert into commerce.mail_outbox(event_key,template,recipient,priority,data)
                values(?,'E03',?,32123,'{"sample":true}') returning id
                """,Long.class,UUID.randomUUID().toString(),address);
            var result = mapper.createObjectNode().put("id",id).put("outcome",outcome).put("reason","lab");
            when(transport.deliverOne(any())).thenReturn(result);
            assertTrue(service.deliver(range).asBoolean());
            String expected = switch(outcome) {
                case "sent" -> "sent";
                case "retry" -> "queued";
                case "blocked","obsolete","bounced" -> "skipped";
                default -> "failed";
            };
            assertEquals(expected,jdbc.queryForObject("select state from commerce.mail_outbox where id=?",String.class,id));
        }
        assertEquals(1,jdbc.queryForObject("select count(*) from commerce.mail_bounce where email=?",Integer.class,address));
        assertFalse(service.deliver(range).asBoolean());
        assertEquals(3,service.quota(mapper.createObjectNode().put("limit",1)).asInt());
        assertTrue(service.cleanup(mapper.createObjectNode()).asBoolean());
        verify(transport,times(8)).deliverOne(any());
    }
}
