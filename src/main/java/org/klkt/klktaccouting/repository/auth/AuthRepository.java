package org.klkt.klktaccouting.repository.auth;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class AuthRepository {
    private final IDatabaseExecutor database;

    public AuthRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode identifier(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.auth_identifier_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode latest(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.auth_latest_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode failures(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.auth_failures_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode failed(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.auth_failed_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode succeeded(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.auth_succeeded_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode identity(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("public.sp_users_get_by_username", Map.of("p_params",params.toString()));
    }

    public JsonNode years(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("public.sp_cate_search", Map.of("p_params",params.toString()));
    }

    public JsonNode access(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.access_unit_v1", Map.of("p_params",params.toString()));
    }
}
