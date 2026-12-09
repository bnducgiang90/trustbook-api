package org.klkt.klktaccouting.commerce;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.klkt.klktaccouting.commerce.mail.MailOutbox;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;

/**
 * Spec P4: entry to the staff area (R4.4 email code every 12 hours), staff and roles (R4.3, admin only),
 * and the read-only customer search of R4.1.
 */
@RestController
@RequestMapping("/api/commerce/ops")
public class StaffDesk {
    /** Names of the roles as staff read them, also used in mail I03. */
    public static final Map<String, String> ROLE_NAMES = new LinkedHashMap<>();
    static {
        ROLE_NAMES.put("admin", "Quản trị hệ thống");
        ROLE_NAMES.put("ops", "Vận hành thanh toán");
        ROLE_NAMES.put("ops_approver", "Duyệt thanh toán");
        ROLE_NAMES.put("sales", "Kinh doanh");
        ROLE_NAMES.put("sales_approver", "Duyệt báo giá");
        ROLE_NAMES.put("legal", "Pháp chế");
        ROLE_NAMES.put("finance", "Kế toán nội bộ");
    }
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final OpsAccess ops;
    private final MailOutbox outbox;
    private final RateLimit limits;
    private final ObjectMapper json;
    private final String pepper;

    public StaffDesk(DataSource source, PlatformTransactionManager transactions, OpsAccess ops, MailOutbox outbox, RateLimit limits,
                     ObjectMapper json, @Value("${app.jwt.secret}") String pepper) {
        this.db = new JdbcTemplate(source);
        this.tx = new TransactionTemplate(transactions);
        this.ops = ops;
        this.outbox = outbox;
        this.limits = limits;
        this.json = json;
        this.pepper = pepper;
    }

