package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.service.portal.InvoiceReceiptService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

@RestController
public class InvoiceConnections {
    private final InvoiceReceiptService service;
    private final ObjectMapper mapper;

    public InvoiceConnections(InvoiceReceiptService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    private ObjectNode context(Map<String,Object> user) {
        var scope = mapper.createObjectNode();
        scope.set("mst",mapper.valueToTree(user.get("tax_code")));
        scope.set("uid",mapper.valueToTree(user.get("uid")));
        return scope;
    }

    private JsonNode checked(JsonNode result) {
        if (!result.has("error")) return result;
        throw switch (result.get("error").asText()) {
            case "scope" -> new ResponseStatusException(HttpStatus.FORBIDDEN,result.path("reason").asText(null));
            case "unauthorized" -> new ResponseStatusException(HttpStatus.UNAUTHORIZED);
            case "invoice" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Kiểm tra MST, số, ký hiệu, ngày và tổng tiền trên hóa đơn.");
            case "lines" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Hóa đơn vượt giới hạn dòng chi tiết.");
            case "conflict" -> new ResponseStatusException(HttpStatus.CONFLICT,
                    "Trùng mã hóa đơn nhưng khác nội dung. Đối chiếu với bản đã nhận.");
            default -> new ResponseStatusException(HttpStatus.BAD_REQUEST);
        };
    }

    @GetMapping("/api/portal/connections/list")
    public JsonNode list(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return checked(service.list(context(user)));
    }

    @PostMapping("/api/portal/connections/keys")
    public JsonNode create(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input)
            throws SQLException {
        return checked(service.create(context(user),input));
    }

    @DeleteMapping("/api/portal/connections/keys/{id}")
    public void revoke(@RequestAttribute("user") Map<String,Object> user, @PathVariable UUID id) throws SQLException {
        checked(service.revoke(context(user).put("id",id.toString())));
    }

    @PostMapping("/api/portal/inbox/import")
    public JsonNode receive(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode invoice)
            throws SQLException {
        return checked(service.receive(context(user),invoice));
    }

    @PostMapping("/api/integrations/invoices")
    public JsonNode receiveExternal(@RequestHeader(value="Authorization",defaultValue="") String auth,
                                    @RequestBody JsonNode invoice) throws SQLException {
        if (!auth.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return checked(service.receiveFromConnection(mapper.createObjectNode().put("key",auth.substring(7)),invoice));
    }
}
