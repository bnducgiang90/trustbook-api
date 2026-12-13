package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.repository.portal.AccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@Transactional(rollbackFor = SQLException.class)
public class SessionService {
    private final AccountRepository accounts;

    public SessionService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    public JsonNode revoked(JsonNode params) throws SQLException {
        return accounts.revoked(params).required(0).required("revoked");
    }

    public JsonNode end(JsonNode params) throws SQLException {
        return accounts.end(params).required(0);
    }
}
