package org.klkt.klktaccouting.commerce.mail;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.klkt.klktaccouting.commerce.VietQr;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.*;

/**
 * Sends the mail queue (spec R5.3, R6.4). Codes (priority 1 and 2) are polled every 2 seconds, the rest every 15.
 * Temporary failures retry after 1, 5, 15 and 60 minutes for up to 24 hours; a rejected address stops at once
 * and is remembered in mail_bounce. Replaces ServiceMail.
 */
@Component("mailQueueSender")
@ConditionalOnProperty(name = "trustbook.service-mail", havingValue = "true", matchIfMissing = true)
public class MailSender {
    private static final Logger LOG = LoggerFactory.getLogger(MailSender.class);
    private static final Set<String> WITH_QR = Set.of("E05", "E06", "E09");
    private final JdbcTemplate db;
    private final JavaMailSender mail;
    private final BrevoMail brevo;
    private final MailTemplates templates;
    private final MailModels models;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final String from, fromName, replyTo;
    private final int dailyLimit;
    private final List<String> allow;
    private final byte[] logo;
    private volatile Instant lastCleanup = Instant.EPOCH;
    private volatile boolean warned;

    public MailSender(DataSource source, ObjectProvider<JavaMailSender> mail, MailTemplates templates, MailModels models, ObjectMapper json,
                      PlatformTransactionManager transactions,
                      @Value("${trustbook.mail.from:}") String from,
                      @Value("${trustbook.mail.from-name:TrustBook Cloud}") String fromName,
                      @Value("${trustbook.mail.reply-to:}") String replyTo,
                      @Value("${trustbook.mail.daily-limit:500}") int dailyLimit,
                      @Value("${trustbook.mail.allow:}") String allow,
                      @Value("${spring.mail.host:}") String smtpHost,
                      BrevoMail brevo) {
        db = new JdbcTemplate(source);
        // Without SPRING_MAIL_HOST Spring creates no JavaMailSender; the queue then waits instead of failing the start.
        // application.yaml keeps an empty spring.mail.host as a place to fill in, and Spring still builds a sender for it.
        this.mail = smtpHost == null || smtpHost.isBlank() ? null : mail.getIfAvailable();
        this.brevo = brevo;
        this.templates = templates;
        this.models = models;
        this.json = json;
        tx = new TransactionTemplate(transactions);
        this.from = from;
        this.fromName = fromName;
        this.replyTo = replyTo;
        this.dailyLimit = Math.max(1, dailyLimit);
        this.allow = rules(allow);
        try (var in = getClass().getResourceAsStream("/mail/logo.png")) {
            logo = in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
            db.update("delete from commerce.rate_event where at<now()-interval '2 days'");
            db.update("delete from portal_v2.login_failure where at<now()-interval '2 days'");
            db.update("delete from portal_v2.action_code where expires<now()-interval '1 day'");
        }
    }

    /** R6.4: from 95% of the daily limit only priority 3 and above is sent; from 80% operations is told once a day. */
    int allowedPriority() {
        long sent = db.queryForObject("select count(*) from commerce.mail_outbox where state='sent' and sent_at>now()-interval '24 hours'", Long.class);
        if (sent * 100 >= dailyLimit * 80L) {
            db.update("""
                insert into commerce.ops_log(actor,action,ref,detail)
                select 'system','mail.quota',to_char(now() at time zone 'Asia/Ho_Chi_Minh','YYYY-MM-DD'),jsonb_build_object('sent',?::bigint,'limit',?::int)
                where not exists(select 1 from commerce.ops_log where action='mail.quota' and ref=to_char(now() at time zone 'Asia/Ho_Chi_Minh','YYYY-MM-DD'))
                """, sent, dailyLimit);
        }
        return sent * 100 >= dailyLimit * 95L ? 3 : 32767;
    }

    /** The sender and the chosen transport (SMTP host or Brevo key) are set; otherwise mail stays queued until they are. */
    boolean configured() {
        if (from == null || from.isBlank()) return false;
        return brevo != null && brevo.enabled() ? brevo.ready() : mail != null;
    }

    void deliver(int minPriority, int maxPriority) {
        if (!configured()) {
            if (!warned) {
                warned = true;
                LOG.warn("Mail queue is waiting: TRUSTBOOK_MAIL_FROM or the transport (SPRING_MAIL_HOST, or TRUSTBOOK_BREVO_API_KEY with brevo) is not set");
            }
            return;
        }
        try {
            int cap = Math.min(maxPriority, allowedPriority());
            if (cap < minPriority) return;
            // One transaction per mail: a sent mail is marked sent at once, whatever happens to the next one.
            for (int i = 0; i < 20; i++) {
                Boolean more = tx.execute(status -> {
                    var rows = db.queryForList("""
                        select id,event_key,template,recipient,data::text as data,attempts,created_at from commerce.mail_outbox
                        where state='queued' and next_attempt<=now() and priority between ? and ?
                        order by priority,next_attempt,id limit 1 for update skip locked
                        """, minPriority, cap);
                    if (rows.isEmpty()) return false;
                    deliverOne(rows.get(0));
                    return true;
                });
                if (!Boolean.TRUE.equals(more)) break;
            }
        } catch (RuntimeException e) {
            LOG.warn("Mail queue run failed ({})", e.getClass().getSimpleName());
        }
    }

