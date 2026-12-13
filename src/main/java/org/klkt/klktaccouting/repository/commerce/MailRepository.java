package org.klkt.klktaccouting.repository.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class MailRepository {
    private final IDatabaseExecutor database;

    public MailRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode lookup(JsonNode params) throws SQLException {
        var bindings = Map.<String,Object>of("p_params",params.toString());
        return switch (params.required("source").asText()) {
            case "recipient" -> database.executeProcedureToJson("commerce.mail_recipient_v1", bindings);
            case "order" -> database.executeProcedureToJson("commerce.mail_order_v1", bindings);
            case "claim" -> database.executeProcedureToJson("commerce.mail_claim_v1", bindings);
            case "entry" -> database.executeProcedureToJson("commerce.mail_entry_v1", bindings);
            case "ready" -> database.executeProcedureToJson("commerce.mail_ready_v1", bindings);
            case "receipt" -> database.executeProcedureToJson("commerce.mail_receipt_v1", bindings);
            case "books" -> database.executeProcedureToJson("commerce.mail_books_v1", bindings);
            case "rejection" -> database.executeProcedureToJson("commerce.mail_rejection_v1", bindings);
            case "unit" -> database.executeProcedureToJson("commerce.mail_unit_v1", bindings);
            case "invoice" -> database.executeProcedureToJson("commerce.mail_invoice_v1", bindings);
            case "workspace" -> database.executeProcedureToJson("commerce.mail_workspace_v1", bindings);
            case "invite" -> database.executeProcedureToJson("commerce.mail_invite_v1", bindings);
            case "quote" -> database.executeProcedureToJson("commerce.mail_quote_v1", bindings);
            case "organization" -> database.executeProcedureToJson("commerce.mail_organization_v1", bindings);
            case "request" -> database.executeProcedureToJson("commerce.mail_request_v1", bindings);
            case "applicant" -> database.executeProcedureToJson("commerce.mail_applicant_v1", bindings);
            case "claimed" -> database.executeProcedureToJson("commerce.mail_claimed_v1", bindings);
            default -> throw new IllegalArgumentException("Unknown mail lookup");
        };
    }

    public JsonNode enqueue(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("commerce.mail_enqueue_v1", Map.of("p_params", params.toString()));
    }
}
