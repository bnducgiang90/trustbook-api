package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.service.portal.PortalUserService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.Map;

@RestController
public class PortalUserAdmin {
    private final PortalUserService users;
    private final ObjectMapper mapper;

    public PortalUserAdmin(PortalUserService users, ObjectMapper mapper) {
        this.users = users;
        this.mapper = mapper;
    }

    @PostMapping("/api/portal/access/users")
    public void create(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        provision(user,input);
    }

    @PostMapping("/api/auth/register")
    public ResponseEntity<String> register(@RequestAttribute("user") Map<String,Object> user,
                                           @RequestBody JsonNode request) throws SQLException {
        if (!request.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        ObjectNode input = request.deepCopy();
        input.set("name",request.has("fullname") ? request.get("fullname") : request.get("username"));
        provision(user,input);
        return ResponseEntity.status(HttpStatus.CREATED).body("User registered successfully");
    }

    private void provision(Map<String,Object> user, JsonNode input) throws SQLException {
        var context = mapper.createObjectNode();
        context.set("mst",mapper.valueToTree(user.get("tax_code")));
        context.set("uid",mapper.valueToTree(user.get("uid")));
        var result = users.create(context,input);
        if (result.has("error")) {
            throw switch (result.get("error").asText()) {
                case "scope" -> new ResponseStatusException(HttpStatus.FORBIDDEN);
                case "invalid" -> new ResponseStatusException(HttpStatus.BAD_REQUEST);
                default -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "Tên đăng nhập đã có hoặc tài khoản chưa có quyền tạo.");
            };
        }
    }
}
