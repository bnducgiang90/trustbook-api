package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class SignupRepository {
    private final IDatabaseExecutor database;

    public SignupRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode gateway(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_gateway_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode offer(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_offer_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode email(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_email_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lock(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_lock_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode checks(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_checks_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode spaces(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_spaces_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode pending(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_pending_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode trial(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_trial_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode savepaid(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_savepaid_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode savetrial(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_savetrial_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode notice(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_notice_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode status(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.signup_status_v1", Map.of("p_params",params.toString()));
    }
}
