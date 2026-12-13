package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class MembershipRepository {
    private final IDatabaseExecutor database;

    public MembershipRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode scope(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.membership_scope_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode history(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.membership_history_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode issue(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.membership_issue_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode attempt(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.membership_attempt_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode leave(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.membership_leave_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode transfer(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.membership_transfer_v1", Map.of("p_params",params.toString()));
    }
}
