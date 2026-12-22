package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.CostService;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

@VoucherRuleErrors
@RestController
@RequestMapping("/api/portal/stock")
public class CostController {
    private final CostService service;
    private final ObjectMapper mapper;

    public CostController(CostService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    private ObjectNode context(Map<String, Object> user) {
        ObjectNode scope = mapper.createObjectNode();
        scope.set("mst", mapper.valueToTree(user.get("tax_code")));
        scope.set("uid", mapper.valueToTree(user.get("uid")));
        if (user.get("financialYear") != null) scope.set("year", mapper.valueToTree(user.get("financialYear")));
        return scope;
    }

    @GetMapping("/cost-reference")
    public JsonNode reference(@RequestAttribute("user") Map<String, Object> user,
                              @RequestParam String warehouse,
                              @RequestParam String itemId,
                              @RequestParam(required = false) String account,
                              @RequestParam(required = false) LocalDate date) throws SQLException {
        ObjectNode query = mapper.createObjectNode().put("warehouse", warehouse).put("itemId", itemId);
        if (account != null) query.put("account", account);
        if (date != null) query.put("date", date.toString());
        return service.reference(context(user), query);
    }

    @PostMapping("/cost-runs/preview")
    public JsonNode preview(@RequestAttribute("user") Map<String, Object> user,
                            @RequestBody JsonNode input) throws SQLException {
        return service.preview(context(user), input);
    }

    @PostMapping("/cost-runs/{id}/apply")
    public JsonNode apply(@RequestAttribute("user") Map<String, Object> user,
                          @PathVariable UUID id,
                          @RequestBody JsonNode input) throws SQLException {
        return service.apply(context(user).put("id", id.toString()), input);
    }

    @GetMapping("/cost-runs/{id}")
    public JsonNode read(@RequestAttribute("user") Map<String, Object> user,
                         @PathVariable UUID id,
                         @RequestParam(defaultValue = "1") int page,
                         @RequestParam(defaultValue = "30") int size) throws SQLException {
        return service.read(context(user).put("id", id.toString()).put("page", page).put("size", size));
    }
}
