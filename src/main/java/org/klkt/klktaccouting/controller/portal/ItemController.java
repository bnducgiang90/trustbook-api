package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.ItemService;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

@VoucherRuleErrors
@RestController
@RequestMapping("/api/portal")
public class ItemController {
    private final ItemService service;
    private final ObjectMapper mapper;

    public ItemController(ItemService service, ObjectMapper mapper) {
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

    @GetMapping("/items")
    public JsonNode search(@RequestAttribute("user") Map<String, Object> user,
                           @RequestParam(required = false) String warehouse,
                           @RequestParam(required = false) LocalDate date,
                           @RequestParam(defaultValue = "") String q,
                           @RequestParam(defaultValue = "1") int page,
                           @RequestParam(defaultValue = "30") int size) throws SQLException {
        ObjectNode query = mapper.createObjectNode().put("q", q).put("page", page).put("size", size);
        if (warehouse != null) query.put("warehouse", warehouse);
        if (date != null) query.put("date", date.toString());
        return service.search(context(user), query);
    }

    @PostMapping("/items")
    public JsonNode create(@RequestAttribute("user") Map<String, Object> user,
                           @RequestBody JsonNode input) throws SQLException {
        return service.create(context(user), input);
    }

    @PutMapping("/item-openings/{warehouse}/{itemId}")
    public JsonNode saveOpening(@RequestAttribute("user") Map<String, Object> user,
                                @PathVariable String warehouse,
                                @PathVariable UUID itemId,
                                @RequestBody JsonNode input) throws SQLException {
        return service.saveOpening(context(user).put("warehouse", warehouse).put("itemId", itemId.toString()), input);
    }
}
