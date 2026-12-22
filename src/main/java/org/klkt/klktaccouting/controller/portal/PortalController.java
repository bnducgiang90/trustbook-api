package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.service.portal.PortalReadService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

@RestController
@RequestMapping("/api/portal")
public class PortalController {
    private final PortalReadService service;
    private final ObjectMapper mapper;

    public PortalController(PortalReadService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping("/{view}")
    public JsonNode read(@RequestAttribute("user") Map<String, Object> user, @PathVariable String view,
                         @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                         @RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "") String ref,
                         @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "25") int size,
                         @RequestParam(defaultValue = "") String kind, @RequestParam(defaultValue = "") String approval,
                         @RequestParam(defaultValue = "") String posting, @RequestParam(defaultValue = "") String invoice,
                         @RequestParam(defaultValue = "") String status,
                         @RequestParam(defaultValue = "") String role)
            throws SQLException {
        var query = mapper.createObjectNode().put("view", view).put("search", search).put("ref", ref)
                .put("page", page).put("size", size).put("kind", kind).put("approval", approval)
                .put("posting", posting).put("invoice", invoice).put("status", status).put("role", role);
        if (from != null) query.put("from", from.toString());
        if (to != null) query.put("to", to.toString());
        var result = service.read(context(user), query);
        if (result.has("error")) {
            throw new ResponseStatusException(switch (result.path("error").asText()) {
                case "scope" -> HttpStatus.FORBIDDEN;
                case "view" -> HttpStatus.NOT_FOUND;
                default -> HttpStatus.BAD_REQUEST;
            });
        }
        return result;
    }

    @GetMapping("/access/workload")
    public JsonNode workload(@RequestAttribute("user") Map<String, Object> user, @RequestParam YearMonth month)
            throws SQLException {
        var result = service.workload(context(user), mapper.createObjectNode().put("month",month.toString()));
        if (result.has("error")) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return result;
    }

    private JsonNode context(Map<String, Object> user) {
        var context = mapper.createObjectNode();
        for (String key : new String[]{"tax_code","financialYear","home_mst","uid"}) {
            if (user.containsKey(key)) context.set(key,mapper.valueToTree(user.get(key)));
        }
        return context;
    }
}
