package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.service.commerce.ProposalService;
import org.springframework.web.bind.annotation.*;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequestMapping("/api/commerce")
@RequiredArgsConstructor
public class Quotes {
    private final ProposalService service;
    private final OpsAccess ops;
    private final ObjectMapper json;

    @PostMapping("/ops/quotes")
    public JsonNode prepare(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        return service.prepare(json.createObjectNode().put("uid",ops.require(user,"sales")),input);
    }

    @PostMapping("/ops/quotes/{id}/approve")
    public JsonNode approve(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) throws SQLException {
        return service.approve(json.createObjectNode().put("uid",ops.require(user,"sales_approver")).put("id",id.toString()));
    }

    @PostMapping("/ops/quotes/{id}/withdraw")
    public JsonNode withdraw(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) throws SQLException {
        return service.withdraw(json.createObjectNode().put("uid",ops.require(user,"sales")).put("id",id.toString()));
    }

    @GetMapping("/ops/quotes")
    public JsonNode list(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return service.list(json.createObjectNode().put("uid",ops.require(user,"sales","admin")));
    }

    @PostMapping("/workspaces/{wid}/quotes/{id}/accept")
    public JsonNode accept(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable UUID id,
                           @RequestBody JsonNode input) throws SQLException {
        var scope=json.createObjectNode().put("uid",OpsAccess.uid(user)).put("wid",wid.toString()).put("id",id.toString());
        return service.accept(scope,input);
    }
}
