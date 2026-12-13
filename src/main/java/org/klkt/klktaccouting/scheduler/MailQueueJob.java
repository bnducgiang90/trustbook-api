package org.klkt.klktaccouting.scheduler;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.integration.mail.MailSender;
import org.klkt.klktaccouting.service.commerce.QueueService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@ConditionalOnProperty(name = "trustbook.service-mail", havingValue = "true", matchIfMissing = true)
public class MailQueueJob {
    private static final Logger LOG = LoggerFactory.getLogger(MailQueueJob.class);
    private final QueueService service;
    private final MailSender sender;
    private final ObjectMapper mapper;
    private final int dailyLimit;
    private volatile Instant lastCleanup = Instant.EPOCH;
    private volatile boolean warned;

    public MailQueueJob(QueueService service, MailSender sender, ObjectMapper mapper,
                        @Value("${trustbook.mail.daily-limit:500}") int dailyLimit) {
        this.service = service;
        this.sender = sender;
        this.mapper = mapper;
        this.dailyLimit = Math.max(1,dailyLimit);
    }

    @Scheduled(fixedDelayString = "${trustbook.mail-code-poll-ms:2000}")
    public void urgent() {
        deliver(1, 2);
    }

    @Scheduled(fixedDelayString = "${trustbook.mail-poll-ms:15000}")
    public void rest() {
        deliver(3, 32767);
        if (lastCleanup.isBefore(Instant.now().minusSeconds(3600))) {
            lastCleanup = Instant.now();
            service.cleanup(mapper.createObjectNode());
        }
    }

    void deliver(int minPriority, int maxPriority) {
        if (!sender.configured()) {
            if (!warned) {
                warned = true;
                LOG.warn("Mail queue is waiting: TRUSTBOOK_MAIL_FROM or the transport (SPRING_MAIL_HOST, or TRUSTBOOK_BREVO_API_KEY with brevo) is not set");
            }
            return;
        }
        try {
            int cap = Math.min(maxPriority, service.quota(mapper.createObjectNode().put("limit",dailyLimit)).asInt());
            if (cap < minPriority) return;
            // One transaction per mail: a sent mail is marked sent at once, whatever happens to the next one.
            for (int i = 0; i < 20; i++) {
                if (!service.deliver(mapper.createObjectNode().put("min",minPriority).put("max",cap)).asBoolean()) break;
            }
        } catch (RuntimeException e) {
            LOG.warn("Mail queue run failed ({})", e.getClass().getSimpleName());
        }
    }

}