    private void deliverOne(Map<String, Object> row) {
        long id = ((Number) row.get("id")).longValue();
        String template = (String) row.get("template"), recipient = (String) row.get("recipient");
        if (!allowed(recipient, allow)) {
            db.update("update commerce.mail_outbox set state='skipped',last_error='not in trustbook.mail.allow',data=data-'code' where id=?", id);
            return;
        }
        if (!db.queryForList("select 1 from commerce.mail_bounce where email=?", recipient).isEmpty()) {
            db.update("update commerce.mail_outbox set state='skipped',last_error='bounced earlier' where id=?", id);
            return;
        }
        Map<String, Object> data;
        Map<String, Object> model;
        MailTemplates.Rendered rendered;
        try {
            data = json.readValue((String) row.get("data"), new TypeReference<>() {});
            model = models.build(template, recipient, data);
            if (model == null) {
                db.update("update commerce.mail_outbox set state='skipped',data=data-'code' where id=?", id);
                return;
            }
            rendered = templates.render(template, model);
        } catch (RuntimeException | IOException e) {
            LOG.warn("Mail {} {} could not be rendered ({})", id, template, e.getClass().getSimpleName());
            db.update("update commerce.mail_outbox set state='failed',last_error=? where id=?", "render: " + e.getClass().getSimpleName(), id);
            return;
        }
        try {
            byte[] qr = WITH_QR.contains(template) && model.get("qr") != null ? VietQr.png(model.get("qr").toString(), 440) : null;
            MailTemplates.Attachment file = model.get("attachment") instanceof MailTemplates.Attachment a ? a : null;
            String messageId;
            if (brevo != null && brevo.enabled()) {
                messageId = brevo.send(recipient, from, fromName, replyTo, rendered, qr, file);
            } else {
                MimeMessage message = compose(mail.createMimeMessage(), recipient, new InternetAddress(from, fromName, "UTF-8"), replyTo, rendered, logo, qr, file);
                mail.send(message);
                messageId = message.getMessageID();
            }
            db.update("update commerce.mail_outbox set state='sent',sent_at=now(),attempts=attempts+1,message_id=?,last_error=null,data=data-'code' where id=?",
                messageId, id);
        } catch (BrevoMail.Failure e) {
            if (e.permanent()) {
                db.update("update commerce.mail_outbox set state='failed',attempts=attempts+1,last_error=?,data=data-'code' where id=?", e.getMessage(), id);
            } else {
                retry(id, row, e.getMessage());
            }
        } catch (MailException | jakarta.mail.MessagingException | java.io.UnsupportedEncodingException e) {
            failed(id, recipient, row, e);
        }
    }

    private void failed(long id, String recipient, Map<String, Object> row, Exception error) {
        Integer code = smtpCode(error);
        String root = rootName(error);
        String summary = error.getClass().getSimpleName() + (code == null ? "" : " " + code)
            + (root.equals(error.getClass().getSimpleName()) ? "" : " (" + root + ")");
        if (code != null && (code == 550 || code == 551 || code == 553) && addressRejected(error)) {
            db.update("insert into commerce.mail_bounce(email,reason) values(?,?) on conflict(email) do update set reason=excluded.reason,at=now()",
                recipient, summary);
            db.update("update commerce.mail_outbox set state='failed',attempts=attempts+1,last_error=?,data=data-'code' where id=?", summary, id);
            return;
        }
        retry(id, row, summary);
    }

    /** Temporary failure: try again after 1, 5, 15 and then every 60 minutes, and give up 24 hours after queueing. */
    private void retry(long id, Map<String, Object> row, String summary) {
        int attempts = ((Number) row.get("attempts")).intValue() + 1;
        int minutes = switch (attempts) { case 1 -> 1; case 2 -> 5; case 3 -> 15; default -> 60; };
        db.update("""
            update commerce.mail_outbox set attempts=attempts+1,last_error=?,
              next_attempt=now()+(?*interval '1 minute'),
              state=case when created_at<now()-interval '24 hours' then 'failed' else 'queued' end,
              data=case when created_at<now()-interval '24 hours' then data-'code' else data end
            where id=?
            """, summary, minutes, id);
    }

