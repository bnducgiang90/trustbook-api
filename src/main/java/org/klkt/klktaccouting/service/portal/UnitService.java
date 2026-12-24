package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.UnitRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.Set;

@Service
@Transactional(rollbackFor = SQLException.class)
public class UnitService {
    private final UnitRepository repository;
    private final ObjectMapper mapper;

    public UnitService(UnitRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    private boolean scoped(JsonNode context) {
        return context.path("mst").isTextual() && !context.get("mst").textValue().isBlank()
                && context.hasNonNull("uid");
    }

    private JsonNode error(String code) {
        return mapper.createObjectNode().put("error", code);
    }

    public JsonNode create(JsonNode context, JsonNode input) throws SQLException {
        String mst = input.path("mst").asText("");
        String name = input.path("name").asText("");
        String email = input.path("email").asText("");
        int year = input.path("year").asInt();
        if (!mst.matches("[0-9]{10}(-?[0-9]{3})?") || name.isBlank() || name.length() > 150
                || !email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") || year < 1900 || year > 2200) {
            return error("invalid");
        }
        if (!scoped(context)) return error("forbidden");
        ObjectNode params = context.deepCopy();
        params.put("newMst",mst).put("name",name).put("email",email).put("year",year);
        var row = repository.create(params).required(0);
        return row.required("created").booleanValue() ? row : error("duplicate");
    }

    /** FEAT-FISCAL-YEAR-01: the unit and the person come from the checked scope; only the year is read from the body. */
    public JsonNode addYear(JsonNode context, JsonNode input) throws SQLException {
        if (!scoped(context)) return error("forbidden");
        var year = input == null ? null : input.get("year");
        if (year == null || !year.isIntegralNumber() || !year.canConvertToInt()) {
            throw new IllegalArgumentException("Chọn năm cần thêm.");
        }
        ObjectNode params = context.deepCopy();
        return repository.addYear(params.put("year", year.intValue())).required(0);
    }

    public JsonNode yearLog(JsonNode context) throws SQLException {
        return scoped(context) ? repository.yearLog(context) : mapper.createArrayNode();
    }

    public JsonNode profile(JsonNode context, JsonNode input) throws SQLException {
        var mode = input.path("mode").asText();
        if (!Set.of("household","sme","enterprise","agency").contains(mode)) return error("invalid");
        if (!scoped(context)) return error("forbidden");
        ObjectNode params = context.deepCopy();
        var row = repository.profile(params.put("mode",mode)).required(0);
        return row.required("updated").booleanValue() ? row : error("forbidden");
    }

    public JsonNode grant(JsonNode context, JsonNode input) throws SQLException {
        if (!scoped(context)) return error("forbidden");
        String role = input.path("role").asText();
        if (!input.hasNonNull("username") || !Set.of("manager","accountant").contains(role)) return error("invalid");
        ObjectNode params = context.deepCopy();
        params.put("username",input.get("username").asText().strip()).put("role",role);
        return repository.role(params).required(0);
    }

    public JsonNode revoke(JsonNode context, JsonNode input) throws SQLException {
        if (!scoped(context)) return error("forbidden");
        String name = input.required("username").asText();
        ObjectNode params = context.deepCopy();
        params.put("rawUsername",name).put("username",name.strip()).putNull("role");
        return repository.role(params).required(0);
    }
}
