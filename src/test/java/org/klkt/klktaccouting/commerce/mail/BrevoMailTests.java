package org.klkt.klktaccouting.commerce.mail;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class BrevoMailTests {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final MailTemplates.Rendered MAIL = new MailTemplates.Rendered("Mã xác thực", "",
        "<img src=\"cid:logo\" width=\"198\"><p>Mã 123456</p><img src=\"cid:qr\" width=\"200\" height=\"200\" alt=\"QR\" style=\"display:block;\">",
        "Mã 123456");

    private static BrevoMail brevo(String transport, String key, String url) {
        return new BrevoMail(JSON, transport, key, url, "", "https://uat.example.test/");
    }

    @Test void transportSwitch() {
        assertFalse(brevo("smtp", "k", "http://x").enabled());
        assertTrue(brevo("Brevo", "", "http://x").enabled());
        assertFalse(brevo("brevo", " ", "http://x").ready());
        assertTrue(brevo("brevo", "k", "http://x").ready());
        assertThrows(IllegalArgumentException.class, () -> brevo("ses", "k", "http://x"));
    }

    /** Brevo resolves no cid: images: the logo comes from the site and the QR code becomes an attachment. */
    @Test void payloadReplacesInlineImages() {
        var withQr = brevo("brevo", "k", "http://x").payload("kh@example.test", "tb@example.test", "TrustBook Cloud", "hotro@example.test", MAIL, new byte[]{1, 2});
        String html = (String) withQr.get("htmlContent");
        assertTrue(html.contains("src=\"https://uat.example.test/brand/mail-logo.png\""));
        assertFalse(html.contains("cid:"));
        assertTrue(html.contains(BrevoMail.QR_FILE));
        assertEquals(List.of(Map.of("name", BrevoMail.QR_FILE, "content", "AQI=")), withQr.get("attachment"));
        assertEquals(Map.of("email", "hotro@example.test"), withQr.get("replyTo"));
        assertEquals(Map.of("name", "TrustBook Cloud", "email", "tb@example.test"), withQr.get("sender"));

        var plain = brevo("brevo", "k", "http://x").payload("kh@example.test", "tb@example.test", "TrustBook Cloud", "", MAIL, null);
        assertFalse(((String) plain.get("htmlContent")).contains("cid:"));
        assertFalse(plain.containsKey("attachment"));
        assertFalse(plain.containsKey("replyTo"));
    }

    /** Spec P1: the PDF of a service invoice travels next to the QR code. */
    @Test void payloadCarriesTheInvoicePdf() {
        var pdf = new MailTemplates.Attachment("hoa-don.pdf", "application/pdf", new byte[]{'%', 'P', 'D', 'F', '-'});
        var out = brevo("brevo", "k", "http://x").payload("kh@example.test", "tb@example.test", "TrustBook Cloud", "", MAIL, null, pdf);
        assertEquals(List.of(Map.of("name", "hoa-don.pdf", "content", "JVBERi0=")), out.get("attachment"));
    }

    @Test void sendsAndReadsAnswers() throws Exception {
        var answer = new AtomicReference<>(new Object[]{201, "{\"messageId\":\"<abc@brevo>\"}"});
        var key = new AtomicReference<String>();
        var body = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v3/smtp/email", exchange -> {
            key.set(exchange.getRequestHeaders().getFirst("api-key"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = ((String) answer.get()[1]).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders((Integer) answer.get()[0], out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        try {
            var mail = brevo("brevo", "test-key", "http://127.0.0.1:" + server.getAddress().getPort() + "/v3/smtp/email");
            assertEquals("<abc@brevo>", mail.send("kh@example.test", "tb@example.test", "TrustBook Cloud", "", MAIL, null));
            assertEquals("test-key", key.get());
            assertEquals("kh@example.test", ((List<Map<String, Object>>) JSON.readValue(body.get(), Map.class).get("to")).get(0).get("email"));

            answer.set(new Object[]{401, "{\"code\":\"unauthorized\",\"message\":\"Key not found\"}"});
            var unauthorized = assertThrows(BrevoMail.Failure.class, () -> mail.send("kh@example.test", "tb@example.test", "T", "", MAIL, null));
            assertEquals("Brevo HTTP 401: unauthorized Key not found", unauthorized.getMessage());
            assertFalse(unauthorized.permanent());

            answer.set(new Object[]{400, "{\"code\":\"invalid_parameter\",\"message\":\"email is not valid\"}"});
            assertTrue(assertThrows(BrevoMail.Failure.class, () -> mail.send("x", "tb@example.test", "T", "", MAIL, null)).permanent());
        } finally {
            server.stop(0);
        }
        var down = brevo("brevo", "k", "http://127.0.0.1:1/v3/smtp/email");
        var failure = assertThrows(BrevoMail.Failure.class, () -> down.send("kh@example.test", "tb@example.test", "T", "", MAIL, null));
        assertEquals(0, failure.status());
    }

    /** With brevo the queue needs the key and the sender, and no SMTP server. */
    @Test void queueReadyWithBrevoKey() {
        var none = new org.springframework.beans.factory.support.StaticListableBeanFactory()
            .<org.springframework.mail.javamail.JavaMailSender>getBeanProvider(org.springframework.mail.javamail.JavaMailSender.class);
        java.util.function.BiFunction<String, BrevoMail, MailSender> sender = (from, b) -> new MailSender(
            new org.springframework.jdbc.datasource.DriverManagerDataSource(), none, null, null, null,
            new org.springframework.jdbc.datasource.DataSourceTransactionManager(), from, "TrustBook Cloud", "", 500, "", "", b);
        assertTrue(sender.apply("tb@example.test", brevo("brevo", "k", "http://x")).configured());
        assertFalse(sender.apply("tb@example.test", brevo("brevo", "", "http://x")).configured());
        assertFalse(sender.apply("", brevo("brevo", "k", "http://x")).configured());
        assertFalse(sender.apply("tb@example.test", brevo("smtp", "k", "http://x")).configured());
    }

    /** The outbox names the deepest cause, so a blocked SMTP port reads as ConnectException. */
    @Test void rootCauseIsNamed() {
        var blocked = new MailSendException("Mail server connection failed",
            new jakarta.mail.MessagingException("Couldn't connect", new java.net.ConnectException("timed out")));
        assertEquals("ConnectException", MailSender.rootName(blocked));
        assertEquals("MailSendException", MailSender.rootName(new MailSendException("down")));
    }
}
