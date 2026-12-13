package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.service.commerce.ProviderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequestMapping("/api/commerce")
@RequiredArgsConstructor
public class CommercialOperations {
    private final ProviderService service;
    private final ObjectMapper mapper;
    @Value("${TRUSTBOOK_INVOICE_KEY:}") private String invoiceKey;

    @PostMapping("/consultation")
    public JsonNode consult(@RequestBody JsonNode input) throws SQLException {
        return service.create(mapper.createObjectNode(),input);
    }

    @PostMapping("/workspaces/{wid}/requests")
    public JsonNode request(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,
                            @RequestBody JsonNode input) throws SQLException {
        return service.create(mapper.createObjectNode().put("uid",OpsAccess.uid(user)).put("wid",wid.toString()),input);
    }

    @PostMapping("/workspaces/{wid}/requests/{id}")
    public JsonNode updateCase(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,
                               @PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        var scope=mapper.createObjectNode().put("uid",OpsAccess.uid(user)).put("wid",wid.toString()).put("id",id.toString());
        return service.transition(scope,input);
    }

    private void authorize(String key){
        if(invoiceKey.length()<32 || !MessageDigest.isEqual(invoiceKey.getBytes(StandardCharsets.UTF_8),key.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    @GetMapping("/invoice-feed")
    public JsonNode invoices(@RequestHeader(value="X-Invoice-Key",defaultValue="") String key) throws SQLException {
        authorize(key);
        return service.invoices(mapper.createObjectNode());
    }

    @PutMapping(value="/invoice-feed/{id}",params="action=replace")
    public void replace(@RequestHeader(value="X-Invoice-Key",defaultValue="") String key,@PathVariable UUID id,
                        @RequestBody JsonNode input) throws SQLException {
        authorize(key);
        service.replace(mapper.createObjectNode().put("id",id.toString()),input);
    }

    @PutMapping("/invoice-feed/{id}")
    public void confirm(@RequestHeader(value="X-Invoice-Key",defaultValue="") String key,@PathVariable UUID id,
                        @RequestBody JsonNode input) throws SQLException {
        authorize(key);
        service.confirm(mapper.createObjectNode().put("id",id.toString()),input);
    }
}
