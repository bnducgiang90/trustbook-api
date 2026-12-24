package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class ConsoleRepository {
    private final IDatabaseExecutor database;

    public ConsoleRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode overview(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_overview_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode receipts(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_receipts_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode receipt(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_receipt_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode order(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_order_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode propose(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_propose_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode proposal(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_proposal_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode refundPropose(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.refund_propose_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode refundDecide(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.refund_decide_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode refund(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_refund_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode decide(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_decide_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode activations(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_activations_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode started(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_started_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode invoices(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_invoices_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode current(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_current_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode pdf(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_pdf_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode issue(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_issue_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode notice(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_notice_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode requeue(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_requeue_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode requests(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_requests_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode step(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_step_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode books(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_books_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode later(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_later_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode verify(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_verify_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode alert(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_alert_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode status(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_status_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode unit(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_unit_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode users(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_users_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode self(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_self_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode grantmanager(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_grantmanager_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode purchase(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_purchase_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode items(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_items_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode unread(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_unread_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode mark(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_mark_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode log(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.console_log_v1", Map.of("p_params",params.toString()));
    }
}
