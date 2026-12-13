package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class OnboardingRepository {
    private final IDatabaseExecutor database;

    public OnboardingRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode state(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.onboarding_state_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode mark(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.onboarding_mark_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode seed(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.onboarding_seed_v1", Map.of("p_params",params.toString()));
    }
}
