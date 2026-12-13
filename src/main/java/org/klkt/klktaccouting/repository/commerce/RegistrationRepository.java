package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class RegistrationRepository {
    private final IDatabaseExecutor database;

    public RegistrationRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode known(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_known_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode issue(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_issue_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode legacy(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_legacy_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode reset(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_reset_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode attempt(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_attempt_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode consume(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_consume_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode legacychange(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_legacychange_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lock(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_lock_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode change(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_change_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode used(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_used_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode reserve(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_reserve_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode create(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_create_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode marketing(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.registration_marketing_v1", Map.of("p_params",params.toString()));
    }
}
