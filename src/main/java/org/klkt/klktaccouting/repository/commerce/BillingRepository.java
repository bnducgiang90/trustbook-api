package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class BillingRepository {
    private final IDatabaseExecutor database;

    public BillingRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode member(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_member_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode units(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_units_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode orders(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_orders_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode payments(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_payments_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode requests(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_requests_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode amendments(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_amendments_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode cases(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_cases_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode notices(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_notices_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode seen(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_seen_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode claims(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_claims_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode mails(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_mails_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode catalog(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_catalog_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode spaces(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_spaces_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode profile(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_profile_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode usage(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_usage_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode pending(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_pending_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode status(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_status_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode terms(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_terms_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode quotes(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_quotes_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode expire(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_expire_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode mark(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_mark_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode create(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_create_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode cancel(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.billing_cancel_v1", Map.of("p_params",params.toString()));
    }
}