    /**
     * multipart/related with the text and HTML alternatives and the inline images. Each image carries a file name
     * next to its Content-ID: Gmail does not resolve cid: links of nameless inline parts and shows a broken image.
     */
    static MimeMessage compose(MimeMessage message, String to, InternetAddress sender, String replyTo, MailTemplates.Rendered rendered,
                               byte[] logo, byte[] qr) throws jakarta.mail.MessagingException {
        return compose(message, to, sender, replyTo, rendered, logo, qr, null);
    }

    static MimeMessage compose(MimeMessage message, String to, InternetAddress sender, String replyTo, MailTemplates.Rendered rendered,
                               byte[] logo, byte[] qr, MailTemplates.Attachment file) throws jakarta.mail.MessagingException {
        // With a file the root becomes multipart/mixed so every client lists it; the images stay in the related part.
        var helper = new MimeMessageHelper(message, file == null ? MimeMessageHelper.MULTIPART_MODE_RELATED
            : MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED, "UTF-8");
        helper.setTo(to);
        helper.setFrom(sender);
        if (replyTo != null && !replyTo.isBlank()) helper.setReplyTo(replyTo);
        helper.setSubject(rendered.subject());
        helper.setText(rendered.text(), rendered.html());
        if (logo != null) inline(helper, "logo", "trustbook-logo.png", logo);
        if (qr != null) inline(helper, "qr", "ma-qr-chuyen-khoan.png", qr);
        if (file != null) helper.addAttachment(file.name(), new jakarta.mail.util.ByteArrayDataSource(file.content(), file.contentType()));
        return message;
    }

    private static void inline(MimeMessageHelper helper, String id, String name, byte[] png) throws jakarta.mail.MessagingException {
        var part = new jakarta.mail.internet.MimeBodyPart();
        part.setDisposition(jakarta.mail.internet.MimeBodyPart.INLINE);
        part.setContentID("<" + id + ">");
        part.setDataHandler(new jakarta.activation.DataHandler(new jakarta.mail.util.ByteArrayDataSource(png, "image/png")));
        part.setFileName(name);
        helper.getMimeMultipart().addBodyPart(part);
    }

    /** Comma separated addresses or @domains; empty means every recipient. */
    static List<String> rules(String value) {
        if (value == null || value.isBlank()) return List.of();
        return Arrays.stream(value.split(",")).map(r -> r.strip().toLowerCase(Locale.ROOT)).filter(r -> !r.isEmpty()).toList();
    }
    /**
     * A test server connected to a real mailbox (Gmail on UAT) sends only to the listed people, so synthetic
     * addresses of the test scenarios never leave the machine. Production leaves the list empty.
     */
    static boolean allowed(String recipient, List<String> rules) {
        if (rules.isEmpty()) return true;
        String r = recipient.toLowerCase(Locale.ROOT);
        return rules.stream().anyMatch(rule -> rule.startsWith("@") ? r.endsWith(rule) : r.equals(rule));
    }

    /** Walks the cause chain, including nested SendFailedException, for an SMTP return code. */
    static Integer smtpCode(Throwable error) {
        var seen = new HashSet<Throwable>();
        var queue = new ArrayDeque<Throwable>();
        queue.add(error);
        while (!queue.isEmpty()) {
            Throwable t = queue.poll();
            if (t == null || !seen.add(t)) continue;
            try {
                var method = t.getClass().getMethod("getReturnCode");
                Object value = method.invoke(t);
                if (value instanceof Integer i && i > 0) return i;
            } catch (ReflectiveOperationException ignored) {
                // Not an SMTP exception.
            }
            causes(t, queue);
        }
        return null;
    }
    /** Next errors to inspect: the cause, a nested SMTP exception, failed messages. ArrayDeque refuses nulls. */
    private static void causes(Throwable t, ArrayDeque<Throwable> queue) {
        var next = new ArrayList<Throwable>();
        next.add(t.getCause());
        if (t instanceof jakarta.mail.MessagingException m) next.add(m.getNextException());
        if (t instanceof org.springframework.mail.MailSendException s) next.addAll(s.getFailedMessages().values());
        for (Throwable n : next) if (n != null) queue.add(n);
    }

    /** Class name of the deepest cause, for example ConnectException when a host blocks the SMTP port. */
    static String rootName(Throwable error) {
        Throwable t = error;
        var seen = new HashSet<Throwable>();
        while (seen.add(t)) {
            var queue = new ArrayDeque<Throwable>();
            causes(t, queue);
            if (queue.isEmpty()) break;
            t = queue.poll();
        }
        return t.getClass().getSimpleName();
    }

    static boolean addressRejected(Throwable error) {
        var seen = new HashSet<Throwable>();
        var queue = new ArrayDeque<Throwable>();
        queue.add(error);
        while (!queue.isEmpty()) {
            Throwable t = queue.poll();
            if (t == null || !seen.add(t)) continue;
            if (t.getClass().getSimpleName().equals("SMTPAddressFailedException")) return true;
            causes(t, queue);
        }
        return false;
    }
}