    private String write(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    @GetMapping("/me")
    public Object me(@RequestAttribute("user") Map<String, Object> user) {
        String uid = OpsAccess.uid(user);
        var row = ops.lookup(uid);
        @SuppressWarnings("unchecked") var roles = (Set<String>) row.get("roles");
        var out = new LinkedHashMap<String, Object>();
        out.put("uid", uid);
        out.put("name", row.get("name"));
        out.put("roles", roles);
        out.put("canApprove", roles.contains("ops_approver"));
        out.put("verified", ops.verified(uid));
        out.put("passHours", ops.passHours());
        // The person's own address, shown as the default for the code.
        var emails = db.queryForList("select email from public.k_users where u_id=?", String.class, uid);
        out.put("email", emails.isEmpty() || emails.get(0) == null ? "" : emails.get(0).strip());
        return out;
    }

    // ---- R4.4: the email code ----

    String codeDigest(String uid, String code) {
        return OpsAccess.digest(uid + ":staff:" + code + ":" + pepper);
    }

    public record CodeTo(String email) {}

    private static final java.util.regex.Pattern EMAIL = java.util.regex.Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    /**
     * PO decision 2026-12-09: the person may type another address for the code (the account email is the default).
     * This weakens the second factor, so a different address is logged and the account email is told every time (I04).
     */
    @PostMapping("/verify/code")
    public Object sendCode(@RequestAttribute("user") Map<String, Object> user, @RequestBody(required = false) CodeTo input) {
        String uid = OpsAccess.uid(user);
        ops.lookup(uid);
        var emails = db.queryForList("select email from public.k_users where u_id=?", String.class, uid);
        String account = emails.isEmpty() || emails.get(0) == null ? "" : emails.get(0).strip();
        String typed = input == null || input.email() == null ? "" : input.email().strip();
        if (!typed.isEmpty() && (typed.length() > 254 || !EMAIL.matcher(typed).matches()))
            throw CommerceService.bad("Email nhận mã chưa đúng định dạng.");
        String email = typed.isEmpty() ? account : typed;
        if (email.isEmpty())
            throw CommerceService.conflict("Tài khoản chưa có email để nhận mã. Nhập email nhận mã hoặc nhờ quản trị hệ thống cập nhật email.");
        boolean elsewhere = !email.equalsIgnoreCase(account);
        tx.executeWithoutResult(s -> limits.hit("staff-code", uid, 5, Duration.ofHours(1), "Bạn đã xin mã quá nhiều lần. Thử lại sau ít phút."));
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        tx.executeWithoutResult(s -> {
            db.update("""
                insert into portal_v2.action_code(user_id,purpose,digest,payload,attempts,sent_at,expires)
                values(?,'staff',?,'{}'::jsonb,0,now(),now()+interval '10 minutes')
                on conflict(user_id,purpose) do update set digest=excluded.digest,attempts=0,sent_at=now(),expires=excluded.expires
                """, uid, codeDigest(uid, code));
            outbox.enqueue("E22:staff:" + uid + ":" + UUID.randomUUID(), "E22", email,
                Map.of("code", code, "action", "vào khu nội bộ TrustBook"), 1, null, null);
            if (elsewhere) {
                ops.log(uid, "staff.code.elsewhere", uid, write(Map.of("to", email)));
                if (!account.isEmpty())
                    outbox.enqueue("I04:" + uid + ":" + UUID.randomUUID(), "I04", account,
                        Map.of("to", mask(email), "time", org.klkt.klktaccouting.commerce.mail.MailModels.time(java.time.Instant.now())), 1, null, null);
            }
        });
        return Map.of("sentTo", mask(email));
    }

    static String mask(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return email;
        return email.charAt(0) + "***" + email.substring(at);
    }

    public record Code(String code) {}

    @PostMapping("/verify")
    public Object verify(@RequestAttribute("user") Map<String, Object> user, @RequestBody Code input,
                         HttpServletRequest request, HttpServletResponse response) {
        String uid = OpsAccess.uid(user);
        ops.lookup(uid);
        String code = input == null ? "" : Objects.toString(input.code(), "").replaceAll("\\s", "");
        if (!code.matches("[0-9]{6}")) throw CommerceService.bad("Mã xác nhận gồm 6 chữ số.");
        // The attempt counter must survive a wrong code, so the check commits on its own.
        String result = tx.execute(s -> {
            var rows = db.queryForList("""
                update portal_v2.action_code set attempts=attempts+1 where user_id=? and purpose='staff' and expires>now()
                returning digest,attempts
                """, uid);
            if (rows.isEmpty() || ((Number) rows.get(0).get("attempts")).intValue() > 5) {
                db.update("delete from portal_v2.action_code where user_id=? and purpose='staff'", uid);
                return "expired";
            }
            if (!MessageDigest.isEqual(rows.get(0).get("digest").toString().getBytes(StandardCharsets.UTF_8),
                codeDigest(uid, code).getBytes(StandardCharsets.UTF_8))) return "wrong";
            db.update("delete from portal_v2.action_code where user_id=? and purpose='staff'", uid);
            return "ok";
        });
        if ("expired".equals(result)) throw CommerceService.bad("Mã đã hết hiệu lực. Xin mã mới.");
        if ("wrong".equals(result)) throw CommerceService.bad("Mã xác nhận không đúng.");
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String pass = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        int hours = Math.max(1, ops.passHours());
        tx.executeWithoutResult(s -> {
            db.update("delete from commerce.staff_pass where user_id=? and expires<=now()", uid);
            db.update("insert into commerce.staff_pass(digest,user_id,expires) values(?,?,now()+(? * interval '1 hour'))",
                OpsAccess.digest(pass), uid, hours);
            ops.log(uid, "staff.enter", uid, "{}");
        });
        var cookie = ResponseCookie.from(OpsAccess.PASS_COOKIE, pass).httpOnly(true).sameSite("Strict").path("/api/commerce")
            .secure(request.isSecure() || !Set.of("127.0.0.1", "localhost", "::1").contains(request.getServerName()))
            .maxAge(Duration.ofHours(hours)).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        var out = new LinkedHashMap<String, Object>();
        out.put("verified", true);
        out.put("hours", hours);
        // Scripts without cookies send the pass back in X-Staff-Pass.
        if (request.getHeader("X-TrustBook-Session") == null) out.put("pass", pass);
        return out;
    }

    // ---- R4.3: staff and roles, admin only ----

    @GetMapping("/staff")
    public Object staff(@RequestAttribute("user") Map<String, Object> user) {
        ops.require(user, "admin");
        var rows = db.queryForList("""
            select s.user_id,s.name,s.roles,s.created_at,s.updated_at,u.email,u.username,
                   coalesce(nullif(a.fullname,''),a.email,s.added_by) as added_by
            from commerce.staff s left join public.k_users u on u.u_id=s.user_id left join public.k_users a on a.u_id=s.added_by
            order by s.name
            """);
        var out = new ArrayList<Map<String, Object>>();
        for (var r : rows) {
            var m = new LinkedHashMap<String, Object>(r);
            m.put("roles", OpsAccess.roles(r.get("roles")));
            out.add(m);
        }
        return Map.of("staff", out, "roles", ROLE_NAMES);
    }

    public record Member(String email, List<String> roles) {}

    static List<String> cleanRoles(List<String> roles) {
        if (roles == null || roles.isEmpty()) throw CommerceService.bad("Chọn ít nhất một vai trò.");
        var out = new TreeSet<String>();
        for (String r : roles) {
            if (!OpsAccess.ROLES.contains(r)) throw CommerceService.bad("Vai trò không hợp lệ.");
            out.add(r);
        }
        return new ArrayList<>(out);
    }

    @PutMapping("/staff")
    public Object save(@RequestAttribute("user") Map<String, Object> user, @RequestBody Member input) {
        String uid = ops.require(user, "admin");
        if (input == null || input.email() == null || input.email().isBlank()) throw CommerceService.bad("Nhập email của nhân viên.");
        String email = input.email().strip().toLowerCase(Locale.ROOT);
        var roles = cleanRoles(input.roles());
        var people = db.queryForList("""
            select u_id,coalesce(nullif(fullname,''),email,username) as name,email from public.k_users where lower(email)=?
            """, email);
        if (people.isEmpty()) throw CommerceService.bad("Chưa có tài khoản dùng email này. Người đó cần tạo tài khoản TrustBook trước.");
        if (people.size() > 1) throw CommerceService.conflict("Email này thuộc nhiều tài khoản. Nhờ hỗ trợ kỹ thuật xử lý trước.");
        String target = people.get(0).get("u_id").toString();
        return tx.execute(s -> {
            var before = db.queryForList("select roles from commerce.staff where user_id=? for update", target);
            List<String> old = before.isEmpty() ? List.of() : OpsAccess.roles(before.get(0).get("roles"));
            if (target.equals(uid) && !roles.contains("admin")) lastAdmin(uid);
            db.update("""
                insert into commerce.staff(user_id,name,roles,added_by) values(?,?,?::text[],?)
                on conflict(user_id) do update set roles=excluded.roles,updated_at=now()
                """, target, people.get(0).get("name"), "{" + String.join(",", roles) + "}", uid);
            ops.log(uid, before.isEmpty() ? "staff.add" : "staff.change", target, write(Map.of("email", email, "from", old, "to", roles)));
            if (!new TreeSet<>(old).equals(new TreeSet<>(roles)))
                mail(target, email, uid, old, roles);
            return Map.of("userId", target, "roles", roles);
        });
    }

    @DeleteMapping("/staff/{target}")
    public Object remove(@RequestAttribute("user") Map<String, Object> user, @PathVariable String target) {
        String uid = ops.require(user, "admin");
        if (target.equals(uid)) throw CommerceService.conflict("Không tự xóa mình khỏi khu nội bộ. Nhờ quản trị hệ thống khác.");
        return tx.execute(s -> {
            var rows = db.queryForList("""
                select s.roles,u.email from commerce.staff s left join public.k_users u on u.u_id=s.user_id where s.user_id=? for update of s
                """, target);
            if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            var old = OpsAccess.roles(rows.get(0).get("roles"));
            db.update("delete from commerce.staff where user_id=?", target);
            db.update("delete from commerce.staff_pass where user_id=?", target);
            // commerce.operator still feeds staff through its trigger; remove the old row too.
            db.update("delete from commerce.operator where user_id=?", target);
            ops.log(uid, "staff.remove", target, write(Map.of("from", old)));
            Object email = rows.get(0).get("email");
            if (email != null && !email.toString().isBlank()) mail(target, email.toString(), uid, old, List.of());
            return Map.of("removed", true);
        });
    }

    private void lastAdmin(String uid) {
        long others = db.queryForObject("select count(*) from commerce.staff where 'admin'=any(roles) and user_id<>?", Long.class, uid);
        if (others == 0) throw CommerceService.conflict("Bạn là quản trị hệ thống cuối cùng. Thêm một quản trị khác trước khi bỏ vai trò này.");
    }

    private void mail(String target, String email, String actor, List<String> old, List<String> roles) {
        var who = db.queryForList("select coalesce(nullif(fullname,''),email,username) from public.k_users where u_id=?", String.class, actor);
        outbox.enqueue("I03:" + target + ":" + UUID.randomUUID(), "I03", email, Map.of(
            "actor", who.isEmpty() ? "Quản trị hệ thống" : who.get(0),
            "before", names(old), "after", names(roles), "removed", roles.isEmpty()), 3, null, null);
    }

    static String names(List<String> roles) {
        if (roles.isEmpty()) return "";
        var out = new ArrayList<String>();
        for (String r : roles) out.add(ROLE_NAMES.getOrDefault(r, r));
        return String.join(", ", out);
    }

    // ---- R4.1: read-only customer search by email, MST or order code ----

    @GetMapping("/customers")
    public Object customers(@RequestAttribute("user") Map<String, Object> user, @RequestParam String q) {
        ops.require(user, "admin", "ops", "sales", "legal", "finance");
        String term = q == null ? "" : q.strip();
        if (term.length() < 3 || term.length() > 200) throw CommerceService.bad("Nhập ít nhất 3 ký tự: email, mã số thuế hoặc mã đơn.");
        String like = "%" + term.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var spaces = db.queryForList("""
            select distinct w.id,w.name,w.plan,w.begins,w.ends,w.unit_limit,w.seat_limit,
                   (select coalesce(nullif(u.fullname,''),u.email) from commerce.membership m join public.k_users u on u.u_id=m.user_id
                     where m.workspace=w.id and m.role='owner' limit 1) as owner,
                   (select u.email from commerce.membership m join public.k_users u on u.u_id=m.user_id
                     where m.workspace=w.id and m.role='owner' limit 1) as owner_email
            from commerce.workspace w
            where exists(select from commerce.membership m join public.k_users u on u.u_id=m.user_id where m.workspace=w.id and lower(u.email) like ?)
               or exists(select from commerce.orders o where o.workspace=w.id and (lower(o.transfer_code) like ? or o.buyer_tax like ? or lower(o.email) like ?))
               or exists(select from commerce.unit n where n.workspace=w.id and n.mst like ?)
               or exists(select from commerce.unit_request r where r.workspace=w.id and r.mst like ?)
               or lower(w.name) like ?
            order by w.name limit 30
            """, like, like, like, like, like, like, like);
        var out = new ArrayList<Map<String, Object>>();
        for (var s : spaces) {
            var m = new LinkedHashMap<String, Object>(s);
            Object wid = s.get("id");
            m.put("orders", db.queryForList("""
                select transfer_code,plan,months,total,allocated,state,accepted_at,paid_at from commerce.orders
                where workspace=? order by accepted_at desc limit 10
                """, wid));
            m.put("units", db.queryForList("select mst,name,mode,opened,read_only from commerce.unit where workspace=? order by mst", wid));
            m.put("requests", db.queryForList("""
                select mst,name,status,created_at,reviewed_at from commerce.unit_request where workspace=? order by created_at desc limit 10
                """, wid));
            out.add(m);
        }
        return out;
    }
}
