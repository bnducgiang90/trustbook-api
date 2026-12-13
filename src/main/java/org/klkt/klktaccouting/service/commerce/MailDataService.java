package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.commerce.MailRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = SQLException.class)
public class MailDataService {
    private final MailRepository repository;

    public JsonNode lookup(JsonNode params) {
        try {
            return repository.lookup(params);
        } catch (SQLException error) {
            throw new IllegalStateException("Database operation failed", error);
        }
    }

    public JsonNode enqueue(JsonNode params) {
        try {
            return repository.enqueue(params).get(0).required("queued");
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot queue mail", error);
        }
    }
}
