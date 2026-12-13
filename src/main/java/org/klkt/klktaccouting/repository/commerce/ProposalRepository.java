package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class ProposalRepository {
    private final IDatabaseExecutor database;

    public ProposalRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode space(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_space_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode ticket(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_ticket_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode limits(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_limits_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode prepare(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_prepare_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lock(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_lock_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode approve(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_approve_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode withdraw(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_withdraw_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_list_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode member(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_member_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode quote(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_quote_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode units(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_units_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode pending(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_pending_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode offer(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_offer_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode buyer(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_buyer_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode place(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_place_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode contact(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_contact_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode accept(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.proposal_accept_v1", Map.of("p_params",params.toString()));
    }
}
