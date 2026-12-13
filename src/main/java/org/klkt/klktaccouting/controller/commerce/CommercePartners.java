package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.commerce.SignupService;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce")
public class CommercePartners {
    private final SignupService service;
    private final ObjectMapper mapper;

    @GetMapping("/tax/{tax}")
    public JsonNode lookup(@PathVariable String tax) {
        if (!tax.matches("[0-9]{10}(-?[0-9]{3})?")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"MST cần 10 hoặc 13 chữ số.");
        var record=service.find(mapper.getNodeFactory().textNode(tax));
        var result=mapper.createObjectNode().put("found",!record.isNull());
        if (!record.isNull()) result.set("record",record);
        return result;
    }

    @GetMapping("/channels")
    public JsonNode channels() {
        return service.channels(mapper.createObjectNode());
    }

    @PostMapping("/workspaces/{wid}/orders/{id}/gateway")
    public JsonNode checkout(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable UUID id)
            throws SQLException {
        var result=service.checkout(mapper.createObjectNode().put("uid",OpsAccess.uid(user)).put("wid",wid.toString()).put("id",id.toString()));
        if (result.isMissingNode()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        if (result.isNull()) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        return result;
    }

    @PostMapping("/signup/orders")
    public JsonNode place(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        var scope=mapper.createObjectNode().put("uid",OpsAccess.uid(user)).put("trial",false);
        return service.create(service.prepare(scope,input));
    }
}
