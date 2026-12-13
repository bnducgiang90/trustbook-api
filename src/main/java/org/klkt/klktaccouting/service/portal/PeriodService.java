package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.PeriodRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.LocalDate;

@Service
@Transactional(rollbackFor = SQLException.class)
public class PeriodService {
    private final PeriodRepository periods;
    private final BookAccessService access;

    public PeriodService(PeriodRepository periods, BookAccessService access) {
        this.periods = periods;
        this.access = access;
    }

    private boolean manager(JsonNode params) throws SQLException {
        return "manager".equals(access.unit(params).path(0).path("role").asText());
    }

    public JsonNode list(JsonNode params) throws SQLException {
        ObjectNode result = params.deepCopy();
        result.remove("mst");
        result.remove("uid");
        result.put("manager",manager(params));
        result.set("months",periods.months(params));
        result.set("log",periods.log(params));
        return result;
    }

    public JsonNode change(JsonNode params) throws SQLException {
        ObjectNode input = params.deepCopy();
        var error = input.objectNode();
        if (!manager(input)) return error.put("error","manager");
        if (!input.hasNonNull("month")) return error.put("error","month");
        var month = LocalDate.parse(input.get("month").asText()).withDayOfMonth(1);
        String reason = input.path("reason").asText("").strip();
        if (input.required("locked").asBoolean()) {
            if (month.isAfter(LocalDate.now().withDayOfMonth(1))) return error.put("error","future");
        } else if (reason.length() < 5 || reason.length() > 500) {
            return error.put("error","reason");
        }
        return periods.change(input.put("month",month.toString()).put("reason",reason)).required(0);
    }

    public JsonNode history(JsonNode params) throws SQLException {
        var versions = periods.history(params);
        for (JsonNode version : versions) {
            ObjectNode row = (ObjectNode) version;
            if (row.path("current").asBoolean()) row.retain("state","current");
            else row.retain("state","changedBy","changedAt","change");
        }
        return ((ObjectNode) params).objectNode().set("versions",versions);
    }
}
