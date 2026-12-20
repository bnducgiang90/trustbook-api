package org.klkt.klktaccouting.controller.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.service.purchase.PurchaseService;
import org.klkt.klktaccouting.core.database.PostgresErrors;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/purchases")
public class PurchaseController {
    private final PurchaseService service;
    private final ObjectMapper mapper;

    public PurchaseController(PurchaseService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping
    public JsonNode assignments(@RequestAttribute("user") Map<String, Object> user) throws SQLException {
        return service.assignments(identity(user));
    }

    @GetMapping("/{mst}/{period}")
    public JsonNode workspace(@RequestAttribute("user") Map<String, Object> user,
                              @PathVariable String mst, @PathVariable YearMonth period) throws SQLException {
        return service.workspace(scope(user, mst, period));
    }

    @PostMapping("/{mst}/{period}/{id}")
    public JsonNode change(@RequestAttribute("user") Map<String, Object> user, @PathVariable String mst,
                           @PathVariable YearMonth period, @PathVariable UUID id,
                           @RequestBody JsonNode command) throws SQLException {
        return service.change(scope(user, mst, period).put("id", id.toString()), command);
    }

    @PostMapping("/{mst}/{period}/{id}/payments")
    public JsonNode pay(@RequestAttribute("user") Map<String, Object> user, @PathVariable String mst,
                        @PathVariable YearMonth period, @PathVariable UUID id,
                        @RequestBody JsonNode payment) throws SQLException {
        return service.pay(scope(user, mst, period).put("id", id.toString()), payment);
    }

    private ObjectNode identity(Map<String, Object> user) {
        return mapper.createObjectNode().put("uid", java.util.Objects.toString(user.get("uid"), null))
                .put("username", (String) user.get("username"));
    }

    private ObjectNode scope(Map<String, Object> user, String mst, YearMonth period) {
        return identity(user).put("mst", mst).put("month", period.atDay(1).toString());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<JsonNode> invalid(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(mapper.createObjectNode().put("message",ex.getMessage()));
    }

    @ExceptionHandler(SQLException.class)
    public ResponseEntity<JsonNode> databaseError(SQLException ex) {
        String state=ex.getSQLState()==null ? "" : ex.getSQLState();
        int status=switch(state) {
            case "42501","V0403" -> 403;
            case "P0002","V0404" -> 404;
            case "22023","V0400" -> 400;
            case "23505","P0001","TBLCK","V0409" -> 409;
            default -> 500;
        };
        String message=switch(state) {
            case "23505" -> "Số hóa đơn đã tồn tại cho nhà cung cấp, ký hiệu và năm hóa đơn này.";
            case "P0001","42501","TBLCK","22023","V0400","V0403","V0404","V0409" -> PostgresErrors.message(ex, "Không thể thực hiện thao tác.");
            case "P0002" -> "Chứng từ hoặc dữ liệu danh mục không còn tồn tại.";
            default -> "Không đọc hoặc ghi được dữ liệu mua hàng.";
        };
        ObjectNode body = mapper.createObjectNode().put("message", message);
        String detail = PostgresErrors.detail(ex);
        if (detail != null && detail.startsWith("{")) {
            try {
                JsonNode parsed = mapper.readTree(detail);
                if (parsed.hasNonNull("code")) body.put("code", parsed.get("code").asText());
                if (parsed.path("issues").isArray()) body.set("issues", parsed.get("issues"));
            } catch (Exception ignored) {
                // Keep plain message body when detail is not JSON.
            }
        }
        return ResponseEntity.status(status).body(body);
    }
}
