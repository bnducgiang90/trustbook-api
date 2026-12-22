package org.klkt.klktaccouting.controller.commerce;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import java.util.Set;
import java.util.Objects;

@RestControllerAdvice(basePackages={"org.klkt.klktaccouting.commerce","org.klkt.klktaccouting.controller.commerce"})
class CommerceErrors {
    @ExceptionHandler(org.klkt.klktaccouting.exception.CommerceProblem.class)
    ResponseEntity<com.fasterxml.jackson.databind.JsonNode> business(org.klkt.klktaccouting.exception.CommerceProblem problem) {
        var code=switch(problem.reason()) {
            case UNAVAILABLE -> org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
            case INVALID -> org.springframework.http.HttpStatus.BAD_REQUEST;
            case CONFLICT, DUPLICATE_FILE -> org.springframework.http.HttpStatus.CONFLICT;
            case FORBIDDEN -> org.springframework.http.HttpStatus.FORBIDDEN;
            case MISSING -> org.springframework.http.HttpStatus.NOT_FOUND;
        };
        if (problem.reason()==org.klkt.klktaccouting.exception.CommerceProblem.Reason.DUPLICATE_FILE)
            return ResponseEntity.status(code).contentType(MediaType.APPLICATION_JSON)
                    .body(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                            .put("message",problem.getMessage()).put("code","duplicate_file"));
        if (problem.code() != null && !problem.code().isBlank()) {
            String message = Objects.toString(problem.getMessage(), "Kiểm tra quyền truy cập và trạng thái hồ sơ.");
            return ResponseEntity.status(code).contentType(MediaType.APPLICATION_JSON)
                    .body(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                            .put("message", message).put("code", problem.code()));
        }
        return status(new ResponseStatusException(code,problem.getMessage()));
    }

    @ExceptionHandler(java.sql.SQLException.class)
    ResponseEntity<com.fasterxml.jackson.databind.JsonNode> database(java.sql.SQLException error) {
        String state = Objects.toString(error.getSQLState(),"");
        if ("TB413".equals(state) || "TB431".equals(state)) return status(new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,error.getMessage()));
        if (Set.of("V0400","V0403","V0404","V0409").contains(state)) {
            int httpCode = Integer.parseInt(state.substring(2));
            String fallback = error.getMessage() != null && !error.getMessage().isBlank()
                    ? error.getMessage() : "Yêu cầu không hợp lệ.";
            String msg = org.klkt.klktaccouting.core.database.PostgresErrors.message(error, fallback);
            var body = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("message", msg);
            String detail = org.klkt.klktaccouting.core.database.PostgresErrors.detail(error);
            if (detail != null && detail.startsWith("{")) {
                try {
                    var parsed = new com.fasterxml.jackson.databind.ObjectMapper().readTree(detail);
                    if (parsed.hasNonNull("code")) body.put("code", parsed.get("code").asText());
                    if (parsed.path("issues").isArray()) body.set("issues", parsed.get("issues"));
                } catch (Exception ignored) {
                    // Leave plain message body when detail is not JSON.
                }
            }
            return ResponseEntity.status(httpCode).contentType(MediaType.APPLICATION_JSON).body(body);
        }
        if (!Set.of("TB400","TB403","TB404","TB409","TB429").contains(state))
            return org.klkt.klktaccouting.exception.GlobalExceptionHandler.unexpected(error);
        int code = Integer.parseInt(state.substring(2));
        return status(new ResponseStatusException(org.springframework.http.HttpStatus.valueOf(code),
                code == 403 || code == 404 ? null : error.getMessage()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<com.fasterxml.jackson.databind.JsonNode> status(ResponseStatusException error){
        String message=Objects.toString(error.getReason(),"Kiểm tra quyền truy cập và trạng thái hồ sơ.");
        return ResponseEntity.status(error.getStatusCode()).contentType(MediaType.APPLICATION_JSON)
                .body(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("message",message));
    }
}
