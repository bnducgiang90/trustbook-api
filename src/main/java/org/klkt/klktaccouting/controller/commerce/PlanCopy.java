package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.service.commerce.ApprovalService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce")
public class PlanCopy {
    private final ApprovalService service;
    private final OpsAccess ops;
    private final ObjectMapper json;

    @GetMapping("/plan-copy")
    public JsonNode published() throws SQLException {
        var result=service.published(json.createObjectNode());
        if (result.isMissingNode()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Chưa có mô tả gói đã duyệt.");
        return result;
    }

    @GetMapping("/ops/plan-copy")
    public JsonNode overview(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return service.plans(json.createObjectNode().put("uid",ops.require(user,"admin","sales")));
    }

    @PostMapping("/ops/plan-copy")
    public JsonNode propose(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        var uid=ops.require(user,"admin","sales");
        String note=input.path("note").asText("").trim();
        if (note.length()<5 || note.length()>500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Ghi lý do thay đổi, từ 5 đến 500 ký tự.");
        var params=json.createObjectNode().put("uid",uid).put("note",note);
        return service.proposePlan(params.set("content",org.klkt.klktaccouting.service.commerce.PlanCopyRules.validate(input.get("content"))));
    }

    @PostMapping("/ops/plan-copy/{version}/decide")
    public JsonNode decide(@RequestAttribute("user") Map<String,Object> user,@PathVariable int version,
                           @RequestBody JsonNode input) throws SQLException {
        String uid=OpsAccess.uid(user);
        var membership=ops.require(uid,"admin","sales");
        var roles=membership.required("roles");
        return service.decidePlan(json.createObjectNode().put("uid",uid).put("version",version)
                .put("approver",OpsAccess.contains(roles,"admin") || OpsAccess.contains(roles,"sales_approver")),input);
    }
}
