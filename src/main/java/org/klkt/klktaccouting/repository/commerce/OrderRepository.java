package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class OrderRepository {
    private final IDatabaseExecutor database;

    public OrderRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode scope(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_scope_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode prior(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_prior_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode recovery(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_recovery_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode offer(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_offer_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode pending(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_pending_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode insertorder(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_insertorder_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode stamp(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_stamp_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode finish(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_finish_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode parent(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_parent_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode books(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_books_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode count(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_count_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode setup(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.order_setup_v1", Map.of("p_params",params.toString()));
    }
}
