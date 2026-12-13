package org.klkt.klktaccouting.controller.catalog;

import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.catalog.CateService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.Map;

@RestController
@RequestMapping("/api/dm/accounts")
@RequiredArgsConstructor
public class AccountLookupController {
    private final CateService service;


    @GetMapping
    public JsonNode catalog(@RequestAttribute("user") Map<String, Object> user) throws SQLException {
        String mst = taxCode(user);
        return service.accounts(JsonNodeFactory.instance.objectNode().put("mst",mst));
    }

    @GetMapping("/details")
    public JsonNode details(@RequestAttribute("user") Map<String, Object> user,
                                             @RequestParam String code) throws SQLException {
        return service.details(JsonNodeFactory.instance.objectNode().put("mst",taxCode(user)).put("code",code));
    }

    private String taxCode(Map<String, Object> user) {
        if (user.get("tax_code") instanceof String mst && !mst.isBlank()) {
            return mst;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Phiên đăng nhập thiếu mã số thuế");
    }
}
