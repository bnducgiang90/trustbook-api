package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.service.portal.NoticeService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.Map;

@RestController
@RequestMapping("/api/portal/notices")
public class CustomerNotices {
    private final NoticeService notices;

    public CustomerNotices(NoticeService notices) {
        this.notices = notices;
    }

    private ObjectNode scope(Map<String,Object> user) {
        if (user.get("uid") == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return JsonNodeFactory.instance.objectNode().put("uid",user.get("uid").toString());
    }

    @GetMapping
    public JsonNode list(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return notices.list(scope(user));
    }

    @PostMapping("/read")
    public JsonNode read(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return notices.read(scope(user));
    }

    @PutMapping("/muted")
    public JsonNode mute(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        if (!input.isObject() || (input.hasNonNull("groups") && !input.get("groups").isArray())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var result = notices.mute(scope(user),input);
        if (result.has("error")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Nhóm thông báo không hợp lệ.");
        return result;
    }
}
