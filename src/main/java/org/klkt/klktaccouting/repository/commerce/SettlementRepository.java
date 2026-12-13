package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class SettlementRepository {
    private final IDatabaseExecutor database;

    public SettlementRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode register(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_register_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode held(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_held_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode link(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_link_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode workspace(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_workspace_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode order(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_order_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode review(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_review_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode apply(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_apply_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode clock(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_clock_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode activate(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_activate_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode notices(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_notices_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode pending(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_pending_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode books(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_books_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode allocated(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.settlement_allocated_v1", Map.of("p_params",params.toString()));
    }
}
