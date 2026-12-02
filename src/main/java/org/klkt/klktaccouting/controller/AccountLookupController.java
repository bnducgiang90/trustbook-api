package org.klkt.klktaccouting.controller;

import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.CateRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/dm/accounts")
@RequiredArgsConstructor
public class AccountLookupController {
    private final CateRepository repository;

    public record Catalog(String mst, List<Map<String, Object>> items) {}

    @GetMapping
    public Catalog catalog(@RequestAttribute("user") Map<String, Object> user) throws SQLException {
        String mst = taxCode(user);
        return new Catalog(mst, repository.accounts(mst));
    }

    @GetMapping("/details")
    public List<Map<String, Object>> details(@RequestAttribute("user") Map<String, Object> user,
                                             @RequestParam String code) throws SQLException {
        return repository.accountDetails(taxCode(user), code);
    }

    private String taxCode(Map<String, Object> user) {
        if (user.get("tax_code") instanceof String mst && !mst.isBlank()) {
            return mst;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Phiên đăng nhập thiếu mã số thuế");
    }
}
