package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class RateRepository {
    private final IDatabaseExecutor database;

    public RateRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode hit(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.rate_hit_v1", Map.of("p_params", params.toString()));
    }
}
