package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.WorkspaceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Set;

@Service
@Transactional(rollbackFor = SQLException.class)
public class WorkspaceService {
    private static final Set<String> CATEGORIES = Set.of("schedules","reports","connections","policies",
            "imports","reconciliations","vouchers");
    private final WorkspaceRepository repository;
    private final ObjectMapper mapper;

    public WorkspaceService(WorkspaceRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    private ObjectNode scope(JsonNode context) {
        if (!CATEGORIES.contains(context.path("category").asText())) return error("category");
        String mst = context.path("mst").textValue();
        if (mst == null || mst.isBlank() || !context.hasNonNull("owner")) return error("scope");
        return context.deepCopy();
    }

    public JsonNode list(JsonNode context) throws SQLException {
        var params = scope(context);
        return params.has("error") ? params : repository.list(params);
    }

    public JsonNode save(JsonNode context, JsonNode item) throws SQLException {
        var params = scope(context);
        if (params.has("error")) return params;
        String title;
        LocalDate date;
        int version;
        try {
            title = mapper.convertValue(item.get("title"),String.class);
            date = mapper.convertValue(item.get("date"),LocalDate.class);
            version = mapper.convertValue(item.get("version"),int.class);
        } catch (IllegalArgumentException e) {
            return error("invalid");
        }
        JsonNode details = item.path("details");
        if (title == null || title.isBlank() || title.length() > 180 || date == null ||
                !details.isObject() || details.toString().length() > 500_000 || version < 0) return error("invalid");
        params.put("title",title.strip()).put("date",date.toString()).put("version",version).set("details",details);
        var saved = repository.save(params);
        if (saved.isEmpty()) return error("changed");
        if (saved.size() != 1 || !saved.get(0).path("payload").isTextual()) throw new SQLException("Invalid work result");
        return saved.get(0);
    }

    public JsonNode remove(JsonNode context) throws SQLException {
        var params = scope(context);
        if (params.has("error")) return params;
        var removed = repository.remove(params);
        if (removed.size() > 1) throw new SQLException("Multiple work items removed");
        return removed.isEmpty() ? error("missing") : removed;
    }

    private ObjectNode error(String code) {
        return mapper.createObjectNode().put("error",code);
    }
}
