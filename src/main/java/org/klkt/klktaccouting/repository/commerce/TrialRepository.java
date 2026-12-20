package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class TrialRepository {
    private final IDatabaseExecutor database;

    public TrialRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode status(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.trial_status_v2", Map.of("p_params", params.toString()));
    }

    public JsonNode extend(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.trial_extend_v2", Map.of("p_params", params.toString()));
    }

    public JsonNode opsListExtensions(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.trial_extension_list_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode opsDecideExtension(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.trial_extension_decide_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode changePlan(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.trial_plan_v2", Map.of("p_params", params.toString()));
    }

    public JsonNode progress(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.trial_progress_v2", Map.of("p_params", params.toString()));
    }

    public JsonNode sample(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.trial_sample_v2", Map.of("p_params", params.toString()));
    }

    public JsonNode resolveSample(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.trial_sample_read_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode notices(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.trial_notices_v2", Map.of("p_params", params.toString()));
    }

    public JsonNode refundPropose(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.refund_propose_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode refundApprove(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.refund_approve_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode refundConfirm(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.refund_confirm_v1", Map.of("p_params", params.toString()));
    }
}
