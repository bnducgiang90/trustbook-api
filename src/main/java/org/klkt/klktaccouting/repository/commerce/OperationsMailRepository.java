package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class OperationsMailRepository {
    private final IDatabaseExecutor database;

    public OperationsMailRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode email(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.opsmail_email_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode status(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.opsmail_status_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode last(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.opsmail_last_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode history(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.opsmail_history_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode originals(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.opsmail_originals_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode count(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.opsmail_count_v1", Map.of("p_params",params.toString()));
    }
}
