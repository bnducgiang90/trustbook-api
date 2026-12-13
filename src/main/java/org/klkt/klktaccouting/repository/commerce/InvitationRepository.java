package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class InvitationRepository {
    private final IDatabaseExecutor database;

    public InvitationRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode owner(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.invitation_owner_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode manager(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.invitation_manager_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode member(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.invitation_member_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode prior(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.invitation_prior_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode usage(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.invitation_usage_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode create(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.invitation_create_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lock(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.invitation_lock_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode accept(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.invitation_accept_v1", Map.of("p_params",params.toString()));
    }
}
