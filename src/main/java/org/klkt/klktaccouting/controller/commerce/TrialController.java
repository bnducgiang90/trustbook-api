package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.service.commerce.TrialService;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RestController
public class TrialController {
    private final TrialService service;
    private final OpsAccess ops;
    private final ObjectMapper mapper;

    public TrialController(TrialService service, OpsAccess ops, ObjectMapper mapper) {
        this.service = service;
        this.ops = ops;
        this.mapper = mapper;
    }

    private ObjectNode scope(Map<String, Object> user, UUID wid) {
        return mapper.createObjectNode()
                .put("wid", wid.toString())
                .put("uid", Objects.toString(user.get("uid"), null));
    }

    @PostMapping("/api/commerce/workspaces/{wid}/trial/extension")
    public ResponseEntity<JsonNode> extend(@RequestAttribute("user") Map<String, Object> user,
                                           @PathVariable UUID wid,
                                           @RequestBody JsonNode input) throws SQLException {
        JsonNode result = service.extend(scope(user, wid), input);
        int status = result.path("http_status").asInt(200);
        ObjectNode body = result.deepCopy();
        body.remove("http_status");
        return ResponseEntity.status(status).body(body);
    }

    @PostMapping("/api/commerce/workspaces/{wid}/trial/plan")
    public JsonNode changePlan(@RequestAttribute("user") Map<String, Object> user,
                               @PathVariable UUID wid,
                               @RequestBody JsonNode input) throws SQLException {
        return service.changePlan(scope(user, wid), input);
    }

    @GetMapping("/api/commerce/workspaces/{wid}/trial/progress")
    public JsonNode progress(@RequestAttribute("user") Map<String, Object> user,
                             @PathVariable UUID wid) throws SQLException {
        return service.progress(scope(user, wid));
    }

    @PostMapping("/api/commerce/workspaces/{wid}/trial/sample")
    public JsonNode sample(@RequestAttribute("user") Map<String, Object> user,
                           @PathVariable UUID wid,
                           @RequestBody(required = false) JsonNode input) throws SQLException {
        return service.sample(scope(user, wid), input);
    }

    @GetMapping("/api/commerce/ops/trial-extensions")
    public JsonNode opsList(@RequestAttribute("user") Map<String, Object> user,
                            @RequestParam(required = false) String state) throws SQLException {
        String staffUid = ops.require(user, "ops", "ops_approver", "admin");
        ObjectNode ctx = mapper.createObjectNode().put("uid", staffUid);
        if (state != null && !state.isBlank()) ctx.put("state", state.strip().toLowerCase());
        return service.opsListExtensions(ctx);
    }

    @PostMapping("/api/commerce/ops/trial-extensions/{id}/decide")
    public JsonNode opsDecide(@RequestAttribute("user") Map<String, Object> user,
                              @PathVariable UUID id,
                              @RequestBody JsonNode input) throws SQLException {
        String staffUid = ops.require(user, "ops", "ops_approver", "admin");
        ObjectNode ctx = mapper.createObjectNode().put("id", id.toString()).put("uid", staffUid);
        return service.opsDecideExtension(ctx, input);
    }
}
