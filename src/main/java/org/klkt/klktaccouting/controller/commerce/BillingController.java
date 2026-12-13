package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.service.commerce.BillingService;
import org.springframework.web.bind.annotation.*;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce")
public class BillingController {
    private final BillingService service;
    private final org.klkt.klktaccouting.service.commerce.OrderService orders;
    private final ObjectMapper mapper;

    private ObjectNode scope(Map<String,Object> user) {
        return mapper.createObjectNode().put("uid",OpsAccess.uid(user));
    }

    @GetMapping("/pending")
    public JsonNode pending(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return service.pending(scope(user));
    }

    @GetMapping("/unit-status")
    public JsonNode unitStatus(@RequestAttribute("user") Map<String,Object> user,@RequestParam String mst) throws SQLException {
        return service.status(scope(user).put("mst",mst));
    }

    @GetMapping("/terms/{version}")
    public JsonNode terms(@PathVariable String version) throws SQLException {
        return service.terms(mapper.createObjectNode().put("version",version));
    }

    @GetMapping("/catalog")
    public JsonNode catalog() throws SQLException {
        return service.catalog(mapper.createObjectNode());
    }

    @GetMapping("/workspaces")
    public JsonNode spaces(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return service.spaces(scope(user));
    }

    @PostMapping("/workspaces")
    public JsonNode create(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        return service.create(scope(user).set("name",input.get("name")));
    }

    @GetMapping("/workspaces/{wid}")
    public JsonNode billing(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid) throws SQLException {
        return service.billing(scope(user).put("wid",wid.toString()));
    }

    @PostMapping("/workspaces/{wid}/notices/read")
    public JsonNode read(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid) throws SQLException {
        return service.mark(scope(user).put("wid",wid.toString()));
    }

    @DeleteMapping("/workspaces/{wid}/orders/{id}")
    public void cancel(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable UUID id) throws SQLException {
        service.cancel(scope(user).put("wid",wid.toString()).put("id",id.toString()));
    }

    @PostMapping("/workspaces/{wid}/orders")
    public JsonNode place(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@RequestBody JsonNode input) {
        return orders.place(scope(user).put("wid",wid.toString()),input);
    }

    @PostMapping("/workspaces/{wid}/units")
    public void unit(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@RequestBody JsonNode input) {
        orders.setup(scope(user).put("wid",wid.toString()),input);
    }
}
