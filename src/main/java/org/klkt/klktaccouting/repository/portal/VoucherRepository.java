package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class VoucherRepository {
    private final IDatabaseExecutor database;

    public VoucherRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode queue(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.review_queue_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode assign(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.review_assign_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode period(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.review_period_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode enabled(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.review_enabled_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode decide(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.review_decide_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode invoice(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.review_invoice_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode submit(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.review_submit_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode reopen(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.review_reopen_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode check(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.voucher_check_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode allocate(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.allocate_largest_remainder_v1", Map.of("p_params",params.toString()));
    }
}
