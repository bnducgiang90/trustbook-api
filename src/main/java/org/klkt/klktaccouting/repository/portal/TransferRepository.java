package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class TransferRepository {
    private final IDatabaseExecutor database;

    public TransferRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode export(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.catalog_export_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode existing(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.catalog_existing_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode references(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.catalog_references_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode write(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.catalog_write_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode sources(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.catalog_sources_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode copy(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.catalog_copy_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode template(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.catalog_template_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode missing(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.catalog_missing_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode add(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.catalog_add_v1", Map.of("p_params",params.toString()));
    }
}
