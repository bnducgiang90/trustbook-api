package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class CatalogAccessRepository {
    private final IDatabaseExecutor database;

    public CatalogAccessRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode chart(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.chart_access_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode asset(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.asset_taken_v1", Map.of("p_params",params.toString()));
    }
}
