package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class ItemRepository {
    private final IDatabaseExecutor database;

    public ItemRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode search(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.item_search_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode groups(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.item_groups_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode create(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.item_create_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode saveOpening(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.item_opening_save_v1", Map.of("p_params", params.toString()));
    }
}
