package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class CostRepository {
    private final IDatabaseExecutor database;

    public CostRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode reference(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.cost_reference_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode preview(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.cost_preview_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode apply(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.cost_apply_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode read(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.cost_read_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode closeCheck(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.cost_close_check_v1", Map.of("p_params", params.toString()));
    }
}
