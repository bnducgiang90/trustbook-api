package org.klkt.klktaccouting.controller.voucher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.klkt.klktaccouting.core.database.PostgresErrors;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.sql.SQLException;

@Order(0)
@RestControllerAdvice(basePackages = "org.klkt.klktaccouting.controller.voucher")
public class VoucherErrors {
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<JsonNode> invalid(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(JsonNodeFactory.instance.objectNode().put("message",error.getMessage()));
    }

    @ExceptionHandler(SQLException.class)
    public ResponseEntity<JsonNode> database(SQLException error) throws SQLException {
        int status = switch (java.util.Objects.toString(error.getSQLState(),"")) {
            case "V0400","22023" -> 400;
            case "V0403" -> 403;
            case "V0404" -> 404;
            case "V0409","TBLCK" -> 409;
            default -> throw error;
        };
        return ResponseEntity.status(status).body(JsonNodeFactory.instance.objectNode()
                .put("message",PostgresErrors.message(error,"Yêu cầu không hợp lệ.")));
    }
}
