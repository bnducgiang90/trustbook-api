package org.klkt.klktaccouting.repository.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class MetadataRepository {
    private final IDatabaseExecutor database;

    public MetadataRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode tables(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.metadata_tables_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode read(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.metadata_read_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode write(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.metadata_write_v1", Map.of("p_params",params.toString()));
    }
}
