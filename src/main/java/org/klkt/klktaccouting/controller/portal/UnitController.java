package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.UnitService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.Map;

@RestController
@VoucherRuleErrors
@RequestMapping("/api/portal/access")
public class UnitController {
    private final UnitService service;
    private final ObjectMapper mapper;

    public UnitController(UnitService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    private JsonNode context(Map<String,Object> user) {
        var scope = mapper.createObjectNode();
        scope.set("mst",mapper.valueToTree(user.get("tax_code")));
        scope.set("uid",mapper.valueToTree(user.get("uid")));
        return scope;
    }

    private void checked(JsonNode result) {
        if (!result.has("error")) return;
        throw switch (result.get("error").asText()) {
            case "invalid" -> new ResponseStatusException(HttpStatus.BAD_REQUEST);
            case "unknown" -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy người dùng này.");
            case "manager" -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Chỉ quản trị đơn vị được cấp hoặc thu hồi quyền.");
            case "duplicate" -> new ResponseStatusException(HttpStatus.CONFLICT,
                    "Đơn vị đã tồn tại hoặc chưa có quyền tạo.");
            case "self" -> new ResponseStatusException(HttpStatus.CONFLICT,
                    "Bạn không thể tự thu hồi quyền của mình. Nhờ một quản trị khác, hoặc dùng Chuyển quyền quản trị.");
            case "owner" -> new ResponseStatusException(HttpStatus.CONFLICT,
                    "Người này là chủ gói dịch vụ của đơn vị. Không thể thu hồi hoặc hạ quyền của chủ gói.");
            default -> new ResponseStatusException(HttpStatus.FORBIDDEN);
        };
    }

    @PostMapping("/units")
    public void create(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        checked(service.create(context(user),input));
    }

    @PostMapping("/years")
    public JsonNode addYear(@RequestAttribute("user") Map<String,Object> user,
                            @RequestBody(required = false) JsonNode input) throws SQLException {
        return service.addYear(context(user),input);
    }

    @GetMapping("/years")
    public JsonNode yearLog(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return service.yearLog(context(user));
    }

    @PutMapping("/profile")
    public void profile(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        checked(service.profile(context(user),input));
    }

    @PutMapping("/people")
    public void grant(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        checked(service.grant(context(user),input));
    }

    @DeleteMapping("/people")
    public void revoke(@RequestAttribute("user") Map<String,Object> user, @RequestParam String username) throws SQLException {
        checked(service.revoke(context(user),mapper.createObjectNode().put("username",username)));
    }
}
