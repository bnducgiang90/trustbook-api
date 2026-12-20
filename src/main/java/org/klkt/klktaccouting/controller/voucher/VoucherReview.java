package org.klkt.klktaccouting.controller.voucher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.service.portal.VoucherService;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/portal/voucher-reviews")
public class VoucherReview {
    private final VoucherService service;
    private final ObjectMapper mapper;

    public VoucherReview(VoucherService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    private ObjectNode context(Map<String,Object> user) {
        var scope = mapper.createObjectNode();
        scope.set("mst",mapper.valueToTree(user.get("tax_code")));
        scope.set("uid",mapper.valueToTree(user.get("uid")));
        scope.set("year",mapper.valueToTree(user.get("financialYear")));
        return scope;
    }

    @GetMapping
    public JsonNode queue(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return service.queue(context(user));
    }

    @PostMapping
    public JsonNode submit(@RequestAttribute("user") Map<String,Object> user,
                           @RequestBody JsonNode input) throws SQLException {
        return service.submit(context(user),input);
    }

    @PutMapping("/assignment")
    public void assign(@RequestAttribute("user") Map<String,Object> user,
                       @RequestBody JsonNode input) throws SQLException {
        service.assign(context(user),input);
    }

    @PutMapping("/period")
    public void period(@RequestAttribute("user") Map<String,Object> user,
                       @RequestBody JsonNode input) throws SQLException {
        service.period(context(user),input);
    }

    @PostMapping("/{id}/invoice")
    public JsonNode invoice(@RequestAttribute("user") Map<String,Object> user, @PathVariable UUID id,
                            @RequestBody JsonNode input) throws SQLException {
        return service.invoice(context(user).put("id",id.toString()),input);
    }

    @PostMapping("/{id}/reopen")
    public JsonNode reopen(@RequestAttribute("user") Map<String,Object> user, @PathVariable UUID id,
                           @RequestBody JsonNode input) throws SQLException {
        return service.reopen(context(user).put("id",id.toString()),input);
    }

    @PostMapping("/{id}")
    public JsonNode decide(@RequestAttribute("user") Map<String,Object> user, @PathVariable UUID id,
                           @RequestBody JsonNode input) throws SQLException {
        return service.decide(context(user).put("id",id.toString()),input);
    }
}
