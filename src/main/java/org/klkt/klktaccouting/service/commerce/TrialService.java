package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.commerce.TrialRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional(rollbackFor = Exception.class)
public class TrialService {
    private final TrialRepository repository;
    private final ObjectMapper mapper;

    public TrialService(TrialRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    public JsonNode status(JsonNode context) throws SQLException {
        return repository.status(context).required(0).required("info");
    }

    public JsonNode extend(JsonNode context, JsonNode input) throws SQLException {
        if (input == null || !input.isObject()) throw new SQLException("Yêu cầu không hợp lệ.", "V0400");
        UUID reqId = parseUuid(input.path("requestId").asText(""));
        if (reqId == null || !input.hasNonNull("version")) {
            throw new SQLException("Thiếu requestId hoặc version hợp lệ.", "V0400");
        }
        ObjectNode params = context.deepCopy();
        params.put("requestId", reqId.toString()).put("version", input.get("version").asInt());
        return repository.extend(params).required(0);
    }

    public JsonNode opsListExtensions(JsonNode context) throws SQLException {
        JsonNode rows = repository.opsListExtensions(context);
        ObjectNode out = mapper.createObjectNode();
        out.set("items", rows.isArray() ? rows : mapper.createArrayNode());
        return out;
    }

    public JsonNode opsDecideExtension(JsonNode context, JsonNode input) throws SQLException {
        if (input == null || !input.isObject()) throw new SQLException("Yêu cầu không hợp lệ.", "V0400");
        UUID reqId = parseUuid(input.path("requestId").asText(""));
        String decision = input.path("decision").asText("").strip().toLowerCase();
        String reason = input.path("reason").asText("").strip();
        if (reqId == null || !input.hasNonNull("version") || !Set.of("approve", "reject").contains(decision)
                || reason.isEmpty() || reason.length() > 500) {
            throw new SQLException("Kiểm tra decision (approve/reject), reason (1–500 ký tự), version và requestId.", "V0400");
        }
        ObjectNode params = context.deepCopy();
        params.put("requestId", reqId.toString())
                .put("version", input.get("version").asInt())
                .put("decision", decision)
                .put("reason", reason);
        return repository.opsDecideExtension(params).required(0);
    }

    public JsonNode changePlan(JsonNode context, JsonNode input) throws SQLException {
        if (input == null || !input.isObject()) throw new SQLException("Yêu cầu không hợp lệ.", "V0400");
        UUID reqId = parseUuid(input.path("requestId").asText(""));
        String plan = input.path("plan").asText("").strip();
        if (reqId == null || !input.hasNonNull("version") || !Set.of("Mini", "Basic", "Pro", "Partner").contains(plan)) {
            throw new SQLException("Kiểm tra plan, version và requestId.", "V0400");
        }
        ObjectNode params = context.deepCopy();
        params.put("requestId", reqId.toString())
                .put("version", input.get("version").asInt())
                .put("plan", plan);
        return repository.changePlan(params).required(0);
    }

    public JsonNode progress(JsonNode context) throws SQLException {
        return repository.progress(context).required(0);
    }

    public JsonNode sample(JsonNode context, JsonNode input) throws SQLException {
        ObjectNode params = context.deepCopy();
        if (input != null && input.hasNonNull("requestId")) {
            UUID reqId = parseUuid(input.path("requestId").asText(""));
            if (reqId == null) throw new SQLException("Mã yêu cầu không hợp lệ.", "V0400");
            params.put("requestId", reqId.toString());
        }
        return repository.sample(params).required(0);
    }

    public JsonNode resolveSample(JsonNode context) throws SQLException {
        UUID token = parseUuid(context.path("token").asText(""));
        if (token == null || !context.hasNonNull("uid")) return mapper.createArrayNode();
        ObjectNode params = mapper.createObjectNode()
                .put("token", token.toString())
                .put("uid", context.get("uid").asText());
        return repository.resolveSample(params);
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.strip());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
