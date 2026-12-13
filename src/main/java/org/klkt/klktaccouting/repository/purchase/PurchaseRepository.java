package org.klkt.klktaccouting.repository.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class PurchaseRepository {
    private final IDatabaseExecutor database;

    public PurchaseRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode assignments(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("purchase.assignments_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode workspace(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("purchase.workspace_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode change(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("purchase.change_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode pay(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("purchase.pay_v1", Map.of("p_params", params.toString()));
    }
}
