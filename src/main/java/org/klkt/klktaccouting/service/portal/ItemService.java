package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.ItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;

@Service
@Transactional(rollbackFor = Exception.class)
public class ItemService {
    private final ItemRepository repository;
    private final ObjectMapper mapper;

    public ItemService(ItemRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    private ObjectNode verifiedScope(JsonNode context) throws SQLException {
        if (!context.path("mst").isTextual() || context.path("mst").asText().isBlank() || !context.hasNonNull("uid")) {
            throw new SQLException("Thiếu ngữ cảnh đơn vị hoặc phiên đăng nhập.", "V0403");
        }
        return context.deepCopy();
    }

    public JsonNode search(JsonNode context, JsonNode query) throws SQLException {
        ObjectNode params = verifiedScope(context);
        int page = Math.max(1, query.path("page").asInt(1));
        int size = Math.max(1, Math.min(100, query.path("size").asInt(30)));
        params.put("page", page).put("size", size);
        if (query.hasNonNull("warehouse")) params.put("warehouse", query.get("warehouse").asText());
        if (query.hasNonNull("date")) params.put("date", query.get("date").asText());
        if (query.hasNonNull("q")) params.put("q", query.get("q").asText());
        JsonNode rows = repository.search(params);
        JsonNode groups = repository.groups(params);
        long total = rows.isEmpty() ? 0L : rows.get(0).path("total").asLong(rows.size());
        ObjectNode result = mapper.createObjectNode().put("total", total).put("page", page).put("size", size);
        var items = result.putArray("items");
        for (JsonNode row : rows) {
            ObjectNode item = row.deepCopy();
            item.remove("total");
            items.add(item);
        }
        result.set("groups", groups.isArray() ? groups : mapper.createArrayNode());
        return result;
    }

    public JsonNode create(JsonNode context, JsonNode input) throws SQLException {
        if (input == null || !input.isObject()) throw new IllegalArgumentException("Dữ liệu vật tư không hợp lệ.");
        String code = input.path("code").asText("").strip();
        String name = input.path("name").asText("").strip();
        String groupId = input.path("groupId").asText("").strip();
        String uom = input.path("uom").asText("").strip();
        UUID requestId = parseUuid(input.path("requestId").asText(""));
        JsonNode accounts = input.path("accounts");
        if (code.isEmpty() || code.length() > 50 || name.isEmpty() || name.length() > 200
                || groupId.isEmpty() || uom.isEmpty() || uom.length() > 50
                || requestId == null || !accounts.isArray() || accounts.isEmpty()) {
            throw new IllegalArgumentException("Nhập đầy đủ mã, tên, nhóm, đơn vị tính, tài khoản và mã yêu cầu hợp lệ.");
        }
        ObjectNode params = verifiedScope(context)
                .put("code", code).put("name", name).put("groupId", groupId)
                .put("uom", uom).put("requestId", requestId.toString());
        params.set("accounts", accounts);
        return repository.create(params).required(0);
    }

    public JsonNode saveOpening(JsonNode context, JsonNode input) throws SQLException {
        if (input == null || !input.isObject()) throw new IllegalArgumentException("Dữ liệu tồn đầu kỳ không hợp lệ.");
        JsonNode balances = input.path("balances");
        if (!balances.isArray() || balances.isEmpty()) {
            throw new IllegalArgumentException("Danh sách tồn đầu kỳ theo tài khoản không được rỗng.");
        }
        for (JsonNode b : balances) {
            if (!b.isObject() || b.path("account").asText("").isBlank()) {
                throw new IllegalArgumentException("Thiếu tài khoản kho trong số dư tồn đầu.");
            }
            BigDecimal qty = parseNonNegative(b.get("qty"));
            BigDecimal amount = parseNonNegative(b.get("amount"));
            if (qty == null || amount == null) {
                throw new IllegalArgumentException("Số lượng và giá trị tồn đầu phải là số không âm.");
            }
        }
        ObjectNode params = verifiedScope(context);
        // QA-17 (AGENTS.md): ALWAYS use year from server-verified session context; never allow client JSON to override year!
        int year = params.hasNonNull("year") && params.path("year").asInt(0) > 0
                ? params.path("year").asInt()
                : LocalDate.now().getYear();
        params.put("year", year);
        if (input.hasNonNull("version")) params.put("version", input.get("version").asInt());
        if (input.hasNonNull("requestId")) params.put("requestId", input.get("requestId").asText());
        params.set("balances", balances);
        return repository.saveOpening(params).required(0);
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.strip());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static BigDecimal parseNonNegative(JsonNode node) {
        if (node == null || node.isNull() || node.isContainerNode()) return null;
        try {
            BigDecimal val = new BigDecimal(node.asText("").strip());
            return val.signum() >= 0 ? val : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
