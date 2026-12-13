package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class QueueRepository {
    private final IDatabaseExecutor database;

    public QueueRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode cleanup(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.queue_cleanup_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode quota(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.queue_quota_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode next(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.queue_next_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode finish(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.queue_finish_v1", Map.of("p_params",params.toString()));
    }
}
