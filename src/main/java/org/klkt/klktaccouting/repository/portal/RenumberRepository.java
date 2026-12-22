package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class RenumberRepository {
    private final IDatabaseExecutor database;

    public RenumberRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.renumber_list_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode preview(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.renumber_preview_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode submit(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.renumber_submit_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode decide(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.renumber_decide_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode apply(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.renumber_apply_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode read(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.renumber_read_v1", Map.of("p_params", params.toString()));
    }
}
