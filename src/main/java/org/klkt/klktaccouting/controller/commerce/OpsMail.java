package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.service.commerce.OperationsMailService;
import org.springframework.web.bind.annotation.*;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce/ops/mail")
public class OpsMail {
    private final OperationsMailService mail;
    private final OpsAccess ops;
    private final ObjectMapper mapper;

    private JsonNode scope(Map<String,Object> user,boolean admin,UUID order) {
        String uid=admin?ops.require(user,"admin"):ops.require(user,"admin","ops","finance");
        return mapper.createObjectNode().put("uid",uid).put("order",Objects.toString(order,null));
    }

    @GetMapping("/templates")
    public JsonNode list(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return mail.list(scope(user,true,null));
    }

    @PostMapping("/preview")
    public JsonNode preview(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        return mail.preview(scope(user,true,null),input);
    }

    @PostMapping("/test")
    public JsonNode test(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        return mail.test(scope(user,true,null),input);
    }

    @GetMapping("/status")
    public JsonNode status(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return mail.status(scope(user,false,null));
    }

    @GetMapping("/orders/{orderId}")
    public JsonNode history(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID orderId) throws SQLException {
        return mail.history(scope(user,false,orderId));
    }

    @PostMapping("/orders/{orderId}/resend")
    public JsonNode resend(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID orderId,@RequestBody JsonNode input) throws SQLException {
        return mail.resend(scope(user,false,orderId),input);
    }
}
