package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.CostRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;

@Service
@Transactional(rollbackFor = Exception.class)
public class CostService {
    private final CostRepository repository;

    public CostService(CostRepository repository) {
        this.repository = repository;
    }

    private ObjectNode verifiedScope(JsonNode context) throws SQLException {
        if (!context.path("mst").isTextual() || context.path("mst").asText().isBlank() || !context.hasNonNull("uid")) {
            throw new SQLException("Thiếu ngữ cảnh đơn vị hoặc phiên đăng nhập.", "V0403");
        }
        return context.deepCopy();
    }

    public JsonNode reference(JsonNode context, JsonNode query) throws SQLException {
        ObjectNode params = verifiedScope(context);
        String wh = query.path("warehouse").asText("").strip();
        String itemId = query.path("itemId").asText("").strip();
        if (wh.isEmpty() || itemId.isEmpty()) {
            throw new IllegalArgumentException("Chọn kho và vật tư để tra giá vốn tham khảo.");
        }
        params.put("warehouse", wh).put("itemId", itemId);
        if (query.hasNonNull("account") && !query.get("account").asText().isBlank()) {
            params.put("account", query.get("account").asText().strip());
        }
        if (query.hasNonNull("date")) params.put("date", query.get("date").asText().strip());
        return repository.reference(params).required(0);
    }

    public JsonNode preview(JsonNode context, JsonNode input) throws SQLException {
        if (input == null || !input.isObject()) throw new IllegalArgumentException("Dữ liệu xem trước giá vốn không hợp lệ.");
        LocalDate from = parseDate(input.path("from").asText(""));
        LocalDate to = parseDate(input.path("to").asText(""));
        if (from == null || to == null || from.isAfter(to)) {
            throw new IllegalArgumentException("Khoảng ngày tính giá vốn không hợp lệ.");
        }
        ObjectNode params = verifiedScope(context).put("from", from.toString()).put("to", to.toString());
        int page = Math.max(1, input.path("page").asInt(1));
        int size = Math.max(1, Math.min(100, input.path("size").asInt(30)));
        params.put("page", page).put("size", size);
        if (input.has("warehouseIds") && input.get("warehouseIds").isArray()) {
            params.set("warehouseIds", input.get("warehouseIds"));
        }
        if (input.has("itemIds") && input.get("itemIds").isArray()) {
            params.set("itemIds", input.get("itemIds"));
        }
        return repository.preview(params).required(0);
    }

    public JsonNode apply(JsonNode context, JsonNode input) throws SQLException {
        if (input == null || !input.isObject()) throw new IllegalArgumentException("Dữ liệu áp dụng giá vốn không hợp lệ.");
        UUID requestId = parseUuid(input.path("requestId").asText(""));
        String sourceVersion = input.path("sourceVersion").asText("").strip();
        if (requestId == null || !input.hasNonNull("version") || sourceVersion.isEmpty()) {
            throw new IllegalArgumentException("Thiếu requestId, version hoặc sourceVersion.");
        }
        ObjectNode params = verifiedScope(context)
                .put("requestId", requestId.toString())
                .put("version", input.get("version").asInt())
                .put("sourceVersion", sourceVersion);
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

    public JsonNode closeCheck(JsonNode context) throws SQLException {
        return repository.closeCheck(verifiedScope(context)).required(0);
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return LocalDate.parse(raw.strip());
        } catch (Exception ex) {
            return null;
        }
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
