package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.service.commerce.SettlementService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigInteger;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
class SettlementConcurrencyTests {
    @Autowired SettlementService settlements;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.PlatformTransactionManager manager;
    @Autowired org.klkt.klktaccouting.service.commerce.ProvisioningService provisioning;

    @Test void activationCallbackRunsOnlyAfterCommit() {
        var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
        var completed=new java.util.concurrent.atomic.AtomicInteger();
        var input=mapper.createObjectNode().put("source","lab-race").put("reference",UUID.randomUUID().toString());
        Runnable callback=()->{
            assertTrue(provisioning.afterReceipt(input).isNull());
            completed.incrementAndGet();
        };
        tx.executeWithoutResult(status->{
            org.klkt.klktaccouting.core.transaction.AfterCommit.run(callback);
            status.setRollbackOnly();
        });
        assertEquals(0,completed.get());
        tx.executeWithoutResult(status->{
            org.klkt.klktaccouting.core.transaction.AfterCommit.run(callback);
            assertEquals(0,completed.get());
        });
        assertEquals(1,completed.get());
    }

    @Test void simultaneousDeliveryAndLostResponseHaveOneReceipt() throws Exception {
        String reference=UUID.randomUUID().toString();
        var input=mapper.createObjectNode().put("source","lab-race").put("reference",reference)
                .put("memo","lab").put("amount","9007199254740993").put("sourceAt","2026-11-01T00:00:00Z");
        var barrier=new CyclicBarrier(2);
        var pool=Executors.newFixedThreadPool(2);
        Callable<String> worker=()->{
            barrier.await(10,TimeUnit.SECONDS);
            return settlements.receive(input.deepCopy()).required("state").asText();
        };
        try {
            var first=pool.submit(worker);
            var second=pool.submit(worker);
            assertEquals("review",first.get(20,TimeUnit.SECONDS));
            assertEquals("review",second.get(20,TimeUnit.SECONDS));
            assertEquals("review",settlements.receive(input).required("state").asText());
            assertThrows(CommerceProblem.class,()->settlements.receive(input.deepCopy().put("amount",9007199254740992L)));
            assertEquals(9007199254740993L,jdbc.queryForObject(
                    "select amount from commerce.receipt where source='lab-race' and reference=?",Long.class,reference));
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(10,TimeUnit.SECONDS);
            jdbc.update("delete from commerce.receipt where source='lab-race' and reference=?",reference);
        }
    }

    @Test void invalidValuesDoNotCreateAReceipt() {
        var input=mapper.createObjectNode().put("source","lab-race").put("reference",UUID.randomUUID().toString())
                .put("memo","lab").put("sourceAt","2026-11-01T00:00:00Z");
        try {
            assertThrows(CommerceProblem.class,()->settlements.receive(input));
            assertThrows(CommerceProblem.class,()->settlements.receive(input.put("amount",true)));
            assertThrows(CommerceProblem.class,()->settlements.receive(input.put("amount",BigInteger.ONE.shiftLeft(64).add(BigInteger.ONE))));
            assertThrows(CommerceProblem.class,()->settlements.receive(input.put("amount",10).put("sourceAt","2026-02-30")));
            assertEquals(0,jdbc.queryForObject("select count(*) from commerce.receipt where source='lab-race' and reference=?",
                    Integer.class,input.get("reference").asText()));
        } finally {
            jdbc.update("delete from commerce.receipt where source='lab-race' and reference=?",input.get("reference").asText());
        }
    }
}
