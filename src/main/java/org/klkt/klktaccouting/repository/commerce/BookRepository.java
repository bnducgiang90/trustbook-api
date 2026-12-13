package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class BookRepository {
    private final IDatabaseExecutor database;

    public BookRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode manager(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_manager_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode export(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_export_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode manage(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_manage_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode target(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_target_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode assign(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_assign_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode period(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_period_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode access(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_access_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_list_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode dues(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_dues_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lock(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_lock_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode remaining(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_remaining_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode entry(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_entry_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode due(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.book_due_v1", Map.of("p_params",params.toString()));
    }
}
