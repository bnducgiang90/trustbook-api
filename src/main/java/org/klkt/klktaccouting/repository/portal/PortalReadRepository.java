package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class PortalReadRepository {
    private final IDatabaseExecutor database;

    public PortalReadRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode read(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.read_view_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode workload(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.workload_v1", Map.of("p_params",params.toString()));
    }
}
