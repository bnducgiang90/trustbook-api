package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.service.commerce.ProvisioningService;
import org.klkt.klktaccouting.service.commerce.SettlementService;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@RestController
@RequestMapping("/api/commerce")
public class CommerceController {
    private final SettlementService service;
    private final String settlementKey;
    private final ProvisioningService provisioning;
    public CommerceController(SettlementService service,ProvisioningService provisioning,@Value("${TRUSTBOOK_SETTLEMENT_KEY:}") String settlementKey) {
        this.service=service;
        this.provisioning=provisioning;
        this.settlementKey=settlementKey;
    }
    // Inbound adapter for an authenticated bank/gateway reconciler. Never distribute its key to web clients.
    @PostMapping("/settlements")
    public JsonNode settled(@RequestHeader(value="X-Settlement-Key",defaultValue="") String key,@RequestBody JsonNode input) throws java.sql.SQLException {
        if(settlementKey.length()<32 || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),settlementKey.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var result=service.receive(input);
        if ("allocated".equals(result.path("state").asText())) {
            provisioning.afterReceipt(input);
        }
        return result;
    }
}
