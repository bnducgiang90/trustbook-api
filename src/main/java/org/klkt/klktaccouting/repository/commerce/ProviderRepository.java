package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class ProviderRepository {
    private final IDatabaseExecutor database;

    public ProviderRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode member(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_member_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode expired(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_expired_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode invoice(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_invoice_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lockmember(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_lockmember_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode transition(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_transition_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode create(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_create_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode feed(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_feed_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode cases(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_cases_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode prior(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_prior_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode replace(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_replace_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lock(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_lock_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode failed(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_failed_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode issue(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.provider_issue_v1", Map.of("p_params",params.toString()));
    }
}
