package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.commerce.RateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = SQLException.class)
public class RateService {
    private final RateRepository repository;

    public JsonNode hit(JsonNode params) {
        try {
            return repository.hit(params).get(0).required("allowed");
        } catch (SQLException error) {
            throw new IllegalStateException("Database operation failed", error);
        }
    }
}
