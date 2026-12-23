package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class OpeningRepository {
    private final IDatabaseExecutor database;

    public OpeningRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode state(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.opening_state_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode rows(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.opening_rows_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode counts(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.opening_counts_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode rollup(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.opening_rollup_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode save(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.opening_save_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode sharedCheck(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.opening_shared_check_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode change(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.opening_change_v1", Map.of("p_params",params.toString()));
    }
}
