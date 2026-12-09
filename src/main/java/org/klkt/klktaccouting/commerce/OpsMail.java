package org.klkt.klktaccouting.commerce;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.commerce.mail.MailModels;
import org.klkt.klktaccouting.commerce.mail.MailOutbox;
import org.klkt.klktaccouting.commerce.mail.MailTemplates;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.util.*;

/**
 * Mail in the operations console (spec R5.2.7, R5.3.5, R6.7): template preview with sample data, a test mail to the
 * operator's own address, the queue status against the daily limit, and the mail history of one order with resend.
 */
@RestController
@RequestMapping("/api/commerce/ops/mail")
public class OpsMail {
    private static final Set<String> RESENDABLE = Set.of("E05", "E10", "E14");
    private final JdbcTemplate db;
    private final OpsAccess ops;
    private final MailTemplates templates;
    private final MailModels models;
    private final MailOutbox outbox;
    private final ObjectMapper json;
    private final int dailyLimit;

    public OpsMail(DataSource source, OpsAccess ops, MailTemplates templates, MailModels models, MailOutbox outbox, ObjectMapper json,
                   @Value("${trustbook.mail.daily-limit:500}") int dailyLimit) {
        db = new JdbcTemplate(source);
        this.ops = ops;
        this.templates = templates;
        this.models = models;
        this.outbox = outbox;
        this.json = json;
        this.dailyLimit = dailyLimit;
    }

    private String role(Map<String, Object> user, String... roles) { return ops.require(user, roles); }
    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
    private static String template(Map<String, Object> in) {
        String code = in == null ? "" : Objects.toString(in.get("template"), "");
        if (!MailTemplates.CODES.contains(code)) throw CommerceService.bad("Chọn mẫu thư.");
        return code;
    }

    @GetMapping("/templates")
    public Object list(@RequestAttribute("user") Map<String, Object> user) {
        role(user, "admin");
        return MailTemplates.CATALOG;
    }

    @PostMapping("/preview")
    public Object preview(@RequestAttribute("user") Map<String, Object> user, @RequestBody Map<String, Object> in) {
        role(user, "admin");
        var rendered = templates.render(template(in), models.sample(template(in)));
        var out = new LinkedHashMap<String, Object>();
        out.put("subject", rendered.subject());
        out.put("preheader", rendered.preheader());
        out.put("html", rendered.html());
        out.put("text", rendered.text());
        return out;
    }

    /**
     * Test mail to the operator's own address, or to the address typed in the console (M8: a real Gmail or Outlook
     * inbox). With "all" every template is queued. The allow list of the sender still applies.
     */
    @Transactional
    @PostMapping("/test")
    public Object test(@RequestAttribute("user") Map<String, Object> user, @RequestBody Map<String, Object> in) {
        String uid = role(user, "admin");
        boolean all = in != null && Boolean.TRUE.equals(in.get("all"));
        List<String> codes = all ? MailTemplates.CATALOG.stream().map(MailTemplates.Info::code).toList() : List.of(template(in));
        String typed = in == null ? "" : Objects.toString(in.get("to"), "").strip();
        String email;
        if (!typed.isEmpty()) email = Registration.email(typed);
        else {
            var rows = db.queryForList("select email from public.k_users where u_id=? and coalesce(email,'')<>''", uid);
            if (rows.isEmpty()) throw CommerceService.bad("Tài khoản vận hành chưa có email. Nhập địa chỉ nhận thư thử.");
            email = rows.get(0).get("email").toString();
        }
        // The sample model is rebuilt at send time from the template code only.
        for (String code : codes) outbox.enqueue("test-" + UUID.randomUUID(), code, email, Map.of("sample", true), 2, null, null);
        ops.log(uid, "mail.test", all ? "all" : codes.get(0), write(Map.of("to", email, "count", codes.size())));
        return Map.of("to", email, "state", "queued", "count", codes.size());
    }

    @GetMapping("/status")
    public Object status(@RequestAttribute("user") Map<String, Object> user) {
        role(user, "admin", "ops", "finance");
        var row = db.queryForMap("""
            select count(*) filter (where state='sent' and sent_at>now()-interval '24 hours') as sent,
                   count(*) filter (where state='queued') as queued,
                   count(*) filter (where state='failed' and created_at>now()-interval '7 days') as failed
            from commerce.mail_outbox
            """);
        var last = db.queryForList("""
            select last_error,coalesce(sent_at,next_attempt,created_at) as at,template from commerce.mail_outbox
            where last_error is not null order by id desc limit 1
            """);
        var out = new LinkedHashMap<String, Object>(row);
        out.put("dailyLimit", dailyLimit);
        out.put("lastError", last.isEmpty() ? null : last.get(0).get("last_error"));
        out.put("lastErrorAt", last.isEmpty() ? null : last.get(0).get("at"));
        out.put("lastErrorTemplate", last.isEmpty() ? null : last.get(0).get("template"));
        return out;
    }

    @GetMapping("/orders/{orderId}")
    public Object history(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID orderId) {
        role(user, "admin", "ops", "finance");
        return db.queryForList("""
            select id,template,recipient,state,attempts,created_at,sent_at,last_error,event_key like '%:resend:%' as resend
            from commerce.mail_outbox where order_id=? order by id
            """, orderId);
    }

    @Transactional
    @PostMapping("/orders/{orderId}/resend")
    public Object resend(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID orderId, @RequestBody Map<String, Object> in) {
        String uid = role(user, "admin", "ops", "finance");
        String code = template(in);
        if (!RESENDABLE.contains(code)) throw CommerceService.bad("Chỉ gửi lại được thư đơn hàng, thanh toán thành công và hóa đơn.");
        var originals = db.queryForList("""
            select distinct on (recipient) event_key,recipient,data::text as data,priority,workspace from commerce.mail_outbox
            where order_id=? and template=? and event_key not like '%:resend:%' order by recipient,id desc
            """, orderId, code);
        if (originals.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Đơn chưa có thư mẫu này để gửi lại.");
        int queued = 0;
        for (var o : originals) {
            String base = o.get("event_key").toString();
            long n = db.queryForObject("select count(*) from commerce.mail_outbox where event_key like ?", Long.class, base + ":resend:%") + 1;
            Map<String, Object> data;
            try {
                data = json.readValue(o.get("data").toString(), new com.fasterxml.jackson.core.type.TypeReference<>() {});
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
            if (outbox.enqueue(base + ":resend:" + n, code, o.get("recipient").toString(), data, 3, (UUID) o.get("workspace"), orderId)) queued++;
        }
        ops.log(uid, "mail.resend", orderId.toString(), write(Map.of("template", code, "count", queued)));
        return Map.of("queued", queued);
    }
}
