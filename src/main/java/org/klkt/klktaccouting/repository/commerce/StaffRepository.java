package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class StaffRepository {
    private final IDatabaseExecutor database;

    public StaffRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode identity(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_identity_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode verified(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_verified_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode log(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_log_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_list_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode people(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_people_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode prior(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_prior_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode others(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_others_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode save(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_save_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode remove(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_remove_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode actor(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_actor_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode customers(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_customers_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode orders(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_orders_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode units(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_units_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode requests(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_requests_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode issue(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_issue_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode attempt(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_attempt_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode clear(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_clear_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode enter(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.staff_enter_v1", Map.of("p_params",params.toString()));
    }
}
