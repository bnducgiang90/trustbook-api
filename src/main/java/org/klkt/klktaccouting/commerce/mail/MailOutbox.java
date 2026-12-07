package org.klkt.klktaccouting.commerce.mail;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Shared mail queue (spec R5.3). Call inside the business transaction: the row becomes visible to the sender
 * only after commit, and the unique event key keeps one mail per event and recipient.
 */
@Component
public class MailOutbox {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public MailOutbox(DataSource source, ObjectMapper json) {
        db = new JdbcTemplate(source);
        this.json = json;
    }

    /** Returns false when the mail was already queued under this key or the address bounced before. */
    public boolean enqueue(String key, String template, String to, Map<String, Object> data, int priority, UUID workspace, UUID order) {
        if (to == null || to.isBlank()) return false;
        String recipient = to.strip().toLowerCase(Locale.ROOT);
        String payload;
        try {
            payload = json.writeValueAsString(data == null ? Map.of() : data);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return db.update("""
            insert into commerce.mail_outbox(event_key,template,recipient,data,priority,workspace,order_id)
            select ?,?,?,?::jsonb,?,?,? where not exists(select 1 from commerce.mail_bounce b where b.email=?)
            on conflict(event_key) do nothing
            """, key, template, recipient, payload, priority, workspace, order, recipient) == 1;
    }
}
