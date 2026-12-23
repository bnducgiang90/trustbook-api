package org.klkt.klktaccouting.controller.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.core.database.PostgresErrors;
import org.klkt.klktaccouting.service.catalog.CateService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.Map;

@RestController
@RequestMapping("/api/dm")
@RequiredArgsConstructor
public class CateController {
    private final CateService service;
    private final ObjectMapper mapper;

    private ResponseEntity<?> read(Map<String,Object> user,JsonNode input,String operation) {
        try {
            return ResponseEntity.ok(service.read(mapper.valueToTree(user),input,mapper.getNodeFactory().textNode(operation)));
        } catch (SQLException error) {
            return ResponseEntity.status(404).body(mapper.createObjectNode().put("error_code","001")
                    .put("error_message","System busy, please try again!!!").putNull("data"));
        } catch (RuntimeException error) {
            return ResponseEntity.status(500).body(mapper.createObjectNode().put("error_code","500")
                    .put("error_message","System busy, please try again!!!, Internal server error").putNull("data"));
        }
    }

    private ResponseEntity<JsonNode> badRequest(String message) {
        return ResponseEntity.badRequest().body(mapper.createObjectNode().put("errorCode","400")
                .put("errorMessage",message).put("message",message));
    }

    /** A rule of the database the user can act on; its code travels in the detail. */
    private ResponseEntity<JsonNode> refused(SQLException error) {
        String message = PostgresErrors.message(error, "Yêu cầu không hợp lệ.");
        var body = mapper.createObjectNode().put("errorCode","409").put("errorMessage",message).put("message",message);
        String detail = PostgresErrors.detail(error);
        if (detail != null && detail.startsWith("{")) {
            try {
                body.set("code", mapper.readTree(detail).get("code"));
            } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
                // A detail that is not ours carries no code.
            }
        }
        return ResponseEntity.status(409).body(body);
    }

    private ResponseEntity<?> write(Map<String,Object> user,JsonNode input,String operation) {
        try {
            var result = service.write(mapper.valueToTree(user),input,mapper.getNodeFactory().textNode(operation));
            return switch (result.path("errorCode").asText()) {
                case "400" -> ResponseEntity.badRequest().body(result);
                case "404" -> ResponseEntity.status(404).body(result);
                case "403" -> ResponseEntity.status(403).body(result);
                case "409" -> ResponseEntity.status(409).body(result);
                default -> ResponseEntity.ok(result);
            };
        } catch (SQLException error) {
            if ("V0409".equals(error.getSQLState())) return refused(error);
            if ("V0400".equals(error.getSQLState()) || "22023".equals(error.getSQLState())) {
                return badRequest(PostgresErrors.message(error, "Dữ liệu danh mục không hợp lệ."));
            }
            return ResponseEntity.status(500).body("System busy, please try again!!!");
        } catch (RuntimeException error) {
            return ResponseEntity.status(500).body("System busy, please try again!!!, Internal server error");
        }
    }

    @PostMapping("/search")
    public ResponseEntity<?> search(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) {
        return read(user,input,"search");
    }

    @PostMapping("/get-list")
    public ResponseEntity<?> list(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) {
        return read(user,input,"list");
    }

    @PostMapping("/taikhoan-chitiet/get-balance")
    public ResponseEntity<?> balance(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) {
        return read(user,input,"balance");
    }

    @PostMapping("/upsert")
    public ResponseEntity<?> upsert(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) {
        if (!input.hasNonNull("table_code")) return badRequest("Thiếu mã danh mục.");
        return write(user,input,"upsert");
    }

    @PostMapping("/update-status")
    public ResponseEntity<?> status(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) {
        if (!input.hasNonNull("table_code")) return badRequest("Thiếu mã danh mục.");
        return write(user,input,"status");
    }

    @PostMapping("/taikhoan/update-balance")
    public ResponseEntity<?> opening(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) {
        return write(user,input,"opening");
    }

    @PostMapping("/update")
    public ResponseEntity<?> update(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) {
        return write(user,input,"update");
    }
}
