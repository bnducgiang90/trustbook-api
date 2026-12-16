package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.PartnerMergeService;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.Map;

/** FEAT-PARTNER-MERGE-01: suggestions, preview, merge and undo (SPEC 5.2). */
@VoucherRuleErrors
@RestController
@RequestMapping("/api/portal/partner-merges")
public class PartnerMergeController {
    private final PartnerMergeService service;
    private final ObjectMapper mapper;

    public PartnerMergeController(PartnerMergeService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping
    public JsonNode list(@RequestAttribute("user") Map<String,Object> user,
                         @RequestParam(defaultValue = "suggested") String tab,
                         @RequestParam(defaultValue = "") String search,
                         @RequestParam(defaultValue = "1") int page,
                         @RequestParam(defaultValue = "25") int size) throws SQLException {
        var query = mapper.createObjectNode().put("tab", tab).put("search", search).put("page", page).put("size", size);
        return service.list(context(user), query);
    }

    @PostMapping("/preview")
    public JsonNode preview(@RequestAttribute("user") Map<String,Object> user,
                            @RequestBody JsonNode input) throws SQLException {
        return service.preview(context(user), input);
    }

    @PostMapping
    public JsonNode merge(@RequestAttribute("user") Map<String,Object> user,
                          @RequestBody JsonNode input) throws SQLException {
        return service.merge(context(user), input);
    }

    @PostMapping("/{id}/undo")
    public JsonNode undo(@RequestAttribute("user") Map<String,Object> user, @PathVariable String id,
                         @RequestBody JsonNode input) throws SQLException {
        return service.undo(context(user), mapper.createObjectNode().put("id", id), input);
    }

    private ObjectNode context(Map<String,Object> user) {
        var scope = mapper.createObjectNode();
        scope.set("mst", mapper.valueToTree(user.get("tax_code")));
        scope.set("uid", mapper.valueToTree(user.get("uid")));
        return scope;
    }
}
