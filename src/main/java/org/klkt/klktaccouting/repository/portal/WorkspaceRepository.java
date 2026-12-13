package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class WorkspaceRepository {
    private final IDatabaseExecutor database;

    public WorkspaceRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.work_list_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode save(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.work_save_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode remove(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.work_remove_v1", Map.of("p_params",params.toString()));
    }
}
