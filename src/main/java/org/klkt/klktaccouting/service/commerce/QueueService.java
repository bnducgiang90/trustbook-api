package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.integration.mail.MailSender;
import org.klkt.klktaccouting.repository.commerce.QueueRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "trustbook.service-mail", havingValue = "true", matchIfMissing = true)
@Transactional(rollbackFor = SQLException.class)
public class QueueService {
    private final QueueRepository repository;
    private final MailSender sender;

    public JsonNode cleanup(JsonNode params) {
        try {
            return repository.cleanup(params).get(0).required("cleaned");
        } catch (SQLException error) {
            throw new IllegalStateException("Mail cleanup failed",error);
        }
    }

    public JsonNode quota(JsonNode params) {
        try {
            return repository.quota(params).get(0).required("cap");
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot count mail",error);
        }
    }

    // Hold the SKIP LOCKED row through delivery and commit each message independently.
    public JsonNode deliver(JsonNode params) {
        try {
            var rows = repository.next(params);
            if (rows.isEmpty()) return BooleanNode.FALSE;
            var result = sender.deliverOne(rows.get(0));
            return repository.finish(result).get(0).required("changed");
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot process mail queue",error);
        }
    }
}
