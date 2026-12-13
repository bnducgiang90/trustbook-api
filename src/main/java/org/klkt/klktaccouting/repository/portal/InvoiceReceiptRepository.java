package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class InvoiceReceiptRepository {
    private final IDatabaseExecutor database;

    public InvoiceReceiptRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.connection_list_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode create(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.connection_create_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode revoke(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.connection_revoke_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lock(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.connection_lock_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode receive(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.invoice_receive_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode count(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.connection_count_v1", Map.of("p_params",params.toString()));
    }
}
