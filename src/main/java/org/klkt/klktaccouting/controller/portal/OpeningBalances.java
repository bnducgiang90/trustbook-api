package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.OpeningService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import org.klkt.klktaccouting.core.text.OpeningColumns;
import org.springframework.http.ResponseEntity;
import java.util.Map;

@RestController
@VoucherRuleErrors
@RequestMapping("/api/portal/opening")
public class OpeningBalances {
    private final OpeningService opening;

    public OpeningBalances(OpeningService opening) {
        this.opening = opening;
    }

    private ObjectNode scope(Map<String,Object> user) {
        if (!(user.get("tax_code") instanceof String mst) || mst.isBlank() || user.get("uid") == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var out = JsonNodeFactory.instance.objectNode().put("mst",mst).put("uid",user.get("uid").toString());
        Object fy = user.get("financialYear");
        if (fy != null && fy.toString().matches("[1-9][0-9]{3}")) {
            out.put("year", Integer.parseInt(fy.toString()));
        }
        return out;
    }

    private String tab(String tab) {
        if (!OpeningColumns.TABS.contains(tab)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return tab;
    }

    @GetMapping
    public JsonNode state(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return opening.state(scope(user));
    }

    @GetMapping("/{tab}/columns")
    public JsonNode columns(@PathVariable String tab) {
        return OpeningColumns.spec(tab(tab));
    }

    @GetMapping("/{tab}/export")
    public JsonNode export(@RequestAttribute("user") Map<String,Object> user, @PathVariable String tab) throws SQLException {
        return opening.export(scope(user).put("tab",tab(tab)));
    }

    @PostMapping("/{tab}/import")
    public ResponseEntity<JsonNode> save(@RequestAttribute("user") Map<String,Object> user,
            @PathVariable String tab, @RequestBody JsonNode input) throws SQLException {
        var result = checked(opening.save(scope(user).put("tab",tab(tab)),input));
        return ResponseEntity.status(result.required("issues").isEmpty() ? 200 : 422).body(result);
    }

    @PostMapping("/lock")
    public JsonNode lock(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        try {
            return checked(opening.change(scope(user).put("locked",true)));
        } catch (IllegalStateException conflict) {
            if (!conflict.getMessage().startsWith("Chưa chốt được: ")) throw conflict;
            throw new ResponseStatusException(HttpStatus.CONFLICT,conflict.getMessage());
        }
    }

    @PostMapping("/unlock")
    public JsonNode unlock(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        return checked(opening.change(scope(user).put("locked",false).put("reason",input.path("reason").asText(""))));
    }

    private JsonNode checked(JsonNode result) {
        if (!result.has("error")) return result;
        throw switch (result.get("error").asText()) {
            case "managerLock" -> new ResponseStatusException(HttpStatus.FORBIDDEN,"Chỉ quản trị đơn vị chốt được số dư đầu kỳ.");
            case "managerUnlock" -> new ResponseStatusException(HttpStatus.FORBIDDEN,"Chỉ quản trị đơn vị mở lại được số dư đầu kỳ.");
            case "closed" -> new ResponseStatusException(HttpStatus.CONFLICT,"Số dư đầu kỳ đã chốt. Quản trị đơn vị cần mở lại trước khi sửa.");
            case "locked" -> new ResponseStatusException(HttpStatus.CONFLICT,"Số dư đầu kỳ vừa được chốt.");
            case "open" -> new ResponseStatusException(HttpStatus.CONFLICT,"Số dư đầu kỳ đang mở.");
            case "limit" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mỗi lần ghi tối đa 5000 dòng.");
            case "reason" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Ghi lý do mở lại, từ 5 đến 500 ký tự.");
            default -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Chưa có dòng nào.");
        };
    }
}
