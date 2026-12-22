package org.klkt.klktaccouting.controller.voucher;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.core.database.PostgresErrors;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.sql.SQLException;

@Order(0)
@RestControllerAdvice(basePackages = "org.klkt.klktaccouting.controller.voucher",
        annotations = VoucherRuleErrors.class)
public class VoucherErrors {
    private static final ObjectMapper JSON = new ObjectMapper();

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<JsonNode> invalid(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(body(error.getMessage(), "validation_failed", null));
    }

    @ExceptionHandler(SQLException.class)
    public ResponseEntity<JsonNode> database(SQLException error) {
        int status = switch (java.util.Objects.toString(error.getSQLState(),"")) {
            case "V0400","22023" -> 400;
            case "V0403" -> 403;
            case "V0404" -> 404;
            case "V0409","TBLCK" -> 409;
            default -> 500;
        };
        if (status == 500) return org.klkt.klktaccouting.exception.GlobalExceptionHandler.unexpected(error);
        String fallback = switch (error.getSQLState()) {
            case "V0403" -> "not_allowed";
            case "V0404" -> "not_found";
            case "V0409" -> "version_conflict";
            case "TBLCK" -> "period_locked";
            default -> "validation_failed";
        };
        return ResponseEntity.status(status).body(body(PostgresErrors.message(error,"Yêu cầu không hợp lệ."),
                fallback, PostgresErrors.detail(error)));
    }

    // The database names the code and the fields; Java only forwards them.
    private static ObjectNode body(String message, String fallback, String detail) {
        var result = JsonNodeFactory.instance.objectNode().put("message", message).put("code", fallback);
        var errors = result.putArray("errors");
        var issues = result.putArray("issues");
        if (detail != null && detail.startsWith("{")) {
            try {
                var parsed = JSON.readTree(detail);
                if (parsed.hasNonNull("code")) result.put("code", parsed.get("code").asText());
                if (parsed.hasNonNull("existing")) result.set("existing", parsed.get("existing"));
                if (parsed.path("errors").isArray()) parsed.get("errors").forEach(errors::add);
                if (parsed.path("issues").isArray()) parsed.get("issues").forEach(issues::add);
                else if (parsed.path("errors").isArray()) parsed.get("errors").forEach(issues::add);
            } catch (JsonProcessingException ignored) {
                // A detail that is not ours, for example from a built-in constraint.
            }
        }
        return result;
    }
}
