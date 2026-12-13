package org.klkt.klktaccouting.scheduler;

import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.commerce.ProvisioningService;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@RequiredArgsConstructor
public class Provisioning {
    private final ProvisioningService service;

    @Scheduled(fixedDelayString="${trustbook.provisioning-delay-ms:30000}",initialDelayString="${trustbook.provisioning-initial-ms:30000}")
    public void retry() throws java.sql.SQLException {
        service.retry(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode());
    }
}
