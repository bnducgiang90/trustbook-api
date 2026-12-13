package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.service.portal.OnboardingService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.Map;

@RestController
@RequestMapping("/api/portal/onboarding")
public class PortalOnboarding {
    private final OnboardingService onboarding;

    public PortalOnboarding(OnboardingService onboarding) {
        this.onboarding = onboarding;
    }

    private ObjectNode scope(Map<String,Object> user) {
        if (!(user.get("tax_code") instanceof String mst) || mst.isBlank() || user.get("uid") == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return JsonNodeFactory.instance.objectNode().put("mst",mst).put("uid",user.get("uid").toString());
    }

    @GetMapping
    public JsonNode state(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return onboarding.state(scope(user));
    }

    @PostMapping("/steps/{step}")
    public JsonNode mark(@RequestAttribute("user") Map<String,Object> user, @PathVariable String step) throws SQLException {
        var result = onboarding.mark(scope(user).put("step",step));
        if (result.has("error")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return result;
    }

    @PostMapping("/seed-catalog")
    public JsonNode seed(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        var result = onboarding.seed(scope(user));
        if (!result.has("error")) return result;
        throw switch (result.path("error").asText()) {
            case "manager" -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Chỉ quản trị đơn vị được sửa hệ thống tài khoản và số dư đầu kỳ. Nhờ quản trị đơn vị thực hiện.");
            case "exists" -> new ResponseStatusException(HttpStatus.CONFLICT,
                    "Đơn vị đã có hệ thống tài khoản. Danh mục mẫu chỉ nạp cho sổ chưa có tài khoản nào.");
            default -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Danh mục mẫu chưa sẵn sàng. Liên hệ bộ phận hỗ trợ.");
        };
    }
}
