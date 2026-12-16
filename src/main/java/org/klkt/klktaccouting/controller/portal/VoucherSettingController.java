package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.VoucherSettingService;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.Map;

@VoucherRuleErrors
@RestController
@RequestMapping("/api/portal/settings/vouchers")
public class VoucherSettingController {
    private final VoucherSettingService service;
    private final ObjectMapper mapper;

    public VoucherSettingController(VoucherSettingService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping
    public JsonNode get(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return service.get(context(user));
    }

    @PutMapping
    public JsonNode save(@RequestAttribute("user") Map<String,Object> user,
                         @RequestBody JsonNode input) throws SQLException {
        return service.save(context(user), input);
    }

    private ObjectNode context(Map<String,Object> user) {
        var scope = mapper.createObjectNode();
        scope.set("mst", mapper.valueToTree(user.get("tax_code")));
        scope.set("uid", mapper.valueToTree(user.get("uid")));
        return scope;
    }
}
