package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.RenumberService;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

@VoucherRuleErrors
@RestController
@RequestMapping("/api/portal/renumber")
public class RenumberController {
    private final RenumberService service;
    private final ObjectMapper mapper;

    public RenumberController(RenumberService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    private ObjectNode context(Map<String, Object> user) {
        ObjectNode scope = mapper.createObjectNode();
        scope.set("mst", mapper.valueToTree(user.get("tax_code")));
        scope.set("uid", mapper.valueToTree(user.get("uid")));
        return scope;
    }

    @PostMapping("/preview")
    public JsonNode preview(@RequestAttribute("user") Map<String, Object> user,
                            @RequestBody JsonNode input) throws SQLException {
        return service.preview(context(user), input);
    }

    @PostMapping("/{id}/submit")
    public JsonNode submit(@RequestAttribute("user") Map<String, Object> user,
                           @PathVariable UUID id,
                           @RequestBody JsonNode input) throws SQLException {
        return service.submit(context(user).put("id", id.toString()), input);
    }

    @PostMapping("/{id}/decision")
    public JsonNode decide(@RequestAttribute("user") Map<String, Object> user,
                           @PathVariable UUID id,
                           @RequestBody JsonNode input) throws SQLException {
        return service.decide(context(user).put("id", id.toString()), input);
    }

    @PostMapping("/{id}/apply")
    public JsonNode apply(@RequestAttribute("user") Map<String, Object> user,
                          @PathVariable UUID id,
                          @RequestBody JsonNode input) throws SQLException {
        return service.apply(context(user).put("id", id.toString()), input);
    }

    @GetMapping("/{id}")
    public JsonNode read(@RequestAttribute("user") Map<String, Object> user,
                         @PathVariable UUID id) throws SQLException {
        return service.read(context(user).put("id", id.toString()));
    }
}
