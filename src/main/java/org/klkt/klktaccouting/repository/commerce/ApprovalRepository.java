package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class ApprovalRepository {
    private final IDatabaseExecutor database;

    public ApprovalRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode active(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_active_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode pending(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_pending_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode banks(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_banks_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode published(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_published_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode current(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_current_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode proposed(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_proposed_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode versions(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_versions_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lockbank(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_lockbank_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lockplan(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_lockplan_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode newbank(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_newbank_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode newplan(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_newplan_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode decidebank(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_decidebank_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode decideplan(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.approval_decideplan_v1", Map.of("p_params",params.toString()));
    }
}
