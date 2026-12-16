package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class PartnerMergeRepository {
    private final IDatabaseExecutor database;

    public PartnerMergeRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_merge_list_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode preview(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_merge_preview_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode merge(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_merge_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode undo(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_merge_undo_v1", Map.of("p_params",params.toString()));
    }
}
