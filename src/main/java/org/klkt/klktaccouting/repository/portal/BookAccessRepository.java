package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class BookAccessRepository {
    private final IDatabaseExecutor database;

    public BookAccessRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode unit(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.access_unit_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode year(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.access_year_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode purchase(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.access_purchase_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode book(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.access_book_v1", Map.of("p_params",params.toString()));
    }
}
