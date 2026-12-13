package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.PortalActionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.UUID;

@Service
@Transactional(rollbackFor = Exception.class)
public class PortalActionService {
    private final PortalActionRepository repository;
    private final ObjectMapper mapper;
    private final int exportDays;

    public PortalActionService(PortalActionRepository repository, ObjectMapper mapper,
                               @Value("${TRUSTBOOK_EXPORT_DAYS:30}") int exportDays) {
        if (exportDays < 0) throw new IllegalArgumentException("TRUSTBOOK_EXPORT_DAYS must be non-negative");
        this.exportDays = exportDays;
        this.repository = repository;
        this.mapper = mapper;
    }

    private boolean allowed(JsonNode context) {
        return context.path("mst").isTextual() && !context.get("mst").textValue().isBlank()
                && context.hasNonNull("uid");
    }

    private ObjectNode error(String code) {
        return mapper.createObjectNode().put("error",code);
    }

    private JsonNode first(JsonNode rows) {
        return rows.isEmpty() ? error("missing") : rows.get(0);
    }

    public JsonNode units(JsonNode context) throws SQLException {
        // Discovery intentionally uses the home MST even when working in a delegated unit.
        ObjectNode params = context.deepCopy();
        params.put("exportDays", exportDays);
        return repository.units(params);
    }

    public JsonNode people(JsonNode context) throws SQLException {
        return allowed(context) ? repository.people(context) : error("scope");
    }

    public JsonNode periods(JsonNode context) throws SQLException {
        int year = context.path("year").asInt();
        if (year < 1900 || year > 2200) return error("invalid");
        return allowed(context) ? repository.periods(context) : error("scope");
    }

    public JsonNode draft(JsonNode context, JsonNode key) throws SQLException {
        if (!allowed(context)) return error("scope");
        ObjectNode params = context.deepCopy();
        StringBuilder identity = new StringBuilder(context.path("mst").asText())
                .append((char)0).append(context.path("uid").asText());
        for (String name : new String[]{"seller","series","form","number"}) {
            String value = key.path(name).asText("");
            int max = name.equals("seller") || name.equals("form") ? 20 : 30;
            if (value.isBlank() || value.length() > max) return error("invalid");
            params.put(name,value);
            identity.append((char)0).append(value);
        }
        UUID id = UUID.nameUUIDFromBytes(identity.toString().getBytes(StandardCharsets.UTF_8));
        return first(repository.draft(params.put("id",id.toString())));
    }

    public JsonNode share(JsonNode context, JsonNode input) throws SQLException {
        if (!allowed(context)) return error("scope");
        LocalDate today = LocalDate.now();
        ObjectNode params = context.deepCopy();
        try {
            LocalDate expiry = LocalDate.parse(input.path("validUntil").asText());
            if (expiry.isBefore(today) || expiry.isAfter(today.plusDays(90))) return error("invalid");
            params.put("reportId",UUID.fromString(input.path("reportId").asText()).toString());
            params.put("validUntil",expiry.toString());
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            return error("invalid");
        }
        params.put("email",input.path("recipientEmail").asText("").strip().toLowerCase(Locale.ROOT));
        params.put("id",UUID.randomUUID().toString());
        return first(repository.share(params));
    }

    public JsonNode mine(JsonNode context) throws SQLException {
        return allowed(context) ? repository.mine(context) : error("scope");
    }

    public JsonNode shared(JsonNode context) throws SQLException {
        return allowed(context) ? first(repository.shared(context)) : error("scope");
    }

    public JsonNode revoke(JsonNode context) throws SQLException {
        return allowed(context) ? repository.revoke(context) : error("scope");
    }
}
