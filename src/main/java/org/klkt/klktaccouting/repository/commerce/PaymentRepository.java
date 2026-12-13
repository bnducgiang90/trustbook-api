package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class PaymentRepository {
    private final IDatabaseExecutor database;

    public PaymentRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode scope(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.payment_scope_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode order(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.payment_order_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode buyer(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.payment_buyer_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode receipts(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.payment_receipts_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode store(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.payment_store_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode claim(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.payment_claim_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode download(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.payment_download_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode audit(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.payment_audit_v1", Map.of("p_params",params.toString()));
    }
}
