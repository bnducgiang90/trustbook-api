package org.klkt.klktaccouting.integration.mail;

import com.fasterxml.jackson.databind.JsonNode;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Sends mail through the Brevo transactional API over HTTPS (port 443), for hosts that block outbound SMTP such as
 * Render free web services. Chosen with trustbook.mail.transport=brevo; the default "smtp" keeps JavaMailSender.
 * Brevo does not resolve cid: images, so the logo points at the public copy under /brand and the transfer QR code
 * travels as an ordinary attachment.
 */
@Component
public class BrevoMail {
    static final String QR_FILE = "ma-qr-chuyen-khoan.png";
    private static final Pattern QR_IMAGE = Pattern.compile("<img src=\"cid:qr\"[^>]*>");
    private static final String QR_NOTE = "<span style=\"display:block;width:200px;font-size:13px;line-height:1.5;color:#3D4659;\">"
        + "Mã QR nằm trong tệp đính kèm " + QR_FILE + ".</span>";

    private final ObjectMapper json;
    private final String transport, key, url, logoUrl;
    private final HttpClient http;

    public BrevoMail(ObjectMapper json,
                     @Value("${trustbook.mail.transport:smtp}") String transport,
                     @Value("${trustbook.mail.brevo.api-key:}") String key,
                     @Value("${trustbook.mail.brevo.url:https://api.brevo.com/v3/smtp/email}") String url,
                     @Value("${trustbook.mail.logo-url:}") String logoUrl,
                     @Value("${KLKT_V2_WEB_ORIGIN:http://localhost:9528}") String origin) {
        this.json = json;
        this.transport = transport == null ? "smtp" : transport.strip().toLowerCase(Locale.ROOT);
        if (!this.transport.equals("smtp") && !this.transport.equals("brevo")) {
            throw new IllegalArgumentException("trustbook.mail.transport must be smtp or brevo");
        }
        this.key = key == null ? "" : key.strip();
        this.url = url;
        String base = origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
        this.logoUrl = logoUrl == null || logoUrl.isBlank() ? base + "/brand/mail-logo.png" : logoUrl;
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    /** trustbook.mail.transport=brevo. */
    public boolean enabled() { return transport.equals("brevo"); }

    /** Brevo is chosen and has an API key. */
    public boolean ready() { return enabled() && !key.isEmpty(); }

    /** Sends one mail and returns Brevo's message id. */
    public String send(String to, String from, String fromName, String replyTo, JsonNode rendered, byte[] qr)
            throws Failure {
        return send(to, from, fromName, replyTo, rendered, qr, null);
    }

    public String send(String to, String from, String fromName, String replyTo, JsonNode rendered, byte[] qr,
                       JsonNode file) throws Failure {
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("api-key", key)
                .header("accept", "application/json")
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload(to, from, fromName, replyTo, rendered, qr, file)), StandardCharsets.UTF_8))
                .build();
        } catch (IOException e) {
            throw new Failure(0, "payload " + e.getClass().getSimpleName());
        }
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new Failure(0, e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure(0, "interrupted");
        }
        if (response.statusCode() / 100 == 2) {
            try {
                Object id = json.readValue(response.body(), Map.class).get("messageId");
                return id == null ? null : id.toString();
            } catch (IOException e) {
                return null;
            }
        }
        throw new Failure(response.statusCode(), errorText(response.body()));
    }

    Map<String, Object> payload(String to, String from, String fromName, String replyTo, JsonNode rendered, byte[] qr) {
        return payload(to, from, fromName, replyTo, rendered, qr, null);
    }

    Map<String, Object> payload(String to, String from, String fromName, String replyTo, JsonNode rendered, byte[] qr,
                                JsonNode file) {
        var body = new LinkedHashMap<String, Object>();
        body.put("sender", Map.of("name", fromName, "email", from));
        body.put("to", List.of(Map.of("email", to)));
        if (replyTo != null && !replyTo.isBlank()) body.put("replyTo", Map.of("email", replyTo));
        body.put("subject", rendered.required("subject").asText());
        body.put("htmlContent", html(rendered.required("html").asText(), qr != null));
        body.put("textContent", rendered.required("text").asText());
        var files = new ArrayList<Map<String, Object>>();
        if (qr != null) files.add(Map.of("name", QR_FILE, "content", Base64.getEncoder().encodeToString(qr)));
        if (file != null) files.add(Map.of("name", file.required("name").asText(), "content", Base64.getEncoder().encodeToString(MailTemplates.bytes(file))));
        if (!files.isEmpty()) body.put("attachment", files);
        return body;
    }

    String html(String html, boolean withQr) {
        String out = html.replace("cid:logo", logoUrl);
        return QR_IMAGE.matcher(out).replaceAll(withQr ? QR_NOTE : "");
    }

    /** Brevo answers {"code":"...","message":"..."}; the message never contains the key. */
    private String errorText(String body) {
        try {
            var map = json.readValue(body, Map.class);
            String text = Objects.toString(map.get("code"), "") + " " + Objects.toString(map.get("message"), "");
            return text.strip().length() > 160 ? text.strip().substring(0, 160) : text.strip();
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /** A Brevo answer other than 2xx; status 0 when no answer arrived. */
    public static final class Failure extends Exception {
        private final int status;

        Failure(int status, String detail) {
            super("Brevo" + (status > 0 ? " HTTP " + status : "") + (detail == null || detail.isBlank() ? "" : ": " + detail));
            this.status = status;
        }

        public int status() { return status; }

        /** The request itself is wrong (bad address or content): sending it again gives the same answer. */
        public boolean permanent() { return status == 400; }
    }
}
