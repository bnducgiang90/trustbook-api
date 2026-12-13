package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.PortalReadRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Locale;

@Service
@Transactional(readOnly = true, rollbackFor = SQLException.class)
public class PortalReadService {
    private final PortalReadRepository repository;
    private final ObjectMapper mapper;

    public PortalReadService(PortalReadRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    public JsonNode read(JsonNode context, JsonNode query) throws SQLException {
        String mst = context.path("tax_code").textValue();
        if (mst == null || mst.isBlank()) return error("scope");
        PortalView view;
        try {
            view = PortalView.valueOf(query.path("view").asText().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return error("view");
        }
        String selected = context.path("financialYear").asText();
        int year = selected.matches("[1-9][0-9]{3}") ? Integer.parseInt(selected) : LocalDate.now().getYear();
        LocalDate from = query.has("from") ? LocalDate.parse(query.get("from").asText()) : LocalDate.of(year,1,1);
        LocalDate to = query.has("to") ? LocalDate.parse(query.get("to").asText()) : LocalDate.of(year,12,31);
        int page = query.path("page").asInt(), size = query.path("size").asInt();
        String ref = query.path("ref").asText(), search = query.path("search").asText();
        if (from.isAfter(to) || page < 1 || size < 1 || size > 500 || search.length() > 250 || ref.length() > 150) {
            return error("range");
        }

        long offset = (page - 1L) * size;
        var result = mapper.createObjectNode().put("mst",mst).put("from",from.toString()).put("to",to.toString());
        var records = repository.read(result.deepCopy().put("view",view.name()).put("ref",ref)
                .put("search",search.strip()).put("size",size).put("offset",offset));
        // The left join provides the count even if the requested page has no records.
        var count = records.required(0).required("total");
        if (!count.isIntegralNumber()) throw new SQLException("Invalid report count");
        result.put("total",count.longValue());
        var rows = result.putArray("rows");
        if (offset < count.longValue()) {
            for (JsonNode row : records) {
                ((ObjectNode) row).remove("total");
                rows.add(row);
            }
        }
        return result;
    }

    public JsonNode workload(JsonNode context, JsonNode query) throws SQLException {
        String mst = context.path("tax_code").textValue();
        if (mst == null || mst.isBlank() || !context.hasNonNull("uid")) return error("scope");
        var month = YearMonth.parse(query.required("month").asText());
        return repository.workload(mapper.createObjectNode()
                .put("mst",context.path("home_mst").asText(mst)).put("uid",context.get("uid").asText())
                .put("first",month.atDay(1).toString()).put("last",month.atEndOfMonth().toString()));
    }

    private JsonNode error(String code) {
        return mapper.createObjectNode().put("error",code);
    }
}
