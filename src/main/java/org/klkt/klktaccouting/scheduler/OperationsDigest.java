package org.klkt.klktaccouting.scheduler;

import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.commerce.CashDeskService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OperationsDigest {
    private final CashDeskService service;
    @Scheduled(fixedDelayString = "${trustbook.ops-digest-ms:300000}", initialDelayString = "${trustbook.ops-digest-initial-ms:60000}")
    public void digest() throws java.sql.SQLException {
        service.digest(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode());
    }
}
