package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class PortalActionRepository {
    private final IDatabaseExecutor database;

    public PortalActionRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode units(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.units_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode people(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.people_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode periods(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.periods_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode draft(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.invoice_draft_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode share(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.share_create_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode mine(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.share_list_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode shared(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.share_read_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode revoke(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.share_revoke_v1", Map.of("p_params",params.toString()));
    }
}
