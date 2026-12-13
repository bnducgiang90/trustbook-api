package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class AccountRepository {
    private final IDatabaseExecutor database;

    public AccountRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode profile(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.account_profile_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode update(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.account_update_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode picture(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.account_picture_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode avatar(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.account_avatar_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode revoked(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.account_revoked_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode end(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.account_end_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode attempt(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.account_attempt_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode change(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.account_change_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode identity(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("public.sp_users_get_by_username",Map.of("p_params",params.toString()));
    }
}
