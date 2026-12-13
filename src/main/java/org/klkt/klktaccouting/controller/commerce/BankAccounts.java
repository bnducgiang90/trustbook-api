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
@RequestMapping("/api/commerce/ops/bank-accounts")
public class BankAccounts {
    private final ApprovalService service;
    private final OpsAccess ops;
    private final ObjectMapper json;

    @GetMapping
    public JsonNode overview(@RequestAttribute("user") Map<String, Object> user) throws SQLException {
        return service.banks(json.createObjectNode().put("uid",ops.require(user,"admin","ops_approver")));
    }

    private static String field(String value, int max) {
        if (value == null || value.isBlank() || value.length()>max)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Kiểm tra trường bắt buộc.");
        return value.strip();
    }

    public static JsonNode validate(JsonNode in) {
        if (in == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thiếu thông tin tài khoản.");
        String bin = Objects.toString(in.path("bin").asText(null), "").strip();
        String account = Objects.toString(in.path("accountNo").asText(null), "").replaceAll("[\\s.-]", "");
        if (!bin.matches("[0-9]{6}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã BIN ngân hàng gồm 6 chữ số theo danh sách NAPAS.");
        if (!account.matches("[0-9A-Za-z]{4,19}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số tài khoản gồm 4 đến 19 chữ hoặc số.");
        String holder = field(in.path("holder").asText(null), 120);
        String bank = field(in.path("bankName").asText(null), 120);
        String note = Objects.toString(in.path("note").asText(null), "").strip();
        if (note.length() < 5 || note.length() > 500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ghi lý do đổi tài khoản, từ 5 đến 500 ký tự.");
        return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("bin",bin)
                .put("account",account).put("holder",holder).put("bank",bank).put("note",note);
    }

    @PostMapping
    public JsonNode propose(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        var uid = ops.require(user,"admin");
        return service.proposeBank(json.createObjectNode().put("uid",uid),validate(input));
    }

    @PostMapping("/{id}/decide")
    public JsonNode decide(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,
                           @RequestBody JsonNode input) throws SQLException {
        var uid=ops.require(user,"admin","ops_approver");
        return service.decideBank(json.createObjectNode().put("uid",uid).put("id",id.toString()),input);
    }
}
