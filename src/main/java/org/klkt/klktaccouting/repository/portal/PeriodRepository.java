package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class PeriodRepository {
    private final IDatabaseExecutor database;

    public PeriodRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode months(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.period_months_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode log(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.period_log_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode change(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.period_change_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode history(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.voucher_history_v1", Map.of("p_params",params.toString()));
    }
}
