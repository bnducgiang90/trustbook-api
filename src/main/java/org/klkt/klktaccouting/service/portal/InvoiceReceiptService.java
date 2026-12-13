package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.InvoiceReceiptRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Service
@Transactional(rollbackFor = SQLException.class)
public class InvoiceReceiptService {
    private final InvoiceReceiptRepository repository;
    private final BookAccessService access;
    private final ObjectMapper mapper;
    private final SecureRandom random = new SecureRandom();

    public InvoiceReceiptService(InvoiceReceiptRepository repository, BookAccessService access, ObjectMapper mapper) {
        this.repository = repository;
        this.access = access;
        this.mapper = mapper;
    }

    private String digest(String key) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha.digest(key.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean scoped(JsonNode context) {
        return context.path("mst").isTextual() && !context.get("mst").textValue().isBlank()
                && context.hasNonNull("uid");
    }

    private ObjectNode error(String code) {
        return mapper.createObjectNode().put("error",code);
    }

    public JsonNode list(JsonNode context) throws SQLException {
        return scoped(context) ? repository.list(context) : error("scope");
    }

    public JsonNode create(JsonNode context, JsonNode input) throws SQLException {
        String title = input.path("title").asText("");
        int days = input.path("days").asInt();
        if (invalid(title,160) || days < 1 || days > 365) return error("invalid");
        if (!scoped(context)) return error("scope");
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        ObjectNode params = context.deepCopy();
        params.put("id",UUID.randomUUID().toString()).put("title",title.strip()).put("days",days).put("digest",digest(key));
        if (repository.create(params).isEmpty()) return error("scope");
        return mapper.createObjectNode().put("key",key);
    }

    public JsonNode revoke(JsonNode context) throws SQLException {
        if (!scoped(context)) return error("scope");
        var rows = repository.revoke(context);
        return rows.isEmpty() ? error("scope") : rows;
    }

    public JsonNode receiveFromConnection(JsonNode credential, JsonNode invoice) throws SQLException {
        String key = credential.path("key").asText();
        if (!key.matches("[A-Za-z0-9_-]{43}")) return error("unauthorized");
        var rows = repository.lock(mapper.createObjectNode().put("digest",digest(key)));
        if (rows.isEmpty()) return error("unauthorized");
        String id = rows.get(0).required("id").asText();
        String mst = rows.get(0).required("mst").asText();
        var decision = access.book(mapper.createObjectNode().put("mst",mst).put("write",true));
        if (decision.has("error")) return error("scope").put("reason",decision.get("error").asText());
        var result = receive(mapper.createObjectNode().put("mst",mst).put("uid","api:"+id),invoice);
        if (result.has("error")) return result;
        int increment = result.required("created").booleanValue() ? 1 : 0;
        var counted = repository.count(mapper.createObjectNode().put("id",id).put("increment",increment));
        if (!counted.required(0).path("updated").asBoolean()) throw new SQLException("Invoice connection update failed");
        return result;
    }

    public JsonNode receive(JsonNode context, JsonNode invoice) throws SQLException {
        if (!scoped(context)) return error("scope");
        String mst = context.get("mst").asText();
        String seller = invoice.path("seller").asText("");
        String buyer = invoice.path("buyer").asText("");
        String form = invoice.path("form").asText("");
        String series = invoice.path("series").asText("");
        String number = invoice.path("number").asText("");
        String partner = invoice.path("partner").asText(null);
        String currency = invoice.path("currency").asText("");
        LocalDate date;
        BigDecimal net, tax, gross;
        try {
            date = mapper.convertValue(invoice.get("date"),LocalDate.class);
            net = mapper.convertValue(invoice.get("net"),BigDecimal.class);
            tax = mapper.convertValue(invoice.get("tax"),BigDecimal.class);
            gross = mapper.convertValue(invoice.get("gross"),BigDecimal.class);
        } catch (IllegalArgumentException e) {
            return error("invoice");
        }
        if (invalid(seller,20) || (!mst.equals(seller) && !mst.equals(buyer)) || invalid(form,20)
                || invalid(series,30) || invalid(number,30) || date == null || gross == null || invalid(currency,8)
                || buyer.length() > 20 || (partner != null && partner.length() > 300)) return error("invoice");
        var lines = invoice.hasNonNull("lines") ? invoice.get("lines") : mapper.createArrayNode();
        if (!lines.isArray() || lines.size() > 2000 || lines.toString().length() > 500000) return error("lines");
        ObjectNode params = context.deepCopy();
        params.put("seller",seller).put("buyer",buyer).put("form",form).put("series",series)
                .put("number",number).put("date",date.toString()).put("partner",partner)
                .put("net",net).put("tax",tax).put("gross",gross).put("currency",currency).set("lines",lines);
        var result = repository.receive(params);
        if (result.isEmpty()) return error("conflict");
        if (!result.get(0).path("created").isBoolean()) throw new SQLException("Invalid invoice receipt");
        return result.get(0);
    }

    private boolean invalid(String value, int max) {
        return value == null || value.isBlank() || value.length() > max;
    }
}
