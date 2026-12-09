package org.klkt.klktaccouting.commerce.mail;

import org.klkt.klktaccouting.commerce.CompanyInfo;
import org.klkt.klktaccouting.commerce.VietQr;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Builds the model of a mail at send time: the queued data holds ids, the rest is read fresh from the database,
 * so a mail sent after a retry shows the order as it is now. Returns null when the mail is no longer useful
 * (order closed, renewal reminder for an end date that changed, "paid" folded into "ready").
 */
@Component
public class MailModels {
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm, dd/MM/yyyy").withZone(ZONE);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZONE);
    static final Map<String, String> REJECT_REASONS = Map.of(
        "not_received", "Chúng tôi chưa thấy khoản tiền này trên sao kê.",
        "amount_mismatch", "Số tiền nhận được khác số tiền bạn đã khai.",
        "memo_missing", "Giao dịch không có nội dung TB... nên chưa đối chiếu được.",
        "other", "");
    static final Map<String, String> ROLES = Map.of("owner", "Chủ không gian", "billing", "Quản lý thanh toán",
        "viewer", "Xem hóa đơn", "member", "Kế toán đơn vị");

    private final JdbcTemplate db;
    private final CompanyInfo company;
    private final String origin;

    public MailModels(DataSource source, CompanyInfo company, @Value("${KLKT_V2_WEB_ORIGIN:http://localhost:9528}") String origin) {
        db = new JdbcTemplate(source);
        this.company = company;
        this.origin = origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
    }

