package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.RenumberRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional(rollbackFor = Exception.class)
public class RenumberService {
    private static final Set<String> MODES = Set.of("number", "book", "both");
    private final RenumberRepository repository;
    private final ObjectMapper mapper;

    public RenumberService(RenumberRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    private ObjectNode verifiedScope(JsonNode context) throws SQLException {
        if (!context.path("mst").isTextual() || context.path("mst").asText().isBlank() || !context.hasNonNull("uid")) {
            throw new SQLException("Thiếu ngữ cảnh đơn vị hoặc phiên đăng nhập.", "V0403");
        }
        return context.deepCopy();
    }

    public JsonNode list(JsonNode context, JsonNode query) throws SQLException {
        ObjectNode params = verifiedScope(context);
        int page = Math.max(1, query.path("page").asInt(1));
        int size = Math.max(1, Math.min(100, query.path("size").asInt(30)));
        params.put("page", page).put("size", size);
        if (query.hasNonNull("year")) params.put("year", query.get("year").asInt());
        if (query.hasNonNull("state") && !query.get("state").asText().isBlank()) {
            params.put("state", query.get("state").asText().strip().toLowerCase());
        }
        JsonNode rows = repository.list(params);
        long total = rows.isEmpty() ? 0L : rows.get(0).path("total").asLong(rows.size());
        ObjectNode out = mapper.createObjectNode().put("total", total).put("page", page).put("size", size);
        var items = out.putArray("items");
        for (JsonNode row : rows) {
            ObjectNode item = row.deepCopy();
            item.remove("total");
            items.add(item);
        }
        return out;
    }

    public JsonNode preview(JsonNode context, JsonNode input) throws SQLException {
        if (input == null || !input.isObject()) throw new IllegalArgumentException("Dữ liệu xem trước đánh số không hợp lệ.");
        int year = input.path("year").asInt(0);
        int fromMonth = input.path("fromMonth").asInt(0);
        int toMonth = input.path("toMonth").asInt(0);
        String mode = input.path("mode").asText("").strip().toLowerCase();
        String reason = input.path("reason").asText("").strip();
        if (year < 1900 || year > 2200 || fromMonth < 1 || toMonth > 12 || fromMonth > toMonth
                || !MODES.contains(mode) || reason.isEmpty() || reason.length() > 500) {
            throw new IllegalArgumentException("Kiểm tra năm, khoảng tháng mở, chế độ và lý do (1–500 ký tự).");
        }
        int page = Math.max(1, input.path("page").asInt(1));
        int size = Math.max(1, Math.min(100, input.path("size").asInt(30)));
        ObjectNode params = verifiedScope(context)
                .put("year", year).put("fromMonth", fromMonth).put("toMonth", toMonth)
                .put("mode", mode).put("reason", reason).put("page", page).put("size", size);
        if (input.has("codes") && input.get("codes").isArray()) params.set("codes", input.get("codes"));
        if (input.hasNonNull("restoreOfRunId")) params.put("restoreOfRunId", input.get("restoreOfRunId").asText().strip());
        return repository.preview(params).required(0);
    }

    public JsonNode submit(JsonNode context, JsonNode input) throws SQLException {
        ObjectNode params = requireTransitionFields(context, input);
        String reason = input.path("reason").asText("").strip();
        if (reason.isEmpty() || reason.length() > 500) throw new IllegalArgumentException("Thiếu lý do khớp bản xem trước.");
        params.put("reason", reason);
        return repository.submit(params).required(0);
    }

    public JsonNode decide(JsonNode context, JsonNode input) throws SQLException {
        ObjectNode params = requireTransitionFields(context, input);
        String decision = input.path("decision").asText("").strip().toLowerCase();
        String note = input.path("decisionNote").asText("").strip();
        if (!Set.of("approve", "reject").contains(decision)) {
            throw new IllegalArgumentException("Quyết định phải là approve hoặc reject.");
        }
        if ("reject".equals(decision) && (note.isEmpty() || note.length() > 500)) {
            throw new IllegalArgumentException("Ghi chú từ chối phải từ 1 đến 500 ký tự.");
        }
        params.put("decision", decision).put("decisionNote", note);
        return repository.decide(params).required(0);
    }

    public JsonNode apply(JsonNode context, JsonNode input) throws SQLException {
        ObjectNode params = requireTransitionFields(context, input);
        if (input.hasNonNull("reason")) params.put("reason", input.get("reason").asText("").strip());
        return repository.apply(params).required(0);
    }

    public JsonNode read(JsonNode context) throws SQLException {
        ObjectNode params = verifiedScope(context);
        int page = Math.max(1, params.path("page").asInt(1));
        int size = Math.max(1, Math.min(100, params.path("size").asInt(30)));
        params.put("page", page).put("size", size);
        return repository.read(params).required(0);
    }

    private ObjectNode requireTransitionFields(JsonNode context, JsonNode input) throws SQLException {
        if (input == null || !input.isObject()) throw new IllegalArgumentException("Yêu cầu không hợp lệ.");
        UUID reqId = parseUuid(input.path("requestId").asText(""));
        String sourceVersion = input.path("sourceVersion").asText("").strip();
        if (reqId == null || !input.hasNonNull("version") || sourceVersion.isEmpty()) {
            throw new IllegalArgumentException("Thiếu requestId, version hoặc sourceVersion.");
        }
        return verifiedScope(context)
                .put("requestId", reqId.toString())
                .put("version", input.get("version").asInt())
                .put("sourceVersion", sourceVersion);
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
