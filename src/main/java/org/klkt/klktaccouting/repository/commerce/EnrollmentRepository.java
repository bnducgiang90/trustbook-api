package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class EnrollmentRepository {
    private final IDatabaseExecutor database;

    public EnrollmentRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode history(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_history_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode seed(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_seed_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode owner(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_owner_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode draft(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_draft_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode save(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_save_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode apply(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_apply_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode notice(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_notice_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode clear(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_clear_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode recover(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_recover_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode cases(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_cases_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode prior(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_prior_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode unit(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_unit_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode usage(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_usage_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode linked(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_linked_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode transfer(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_transfer_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lock(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_lock_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode existing(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_existing_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode register(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_register_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode year(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_year_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode profile(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_profile_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode decision(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_decision_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode take(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_take_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode info(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_info_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode access(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_access_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode reply(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_reply_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode alert(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_alert_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode files(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_files_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode attach(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_attach_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode paid(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_paid_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode trial(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_trial_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode pending(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_pending_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode failure(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.enrollment_failure_v1", Map.of("p_params",params.toString()));
    }
}
