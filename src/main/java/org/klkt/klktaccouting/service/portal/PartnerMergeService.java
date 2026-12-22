package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.PartnerMergeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

/**
 * Takes only the unit and user from the session and only the named fields from the client; the database decides
 * rights, rules and error codes while it holds the lock of the unit.
 */
@Service
@Transactional(rollbackFor = Exception.class)
public class PartnerMergeService {
    private final PartnerMergeRepository repository;

    public PartnerMergeService(PartnerMergeRepository repository) {
        this.repository = repository;
    }

    public JsonNode list(JsonNode context, JsonNode query) throws SQLException {
        return repository.list(params(context, query, "tab", "search", "page", "size")).required(0);
    }

    public JsonNode preview(JsonNode context, JsonNode input) throws SQLException {
        return repository.preview(params(context, input, "keep", "merge")).required(0);
    }

    public JsonNode merge(JsonNode context, JsonNode input) throws SQLException {
        return repository.merge(params(context, input, "id", "keep", "merge", "values", "versions")).required(0);
    }

    public JsonNode undo(JsonNode context, JsonNode target, JsonNode input) throws SQLException {
        var params = params(context, input, "reason");
        params.set("id", target.get("id"));
        return repository.undo(params).required(0);
    }

    private ObjectNode params(JsonNode context, JsonNode input, String... fields) throws SQLException {
        if (!context.path("mst").isTextual() || context.get("mst").asText().isBlank() || !context.hasNonNull("uid")) {
            throw new SQLException("Yêu cầu không hợp lệ.", "V0403");
        }
        if (input == null || !input.isObject()) throw new IllegalArgumentException("Yêu cầu không hợp lệ.");
        ObjectNode params = context.deepCopy();
        for (String field : fields) {
            if (input.has(field)) params.set(field, input.get(field));
        }
        return params;
    }
}
