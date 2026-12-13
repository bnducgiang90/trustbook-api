package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.service.commerce.MailDataService;
import org.klkt.klktaccouting.web.security.RateLimit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
class MailDataTests {
    @Autowired MailDataService service;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired RateLimit rates;

    @Test @Transactional void queuedOnlyOnceAndNeverForBounces() {
        var params = mapper.createObjectNode().put("key", UUID.randomUUID().toString())
                .put("template","E03").put("recipient","lab@example.test").put("priority",5);
        params.putObject("data").put("sample",true);
        assertTrue(service.enqueue(params).asBoolean());
        assertFalse(service.enqueue(params).asBoolean());
        jdbc.update("insert into commerce.mail_bounce(email,reason) values(?,?)", "bounce-lab@example.test","test");
        params.put("key",UUID.randomUUID().toString()).put("recipient","bounce-lab@example.test");
        assertFalse(service.enqueue(params).asBoolean());
    }

    @Test @Transactional void resolvesEveryTemplateQueryAgainstSchema() {
        for (String source : ("recipient order claim entry ready receipt books rejection unit invoice workspace invite "
                + "quote organization request applicant claimed").split(" ")) {
            var params = mapper.createObjectNode().put("source",source).put("key",UUID.randomUUID().toString());
            assertTrue(service.lookup(params).isEmpty(),source);
        }
    }

    @Test void serializesLastSlot() throws Exception {
        String key = UUID.randomUUID().toString();
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        java.util.concurrent.Callable<Integer> worker = () -> {
            ready.countDown();
            assertTrue(ready.await(5,TimeUnit.SECONDS));
            try {
                rates.hit("lab", key, 1, java.time.Duration.ofHours(1), "limit");
                return 200;
            } catch (ResponseStatusException e) {
                return e.getStatusCode().value();
            }
        };
        try {
            var first = pool.submit(worker);
            var second = pool.submit(worker);
            assertEquals(java.util.Set.of(200,429), java.util.Set.of(
                    first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS)));
            assertEquals(1,jdbc.queryForObject("select count(*) from commerce.rate_event where kind='lab' and key=?",Integer.class,key));
        } finally {
            pool.shutdownNow();
            jdbc.update("delete from commerce.rate_event where kind='lab' and key=?",key);
        }
    }

    @Autowired org.klkt.klktaccouting.service.commerce.OperationsMailService operations;

    @Test @Transactional void previewQueueAndAuditAreConsistent() throws Exception {
        var scope=mapper.createObjectNode().put("uid","ops-mail-lab").put("order",UUID.randomUUID().toString());
        var input=mapper.createObjectNode().put("template","E03").put("to","Ops-Mail@example.test");
        assertFalse(operations.list(scope).isEmpty());
        assertTrue(operations.preview(scope,input).hasNonNull("subject"));
        assertTrue(operations.history(scope).isEmpty());
        int before=operations.status(scope).required("queued").asInt();
        assertEquals(1,operations.test(scope,input).required("count").asInt());
        assertEquals(before+1,operations.status(scope).required("queued").asInt());
        assertEquals(1,jdbc.queryForObject("select count(*) from commerce.ops_log where actor='ops-mail-lab' and action='mail.test' and ref='E03'",Integer.class));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class,()->operations.resend(scope,input.put("template","E05")));
    }
}
