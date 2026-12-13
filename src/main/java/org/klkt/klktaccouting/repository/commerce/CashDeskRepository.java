package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class CashDeskRepository {
    private final IDatabaseExecutor database;

    public CashDeskRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode claims(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_claims_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode refunds(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_refunds_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode accounts(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_accounts_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lookup(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_lookup_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode prior(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_prior_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode account(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_account_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lockid(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_lockid_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode claim(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_claim_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode duplicate(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_duplicate_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode record(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_record_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode workspace(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_workspace_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode file(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_file_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode entry(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_entry_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lockspace(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_lockspace_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode lockorder(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_lockorder_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode sendback(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_sendback_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode received(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_received_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode receipt(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_receipt_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode active(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_active_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode reopen(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_reopen_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode opening(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_opening_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode refund(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_refund_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode fullrefund(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_fullrefund_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode used(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_used_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode approve(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_approve_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode settled(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_settled_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode extend(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_extend_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode notice(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_notice_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode report(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_report_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode proposed(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_proposed_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode reject(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_reject_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode restore(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_restore_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode alert(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_alert_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode done(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_done_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode waiting(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_waiting_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode tasks(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_tasks_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode entries(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_entries_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode history(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_history_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode export(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.cashdesk_export_v1", Map.of("p_params",params.toString()));
    }
}