    public static String money(long value) {
        String digits = Long.toString(Math.abs(value));
        var out = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) out.append('.');
            out.append(digits.charAt(i));
        }
        return (value < 0 ? "(" + out + " đ)" : out + " đ");
    }
    public static String time(Object value) {
        Instant at = instant(value);
        return at == null ? "" : TIME.format(at);
    }
    public static String date(Object value) {
        Instant at = instant(value);
        return at == null ? "" : DATE.format(at);
    }
    static Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Timestamp t) return t.toInstant();
        if (value instanceof Instant i) return i;
        if (value instanceof OffsetDateTime o) return o.toInstant();
        if (value instanceof java.sql.Date d) return d.toLocalDate().atStartOfDay(ZONE).toInstant();
        if (value instanceof LocalDate d) return d.atStartOfDay(ZONE).toInstant();
        String text = value.toString();
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeException e) {
            return LocalDate.parse(text).atStartOfDay(ZONE).toInstant();
        }
    }
    static long number(Object value) {
        return value == null ? 0 : ((Number) value).longValue();
    }
    static String enc(Object value) {
        return URLEncoder.encode(String.valueOf(value), StandardCharsets.UTF_8);
    }
    static String cycle(Object months) {
        long m = number(months);
        return m == 0 ? "giữ hạn hiện tại" : m + " tháng";
    }

    public String origin() { return origin; }

    public Map<String, Object> companyMap() {
        var c = new LinkedHashMap<String, Object>();
        c.put("name", company.name());
        c.put("taxCode", company.taxCode());
        c.put("address", company.address());
        c.put("hotline", company.hotline());
        c.put("supportEmail", company.supportEmail());
        c.put("hours", company.hours());
        c.put("sla", company.sla());
        return c;
    }

    /** Opens the books of a unit: signs in when needed, selects the unit and lands on the dashboard (spec P2). */
    public String bookLink(Object mst) {
        return origin + "/#/vao-so/" + enc(mst);
    }

    public String serviceLink(Object workspace, Object order, String tab) {
        var link = new StringBuilder(origin).append("/#/portal/service");
        String sep = "?";
        if (workspace != null) { link.append(sep).append("workspace=").append(enc(workspace)); sep = "&"; }
        if (order != null) { link.append(sep).append("order=").append(enc(order)); sep = "&"; }
        if (tab != null) link.append(sep).append("tab=").append(tab);
        return link.toString();
    }

    private Map<String, Object> base(String recipient) {
        var model = new HashMap<String, Object>();
        String name = null;
        if (recipient != null) {
            var rows = db.queryForList("select fullname from public.k_users where lower(email)=? and coalesce(fullname,'')<>'' order by id limit 1", recipient);
            if (!rows.isEmpty()) name = String.valueOf(rows.get(0).get("fullname"));
        }
        model.put("name", name == null || name.isBlank() ? "bạn" : name.strip());
        model.put("email", recipient);
        model.put("company", companyMap());
        model.put("vars", new HashMap<String, Object>());
        return model;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> vars(Map<String, Object> model) {
        return (Map<String, Object>) model.get("vars");
    }

    /** Order details as shown in mail. */
    Map<String, Object> order(Object id) {
        if (id == null) return null;
        var rows = db.queryForList("""
            select o.*,w.name as workspace_name,w.ends as workspace_ends from commerce.orders o
            join commerce.workspace w on w.id=o.workspace where o.id=?::uuid
            """, id.toString());
        if (rows.isEmpty()) return null;
        var o = rows.get(0);
        long total = number(o.get("total")), allocated = number(o.get("allocated"));
        var out = new LinkedHashMap<String, Object>();
        out.put("id", o.get("id").toString());
        out.put("workspace", o.get("workspace").toString());
        out.put("workspaceName", o.get("workspace_name"));
        out.put("code", o.get("transfer_code"));
        out.put("plan", o.get("plan"));
        out.put("cycle", cycle(o.get("months")));
        out.put("total", money(total));
        out.put("allocated", money(allocated));
        out.put("left", money(total - allocated));
        out.put("leftValue", total - allocated);
        out.put("expires", time(o.get("expires")));
        out.put("bank", o.get("bank_name"));
        out.put("account", o.get("bank_account"));
        out.put("holder", o.get("beneficiary"));
        out.put("bin", o.get("bank_bin"));
        out.put("state", o.get("state"));
        out.put("buyer", o.get("buyer_name"));
        out.put("periodStart", o.get("period_start") == null ? "" : date(o.get("period_start")));
        out.put("periodEnd", o.get("period_end") == null ? "" : date(o.get("period_end")));
        out.put("active", o.get("period_start") != null);
        out.put("units", o.get("units"));
        out.put("seats", o.get("seats"));
        out.put("paidAt", time(o.get("paid_at")));
        return finish(out);
    }

    /** Combined display strings, so templates need no string concatenation inside fragment calls. */
    static Map<String, Object> finish(Map<String, Object> out) {
        out.put("planCycle", out.get("plan") + ", " + out.get("cycle"));
        out.put("period", out.get("periodStart") + " đến " + out.get("periodEnd"));
        out.put("limits", out.get("units") + " đơn vị kế toán, " + out.get("seats") + " người dùng");
        return out;
    }

    private void putQr(Map<String, Object> model, Map<String, Object> order, long amount) {
        Object bin = order.get("bin");
        if (bin == null || amount <= 0) return;
        try {
            model.put("qrAlt", "Mã QR chuyển khoản đơn " + order.get("code"));
            model.put("qr", VietQr.payload(bin.toString(), String.valueOf(order.get("account")).replaceAll("[^0-9A-Za-z]", ""),
                amount, String.valueOf(order.get("code"))));
        } catch (IllegalArgumentException e) {
            // Without a valid BIN or account the mail still carries the transfer details as text.
        }
    }

    private static String suffix(Object eventKey, String prefix) {
        String key = String.valueOf(eventKey);
        return key.startsWith(prefix) ? key.substring(prefix.length()) : "";
    }

    /** The model for a queued mail, or null when the mail should be skipped. */
    public Map<String, Object> build(String template, String recipient, Map<String, Object> data) {
        if (Boolean.TRUE.equals(data.get("sample"))) {
            var sample = sample(template);
            sample.put("email", recipient);
            return sample;
        }
        var model = base(recipient);
        var v = vars(model);
        Object eventKey = data.get("eventKey");
        Object workspace = data.get("workspace");
        Map<String, Object> order = order(data.get("order"));
        if (order != null) {
            model.put("order", order);
            v.put("code", order.get("code"));
            v.put("plan", order.get("plan"));
            model.put("link", serviceLink(order.get("workspace"), order.get("id"), "orders"));
        } else if (workspace != null) {
            model.put("link", serviceLink(workspace, null, null));
        }
        switch (template) {
            case "E01", "E02" -> {
                Object code = data.get("code");
                if (code == null) return null;
                model.put("code", code);
                v.put("code", code);
            }
            case "E03" -> {
                String plan = Objects.toString(data.get("plan"), "");
                long months = number(data.get("months"));
                boolean chosen = Set.of("Mini", "Basic", "Pro", "Partner").contains(plan);
                model.put("plan", chosen ? plan : "");
                model.put("cycle", chosen && months > 0 ? months + " tháng" : "");
                model.put("planChoice", chosen ? plan + (months > 0 ? ", " + months + " tháng" : "") : "Chọn gói và chu kỳ phù hợp");
                String link = origin + "/#/portal/service";
                if (chosen) link += "?plan=" + enc(plan) + (months > 0 ? "&months=" + months : "");
                model.put("link", link);
            }
            case "E04" -> model.put("at", time(data.getOrDefault("at", Instant.now().toString())));
            case "E05", "E06" -> {
                if (order == null || !Set.of("pending", "confirming").contains(String.valueOf(order.get("state")))) return null;
                if ("E06".equals(template) && (!"pending".equals(order.get("state")) || number(order.get("leftValue")) <= 0
                    || !money(0).equals(order.get("allocated")) || hasClaim(order.get("id")))) return null;
                putQr(model, order, number(order.get("leftValue")));
            }
            case "E07" -> {
                if (order == null || !"expired".equals(order.get("state"))) return null;
                model.put("link", serviceLink(order.get("workspace"), null, "orders"));
            }
            case "E08" -> {
                var claim = row("select amount,paid_at,bank from commerce.payment_claim where id=?::uuid", suffix(eventKey, "claim-"));
                if (order == null || claim == null) return null;
                model.put("claimAmount", money(number(claim.get("amount"))));
                model.put("claimAt", time(claim.get("paid_at")));
            }
            case "E09" -> {
                var entry = row("select amount from commerce.payment_entry where id=?::uuid", suffix(eventKey, "partial-"));
                if (order == null || entry == null) return null;
                model.put("received", money(number(entry.get("amount"))));
                if (!Set.of("pending", "confirming").contains(String.valueOf(order.get("state")))) return null;
                putQr(model, order, number(order.get("leftValue")));
            }
            case "E10" -> {
                if (order == null) return null;
                if (String.valueOf(eventKey).startsWith("paid-") && exists(
                    "select 1 from commerce.notice where order_id=?::uuid and event_key like 'ready-%'", order.get("id"))) return null;
                var receipt = row("""
                    select reference,source from commerce.receipt where order_id=?::uuid and state='allocated'
                    order by received_at desc limit 1
                    """, order.get("id"));
                model.put("reference", receipt == null ? "" : receipt.get("reference"));
                model.put("link", serviceLink(order.get("workspace"), order.get("id"), "units"));
                // A renewal of a workspace that already has books goes straight to them.
                var books = db.queryForList("select mst from commerce.unit where workspace=?::uuid order by mst limit 2", order.get("workspace").toString());
                model.put("hasBook", books.size() == 1);
                if (books.size() == 1) model.put("bookLink", bookLink(books.get(0).get("mst")));
            }
            case "E11" -> {
                var claim = row("select reject_code,reject_message,amount from commerce.payment_claim where id=?::uuid", suffix(eventKey, "claim-rejected-"));
                if (order == null || claim == null) return null;
                String reason = REJECT_REASONS.getOrDefault(Objects.toString(claim.get("reject_code"), "other"), "");
                model.put("reason", reason);
                model.put("message", Objects.toString(claim.get("reject_message"), ""));
                model.put("claimAmount", money(number(claim.get("amount"))));
            }
            case "E12", "E13" -> {
                String id = suffix(eventKey, "book-request-");
                if (id.isEmpty()) id = suffix(eventKey, "book-approved-");
                if (id.isEmpty()) id = suffix(eventKey, "book-declined-");
                if (id.length() > 36) id = id.substring(0, 36);
                var unit = row("select workspace,mst,name,opened,status,evidence,decline_code from commerce.unit_request where id=?::uuid", id);
                if (unit == null) return null;
                model.put("unit", unit.get("name"));
                model.put("mst", unit.get("mst"));
                model.put("opened", date(unit.get("opened")));
                boolean approved = String.valueOf(eventKey).startsWith("book-approved-");
                model.put("approved", approved);
                model.put("reason", declineReason(unit.get("decline_code"), unit.get("evidence")));
                if ("E13".equals(template)) model.put("variant", approved ? "approved" : "declined");
                v.put("unit", unit.get("name"));
                model.put("link", approved ? bookLink(unit.get("mst")) : serviceLink(unit.get("workspace"), null, "units"));
            }
            case "E14" -> {
                if (order == null) return null;
                var invoice = row("""
                    select i.reference,i.issued_at,i.lookup_url,i.series,i.number,i.lookup_code,f.name as file_name,f.content_type,f.content
                    from commerce.invoice_request i left join commerce.invoice_file f on f.id=i.file_id where i.order_id=?::uuid
                    """, order.get("id"));
                if (invoice == null || invoice.get("reference") == null) return null;
                model.put("invoice", invoice.get("reference"));
                model.put("series", Objects.toString(invoice.get("series"), ""));
                model.put("number", Objects.toString(invoice.get("number"), ""));
                model.put("lookupCode", Objects.toString(invoice.get("lookup_code"), ""));
                model.put("issued", date(invoice.get("issued_at")));
                model.put("link", Objects.toString(invoice.get("lookup_url"), model.get("link").toString()));
                model.put("hasFile", invoice.get("content") != null);
                if (invoice.get("content") instanceof byte[] pdf)
                    model.put("attachment", new MailTemplates.Attachment(Objects.toString(invoice.get("file_name"), "hoa-don.pdf"),
                        Objects.toString(invoice.get("content_type"), "application/pdf"), pdf));
            }
            case "E15" -> {
                var w = row("select ends,plan from commerce.workspace where id=?::uuid", workspace);
                if (w == null || w.get("ends") == null) return null;
                Object expected = data.get("expectedEnd");
                if (expected != null && !instant(expected).truncatedTo(ChronoUnit.SECONDS).equals(instant(w.get("ends")).truncatedTo(ChronoUnit.SECONDS)))
                    return null;
                String key = String.valueOf(eventKey);
                long days = Long.parseLong(key.substring(key.lastIndexOf('-') + 1).replace("--", "-"));
                if (key.matches("renew-.*--\\d+$")) days = -Math.abs(days);
                model.put("days", days);
                model.put("ends", date(w.get("ends")));
                model.put("plan", w.get("plan"));
                v.put("headline", days > 0 ? "còn " + days + " ngày" : days == 0 ? "đến hạn hôm nay" : "đã hết hạn");
                model.put("link", serviceLink(workspace, null, null));
            }
            case "E16" -> {
                var invite = row("""
                    select i.id,i.role,i.mst,i.expires,w.name as workspace_name,coalesce(nullif(u.fullname,''),u.email) as inviter,
                           cu.name as unit_name
                    from commerce.invitation i join commerce.workspace w on w.id=i.workspace
                    left join public.k_users u on u.u_id=i.issuer left join commerce.unit cu on cu.mst=i.mst
                    where i.id=?::uuid
                    """, data.get("invitation"));
                if (invite == null) return null;
                model.put("inviter", invite.get("inviter"));
                model.put("workspaceName", invite.get("workspace_name"));
                model.put("role", ROLES.getOrDefault(String.valueOf(invite.get("role")), String.valueOf(invite.get("role"))));
                model.put("unit", invite.get("unit_name") == null ? "" : invite.get("unit_name") + " (" + invite.get("mst") + ")");
                model.put("expires", time(invite.get("expires")));
                model.put("link", origin + "/#/portal/service?invite=" + enc(invite.get("id")));
                v.put("inviter", invite.get("inviter"));
                v.put("workspace", invite.get("workspace_name"));
            }
            case "E17" -> {
                var quote = row("select to_plan,total,valid_until,workspace from commerce.quote where id=?::uuid", suffix(eventKey, "quote-"));
                if (quote == null) return null;
                model.put("toPlan", quote.get("to_plan"));
                model.put("total", money(number(quote.get("total"))));
                model.put("validUntil", time(quote.get("valid_until")));
                model.put("link", serviceLink(quote.get("workspace"), null, "support"));
            }
            case "E18" -> {
                if (order == null) return null;
            }
            case "E20", "E21" -> {
                var unit = row("select tax_code,k_name from public.k_orgs where tax_code=?", data.get("mst"));
                if (unit == null) return null;
                model.put("unit", unit.get("k_name"));
                model.put("mst", unit.get("tax_code"));
                model.put("actor", Objects.toString(data.get("actor"), "Quản trị đơn vị"));
                model.put("role", UNIT_ROLES.getOrDefault(Objects.toString(data.get("role"), ""), "kế toán"));
                model.put("change", Objects.toString(data.get("change"), ""));
                model.put("at", time(data.getOrDefault("at", Instant.now().toString())));
                model.put("hasAccess", !Boolean.FALSE.equals(data.get("hasAccess")));
                model.put("link", bookLink(unit.get("tax_code")));
                v.put("unit", unit.get("k_name"));
            }
            case "E19" -> {
                String id = suffix(eventKey, "book-info-");
                if (id.length() > 36) id = id.substring(0, 36);
                var unit = row("select workspace,mst,name,status,info_request from commerce.unit_request where id=?::uuid", id);
                if (unit == null || !"need_info".equals(unit.get("status"))) return null;
                model.put("unit", unit.get("name"));
                model.put("mst", unit.get("mst"));
                model.put("request", Objects.toString(unit.get("info_request"), ""));
                model.put("link", serviceLink(unit.get("workspace"), null, "units"));
                v.put("unit", unit.get("name"));
            }
            case "I03" -> {
                boolean removed = Boolean.TRUE.equals(data.get("removed"));
                model.put("removed", removed);
                model.put("actor", Objects.toString(data.get("actor"), "Quản trị hệ thống"));
                String before = Objects.toString(data.get("before"), ""), after = Objects.toString(data.get("after"), "");
                model.put("before", before.isBlank() ? "Chưa có" : before);
                model.put("after", after.isBlank() ? "Không còn vai trò" : after);
                model.put("link", origin + "/#/noi-bo");
            }
            case "I04" -> {
                model.put("to", Objects.toString(data.get("to"), ""));
                model.put("time", Objects.toString(data.get("time"), ""));
                model.put("link", origin + "/#/ho-so");
            }
            case "E22" -> {
                Object code = data.get("code");
                if (code == null) return null;
                model.put("code", code);
                model.put("action", Objects.toString(data.get("action"), "xác nhận một thao tác trên TrustBook"));
                v.put("code", code);
            }
            case "I01" -> {
                model.put("items", data.getOrDefault("items", List.of()));
                v.put("n", data.getOrDefault("count", 0));
                model.put("link", origin + "/#/noi-bo" + (Boolean.TRUE.equals(data.get("paymentsOnly")) ? "?tab=payments" : ""));
            }
            case "I02" -> {
                var request = row("""
                    select r.mst,r.name,r.mode,r.opened,r.email,r.address,r.status,w.name as workspace_name,w.plan,
                           coalesce(nullif(u.fullname,''),u.email,r.applicant) as applicant
                    from commerce.unit_request r join commerce.workspace w on w.id=r.workspace
                    left join public.k_users u on u.u_id=r.applicant where r.id=?::uuid
                    """, data.get("request"));
                if (request == null || !"pending".equals(request.get("status"))) return null;
                model.put("unit", request.get("name"));
                model.put("mst", request.get("mst"));
                model.put("mode", MODES.getOrDefault(String.valueOf(request.get("mode")), String.valueOf(request.get("mode"))));
                model.put("opened", date(request.get("opened")));
                model.put("applicant", request.get("applicant"));
                model.put("workspaceName", request.get("workspace_name"));
                model.put("plan", request.get("plan"));
                v.put("unit", request.get("name"));
                v.put("mst", request.get("mst"));
                model.put("link", origin + "/#/noi-bo?tab=books");
            }
            case "G00" -> {
                model.put("title", Objects.toString(data.get("title"), "Thông báo dịch vụ TrustBook"));
                v.put("title", model.get("title"));
                if (!model.containsKey("link")) model.put("link", origin + "/#/portal/service");
            }
            default -> throw new IllegalArgumentException("Unknown mail template " + template);
        }
        model.putIfAbsent("link", origin + "/#/portal/service");
        return model;
    }

    static final Map<String, String> UNIT_ROLES = Map.of("manager", "quản trị đơn vị", "accountant", "kế toán");

    static final Map<String, String> MODES = Map.of("household", "Hộ kinh doanh", "sme", "Doanh nghiệp nhỏ và vừa",
        "enterprise", "Doanh nghiệp", "agency", "Đại lý kế toán");

    /** The reason an owner reads when a book request is declined: the standard text, or the operator's note for "other". */
    static String declineReason(Object code, Object evidence) {
        String standard = code == null ? null : org.klkt.klktaccouting.commerce.BookEnrollment.DECLINE_REASONS.get(code.toString());
        if (standard != null && !standard.isEmpty()) return standard;
        return Objects.toString(evidence, "");
    }

    /** A line of the operations digest I01 that is not a payment, such as a book request waiting for review. */
    public static Map<String, Object> task(String code, String kind, String waiting) {
        var out = new LinkedHashMap<String, Object>();
        out.put("code", code);
        out.put("kind", kind);
        out.put("waiting", waiting);
        out.put("label", code + ", " + kind);
        out.put("detail", "chờ " + waiting);
        return out;
    }

    /** One line of the operations digest I01. */
    public static Map<String, Object> item(String code, String kind, long amount, String waiting) {
        var out = new LinkedHashMap<String, Object>();
        out.put("code", code);
        out.put("kind", kind);
        out.put("amount", money(amount));
        out.put("waiting", waiting);
        out.put("label", code + ", " + kind);
        out.put("detail", money(amount) + ", chờ " + waiting);
        return out;
    }

    private boolean hasClaim(Object order) {
        return exists("select 1 from commerce.payment_claim where order_id=?::uuid", order);
    }
    private boolean exists(String sql, Object arg) {
        return !db.queryForList(sql, arg == null ? null : arg.toString()).isEmpty();
    }
    private Map<String, Object> row(String sql, Object arg) {
        if (arg == null || arg.toString().isEmpty()) return null;
        try {
            var rows = db.queryForList(sql, arg.toString());
            return rows.isEmpty() ? null : rows.get(0);
        } catch (org.springframework.dao.DataAccessException e) {
            return null;
        }
    }

    /** Fixed sample data for the template preview in the operations console. Touches no database row. */
    public Map<String, Object> sample(String template) {
        var model = new HashMap<String, Object>();
        model.put("name", "Nguyễn Văn A");
        model.put("email", "khach@example.test");
        model.put("company", companyMap());
        var v = new HashMap<String, Object>();
        model.put("vars", v);
        var order = new LinkedHashMap<String, Object>();
        order.put("id", "00000000-0000-0000-0000-000000000001");
        order.put("workspace", "00000000-0000-0000-0000-000000000002");
        order.put("workspaceName", "Công ty Minh An");
        order.put("code", "TB123456");
        order.put("plan", "Basic");
        order.put("cycle", "6 tháng");
        order.put("total", money(2_844_300));
        order.put("allocated", money(2_544_300));
        order.put("left", money(300_000));
        order.put("leftValue", 300_000L);
        order.put("expires", "10:30, 10/12/2026");
        order.put("bank", "Vietcombank");
        order.put("account", "0123456789");
        order.put("holder", "CONG TY TNHH TRUSTBOOK");
        order.put("bin", "970436");
        order.put("state", "pending");
        order.put("buyer", "Công ty TNHH Minh An");
        order.put("periodStart", "10/12/2026");
        order.put("periodEnd", "10/06/2027");
        order.put("active", true);
        order.put("units", 3);
        order.put("seats", 5);
        order.put("paidAt", "10:15, 10/12/2026");
        model.put("order", finish(order));
        v.put("code", "TB123456");
        v.put("plan", "Basic");
        model.put("link", serviceLink(order.get("workspace"), order.get("id"), "orders"));
        switch (template) {
            case "E01", "E02" -> { model.put("code", "482915"); v.put("code", "482915"); }
            case "E03" -> { model.put("plan", "Basic"); model.put("cycle", "6 tháng"); model.put("planChoice", "Basic, 6 tháng"); model.put("link", origin + "/#/portal/service?plan=Basic&months=6"); }
            case "E04" -> model.put("at", "10:30, 10/12/2026");
            case "E05", "E06", "E09" -> {
                model.put("qrAlt", "Mã QR chuyển khoản đơn TB123456");
                model.put("qr", VietQr.payload("970436", "0123456789", "E09".equals(template) ? 300_000 : 2_844_300, "TB123456"));
                model.put("received", money(2_544_300));
            }
            case "E08" -> { model.put("claimAmount", money(2_844_300)); model.put("claimAt", "09:40, 10/12/2026"); }
            case "E11" -> { model.put("reason", REJECT_REASONS.get("not_received")); model.put("message", "Bạn gửi giúp ảnh biên lai có mã giao dịch."); model.put("claimAmount", money(2_844_300)); }
            case "E12", "E13" -> {
                model.put("unit", "Công ty TNHH Minh An"); model.put("mst", "0101234567"); model.put("opened", "01/01/2026");
                model.put("approved", true); model.put("reason", ""); v.put("unit", "Công ty TNHH Minh An");
                if ("E13".equals(template)) { model.put("variant", "approved"); model.put("link", bookLink("0101234567")); }
            }
            case "E10" -> { model.put("reference", "FT26344123456"); model.put("hasBook", false); }
            case "E14" -> {
                model.put("invoice", "1C26TTB 123"); model.put("series", "1C26TTB"); model.put("number", "123");
                model.put("lookupCode", "A1B2C3D4"); model.put("issued", "11/12/2026"); model.put("hasFile", false);
            }
            case "E20", "E21" -> {
                model.put("unit", "Công ty TNHH Minh An"); model.put("mst", "0101234567"); model.put("actor", "Nguyễn Văn A");
                model.put("role", UNIT_ROLES.get("accountant")); model.put("change", "Đổi từ quản trị đơn vị sang kế toán");
                model.put("at", "10:30, 10/12/2026"); model.put("hasAccess", true); model.put("link", bookLink("0101234567"));
                v.put("unit", "Công ty TNHH Minh An");
            }
            case "E19" -> {
                model.put("unit", "Công ty TNHH Minh An"); model.put("mst", "0101234567");
                model.put("request", "Gửi giấy ủy quyền có chữ ký của giám đốc, vì người gửi yêu cầu không phải người đại diện theo pháp luật.");
                model.put("link", serviceLink(order.get("workspace"), null, "units")); v.put("unit", "Công ty TNHH Minh An");
            }
            case "I03" -> {
                model.put("removed", false); model.put("actor", "Nguyễn Văn A"); model.put("before", "Vận hành thanh toán");
                model.put("after", "Vận hành thanh toán, Pháp chế"); model.put("link", origin + "/#/noi-bo");
            }
            case "I04" -> { model.put("to", "n***@example.com"); model.put("time", "10:30, 10/12/2026"); model.put("link", origin + "/#/ho-so"); }
            case "E22" -> { model.put("code", "482915"); model.put("action", "chuyển quyền quản trị đơn vị Công ty TNHH Minh An"); v.put("code", "482915"); }
            case "I02" -> {
                model.put("unit", "Công ty TNHH Minh An"); model.put("mst", "0101234567"); model.put("mode", MODES.get("sme"));
                model.put("opened", "01/01/2026"); model.put("applicant", "Nguyễn Văn A"); model.put("workspaceName", "Công ty Minh An");
                model.put("plan", "Basic"); v.put("unit", "Công ty TNHH Minh An"); v.put("mst", "0101234567");
                model.put("link", origin + "/#/noi-bo?tab=books");
            }
            case "E15" -> { model.put("days", 7L); model.put("ends", "17/12/2026"); model.put("plan", "Basic"); v.put("headline", "còn 7 ngày"); }
            case "E16" -> {
                model.put("inviter", "Nguyễn Văn A"); model.put("workspaceName", "Công ty Minh An"); model.put("role", ROLES.get("billing"));
                model.put("unit", ""); model.put("expires", "10:30, 17/12/2026"); v.put("inviter", "Nguyễn Văn A"); v.put("workspace", "Công ty Minh An");
            }
            case "E17" -> { model.put("toPlan", "Pro"); model.put("total", money(9_900_000)); model.put("validUntil", "17:30, 17/12/2026"); }
            case "I01" -> {
                model.put("items", List.of(item("TB123456", "Khách báo đã chuyển", 2_844_300, "25 phút"),
                    item("TB654321", "Chờ duyệt", 499_000, "1 giờ 10 phút"),
                    task("0101234567", "Yêu cầu mở sổ", "5 giờ làm việc")));
                v.put("n", 3);
                model.put("link", origin + "/#/noi-bo");
            }
            case "G00" -> { model.put("title", "Đã nhận tiền, dịch vụ đang khởi tạo lâu hơn dự kiến"); v.put("title", model.get("title")); }
            default -> { }
        }
        return model;
    }
}
