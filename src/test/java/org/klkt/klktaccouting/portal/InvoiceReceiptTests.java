package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import java.sql.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ScratchDatabaseTest
@AutoConfigureMockMvc
class InvoiceReceiptTests {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private final String mst = "test" + UUID.randomUUID().toString().substring(0, 8);
    private final UUID id = UUID.randomUUID();
    private Connection observer;
    private String token;

    @BeforeEach void openConnection() throws Exception {
        observer = DriverManager.getConnection(System.getenv("TB_TEST_JDBC_URL"),
                System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        token = Base64.getUrlEncoder().withoutPadding().encodeToString(key);
        try (var insert = observer.prepareStatement("""
                insert into portal_v2.invoice_connection(id,mst,title,digest,owner_id,expires_at)
                values(?,?,'test',encode(sha256(convert_to(?,'UTF8')),'hex'),'tester',now()+interval '1 day')
                """)) {
            insert.setObject(1, id);
            insert.setString(2, mst);
            insert.setString(3, token);
            insert.executeUpdate();
        }
    }

    @AfterEach void removeFixture() throws Exception {
        try (var connection = observer; var invoices = connection.prepareStatement("delete from portal_v2.invoice_inbox where mst=?");
             var source = connection.prepareStatement("delete from portal_v2.invoice_connection where id=?")) {
            invoices.setString(1, mst);
            invoices.executeUpdate();
            source.setObject(1, id);
            source.executeUpdate();
        }
    }

    private boolean receive() throws Exception {
        String body = postInvoice(200);
        return json.readTree(body).required("created").booleanValue();
    }

    private String postInvoice(int expectedStatus) throws Exception {
        var invoice = Map.of("seller", mst, "form", "1", "series", "TEST", "number", "1",
                "date", "2026-01-15", "gross", 100, "currency", "VND");
        return mvc.perform(post("/api/integrations/invoices").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(json.writeValueAsBytes(invoice)))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
    }

    private void assertState(long expectedCount, boolean timestampPresent, int expectedInvoices) throws SQLException {
        try (var query = observer.prepareStatement("""
                select received,last_received,(select count(*) from portal_v2.invoice_inbox i where i.mst=c.mst)
                from portal_v2.invoice_connection c where id=?
                """)) {
            query.setObject(1, id);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(expectedCount, rows.getLong(1));
                assertEquals(timestampPresent, rows.getTimestamp(2) != null);
                assertEquals(expectedInvoices, rows.getInt(3));
            }
        }
    }

    @Test void concurrentDeliveryAndRetryCountOnce() throws Exception {
        var workers = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        Callable<Boolean> delivery = () -> { start.await(10, TimeUnit.SECONDS); return receive(); };
        try {
            var first = workers.submit(delivery);
            var second = workers.submit(delivery);
            assertNotEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        } finally {
            workers.shutdownNow();
        }
        assertFalse(receive());
        assertState(1, true, 1);
    }

    @Test void revokedConnectionCannotReceive() throws Exception {
        try (var update = observer.prepareStatement("update portal_v2.invoice_connection set revoked=true where id=?")) {
            update.setObject(1, id);
            update.executeUpdate();
        }
        postInvoice(401);
        assertState(0, false, 0);
    }

    @Test void counterFailureRollsBackInvoiceAndAllowsRetry() throws Exception {
        setCounter(Long.MAX_VALUE);
        postInvoice(500);
        assertState(Long.MAX_VALUE, false, 0);
        setCounter(0);
        assertTrue(receive());
        assertState(1, true, 1);
    }

    private void setCounter(long count) throws SQLException {
        try (var update = observer.prepareStatement("update portal_v2.invoice_connection set received=? where id=?")) {
            update.setLong(1, count);
            update.setObject(2, id);
            update.executeUpdate();
        }
    }
}
