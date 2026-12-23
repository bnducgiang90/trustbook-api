package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class UnitRepository {
    private final IDatabaseExecutor database;

    public UnitRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode create(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.unit_create_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode profile(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.unit_profile_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode role(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.unit_role_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode addYear(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.unit_year_add_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode yearLog(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.unit_year_log_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode createUser(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.user_create_v1", Map.of("p_params",params.toString()));
    }
}
