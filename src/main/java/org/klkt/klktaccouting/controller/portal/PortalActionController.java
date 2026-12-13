package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.service.portal.PortalActionService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/portal")
public class PortalActionController {
    private final ObjectMapper mapper;
    private final PortalActionService service;

    public PortalActionController(ObjectMapper mapper, PortalActionService service) {
        this.mapper = mapper;
        this.service = service;
    }

    private ObjectNode context(Map<String,Object> user) {
        var context = mapper.createObjectNode();
        context.set("mst",mapper.valueToTree(user.get("tax_code")));
        context.set("uid",mapper.valueToTree(user.get("uid")));
        context.set("home",mapper.valueToTree(user.getOrDefault("home_mst",user.get("tax_code"))));
        return context;
    }

    private JsonNode checked(JsonNode result) {
        if (!result.has("error")) return result;
        throw new ResponseStatusException(switch (result.get("error").asText()) {
            case "scope" -> HttpStatus.FORBIDDEN;
            case "missing" -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.BAD_REQUEST;
        });
    }

    @GetMapping("/access/units")
    public JsonNode units(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return service.units(context(user));
    }

    @GetMapping("/access/people")
    public JsonNode people(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return checked(service.people(context(user)));
    }

    @GetMapping("/access/periods")
    public JsonNode periods(@RequestAttribute("user") Map<String,Object> user, @RequestParam int year) throws SQLException {
        return checked(service.periods(context(user).put("year",year)));
    }

    @PostMapping("/inbox/draft")
    public JsonNode draft(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode key) throws SQLException {
        return checked(service.draft(context(user),key));
    }

    @PostMapping("/shares")
    public JsonNode share(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        return checked(service.share(context(user),input));
    }

    @GetMapping("/shares/mine")
    public JsonNode mine(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return checked(service.mine(context(user)));
    }

    @GetMapping("/shares/{id}")
    public JsonNode shared(@RequestAttribute("user") Map<String,Object> user, @PathVariable UUID id) throws SQLException {
        return checked(service.shared(context(user).put("id",id.toString())));
    }

    @DeleteMapping("/shares/{id}")
    public void revoke(@RequestAttribute("user") Map<String,Object> user, @PathVariable UUID id) throws SQLException {
        checked(service.revoke(context(user).put("id",id.toString())));
    }
}
