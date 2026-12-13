package org.klkt.klktaccouting.service.auth;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.auth.AuthRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = SQLException.class)
public class LoginService {
    private final AuthRepository repository;

    public JsonNode identity(JsonNode params) throws SQLException {
        return repository.identity(params).path(0);
    }

    public JsonNode failures(JsonNode params) throws SQLException {
        return repository.failures(params).required(0);
    }

    public JsonNode failed(JsonNode params) throws SQLException {
        return repository.failed(params).required(0);
    }

    public JsonNode succeeded(JsonNode params) throws SQLException {
        return repository.succeeded(params).required(0);
    }
}
