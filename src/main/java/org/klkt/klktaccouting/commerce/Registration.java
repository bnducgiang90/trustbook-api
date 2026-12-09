package org.klkt.klktaccouting.commerce;

import jakarta.servlet.http.HttpServletRequest;
import org.klkt.klktaccouting.commerce.mail.BrevoMail;
import org.klkt.klktaccouting.commerce.mail.MailOutbox;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Signup and password reset by a 6-digit code sent by mail (spec R1). The answer to a code request never tells
 * whether the email has an account: a new email gets E01, a known one gets E02.
 */
@RestController
@RequestMapping("/api/commerce/registration")
public class Registration {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final MailOutbox outbox;
    private final RateLimit limits;
    private final String from, pepper, termsVersion;
    private final int ipLimit, globalLimit;
    private final PasswordEncoder encoder;
    private final org.klkt.klktaccouting.security.SessionGuard sessions;

    public Registration(DataSource source, PlatformTransactionManager transactions, MailOutbox outbox, RateLimit limits, PasswordEncoder encoder,
                        @Value("${trustbook.mail.from:}") String from, @Value("${app.jwt.secret}") String pepper,
                        @Value("${trustbook.terms-version:2026-12-07}") String termsVersion,
                        @Value("${trustbook.code-ip-limit:20}") int ipLimit,
                        @Value("${trustbook.code-global-limit:200}") int globalLimit,
                        @Value("${spring.mail.host:}") String smtpHost, BrevoMail brevo,
                        org.klkt.klktaccouting.security.SessionGuard sessions) {
        this.sessions = sessions;
        db = new JdbcTemplate(source);
        tx = new TransactionTemplate(transactions);
        this.outbox = outbox;
        this.limits = limits;
        // Codes can only be delivered when the sender and the chosen transport (SMTP host or Brevo key) are configured.
        boolean transport = brevo.enabled() ? brevo.ready() : smtpHost != null && !smtpHost.isBlank();
        this.from = transport ? from : "";
        this.encoder = encoder;
        this.pepper = pepper;
        this.termsVersion = termsVersion;
        this.ipLimit = ipLimit;
        this.globalLimit = globalLimit;
    }

    public record Start(String email, String purpose) {}
    public record Confirm(String email, String code, String name, String password, Boolean marketing, Boolean terms, String phone,
                          String plan, Integer months) {}

    static String email(String input) {
        String value = CommerceService.field(input, 80).toLowerCase(Locale.ROOT);
        if (!value.matches("[a-z0-9_.+%-]+@[a-z0-9.-]+\\.[a-z]{2,}")) throw CommerceService.bad("Email không hợp lệ.");
        return value;
    }
    static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
    String codeDigest(String email, String code) { return digest(email + ':' + code + ':' + pepper); }
    static String newCode() { return String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000)); }
    /** Vietnamese phone: 0 then 9 or 10 digits, spaces and dots ignored. Empty is allowed where the phone is optional. */
    static String phone(String input, boolean required) {
        String value = input == null ? "" : input.replaceAll("[\\s.]", "");
        if (value.isEmpty() && !required) return null;
        if (!value.matches("0[0-9]{9,10}")) throw CommerceService.bad("Số điện thoại gồm 10 hoặc 11 chữ số, bắt đầu bằng 0.");
        return value;
    }
    static void password(String password, String email) {
        if (password == null || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw CommerceService.bad("Mật khẩu cần ít nhất 12 ký tự và tối đa 72 byte.");
        if (password.strip().equalsIgnoreCase(email)) throw CommerceService.bad("Mật khẩu không được trùng email.");
    }

    @GetMapping public Object availability() { return Map.of("available", !from.isBlank(), "termsVersion", termsVersion); }

    @PostMapping("/code")
    public void start(@RequestBody Start input, HttpServletRequest request) {
        if (from.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Chưa kết nối email xác thực.");
        String address = email(input == null ? null : input.email());
        String purpose = input.purpose() == null || input.purpose().isBlank() ? "signup" : input.purpose();
        if (!Set.of("signup", "reset").contains(purpose)) throw CommerceService.bad("Yêu cầu không hợp lệ.");
        String ip = RateLimit.ip(request);
        tx.executeWithoutResult(s -> {
            String tooMany = "Bạn đã yêu cầu mã quá nhiều lần. Thử lại sau ít phút.";
            limits.hit("code-ip", ip, ipLimit, Duration.ofHours(1), tooMany);
            limits.hit("code-email", address, 5, Duration.ofHours(1), tooMany);
            // Forged client addresses pass the per-IP limit; this cap protects the daily quota of the mail account.
            limits.hit("code-all", "all", globalLimit, Duration.ofHours(1), "Hệ thống đang nhận quá nhiều yêu cầu mã. Thử lại sau ít phút.");
        });
        tx.executeWithoutResult(s -> {
            // Spec P9: Quên mật khẩu also serves an accounting account whose email belongs to it alone.
            boolean known = !db.queryForList("select 1 from commerce.identity where email=?", address).isEmpty()
                || "reset".equals(purpose) && legacyUser(address) != null;
            // A reset for an unknown address sends nothing; the answer stays the same.
            if (!known && "reset".equals(purpose)) return;
            String code = newCode();
            // A new code replaces the old one, at most once a minute.
            if (db.update("""
                insert into commerce.email_challenge(email,digest,purpose,attempts,expires) values(?,?,?,0,now()+interval '10 minutes')
                on conflict(email) do update set digest=excluded.digest,purpose=excluded.purpose,attempts=0,sent_at=now(),expires=excluded.expires
                where commerce.email_challenge.sent_at<now()-interval '1 minute'
                """, address, codeDigest(address, code), known ? "reset" : "signup") == 0) return;
            outbox.enqueue((known ? "E02:" : "E01:") + address + ":" + UUID.randomUUID(), known ? "E02" : "E01", address,
                Map.of("code", code), 1, null, null);
        });
    }

    private enum Check { OK, WRONG, EXPIRED }

    /** The accounting account (no buyer identity) that alone uses this email, or null. */
    private String legacyUser(String address) {
        var rows = db.queryForList("""
            select u.u_id from public.k_users u where lower(u.email)=?
            and not exists(select from commerce.identity i where i.email=?)
            """, String.class, address, address);
        return rows.size() == 1 ? rows.get(0) : null;
    }

    @PostMapping("/confirm")
    public void confirm(@RequestBody Confirm input, HttpServletRequest request) {
        if (input == null) throw CommerceService.bad("Thiếu thông tin.");
        String address = email(input.email());
        String code = input.code() == null ? "" : input.code().replaceAll("\\s", "");
        if (!code.matches("[0-9]{6}")) throw CommerceService.bad("Mã xác thực gồm 6 chữ số.");
        password(input.password(), address);
        boolean known = !db.queryForList("select 1 from commerce.identity where email=?", address).isEmpty();
        // An accounting account can only be reset, with a code that was asked for as a reset.
        String legacy = known ? null : legacyUser(address);
        if (legacy != null && db.queryForList("select 1 from commerce.email_challenge where email=? and purpose='reset'", address).isEmpty())
            legacy = null;
        if (legacy != null) known = true;
        String name = null, phone = null;
        if (!known) {
            if (!Boolean.TRUE.equals(input.terms())) throw CommerceService.bad("Cần đồng ý Điều khoản sử dụng và Chính sách dữ liệu.");
            name = CommerceService.field(input.name(), 100);
            phone = phone(input.phone(), false);
        }
        // The attempt counter must survive a wrong code, so the check commits on its own before any error is returned.
        Check check = tx.execute(s -> {
            var rows = db.queryForList("""
                update commerce.email_challenge set attempts=attempts+1 where email=? and expires>now() returning digest,attempts
                """, address);
            if (rows.isEmpty() || ((Number) rows.get(0).get("attempts")).intValue() > 5) {
                db.update("delete from commerce.email_challenge where email=?", address);
                return Check.EXPIRED;
            }
            if (!MessageDigest.isEqual(rows.get(0).get("digest").toString().getBytes(StandardCharsets.UTF_8),
                codeDigest(address, code).getBytes(StandardCharsets.UTF_8))) return Check.WRONG;
            db.update("delete from commerce.email_challenge where email=?", address);
            return Check.OK;
        });
        if (check == Check.EXPIRED) throw CommerceService.bad("Mã đã hết hiệu lực. Vui lòng xin mã mới.");
        if (check == Check.WRONG) throw CommerceService.bad("Mã xác thực không đúng.");
        String hash = encoder.encode(input.password());
        String fullName = name, phoneNumber = phone, ip = RateLimit.ip(request), legacyId = legacy;
        tx.executeWithoutResult(s -> {
            if (legacyId != null) {
                db.update("update public.k_users set hash_password=?,updated_at=now() where u_id=?", hash, legacyId);
                sessions.endAll(legacyId);
                outbox.enqueue("E04:" + address + ":" + UUID.randomUUID(), "E04", address, Map.of("at", Instant.now().toString()), 2, null, null);
                return;
            }
            var rows = db.queryForList("select user_id from commerce.identity where email=? for update", address);
            if (!rows.isEmpty()) {
                db.update("update public.k_users set hash_password=? where u_id=?", hash, rows.get(0).get("user_id"));
                // A reset ends the sessions that were open with the old password.
                sessions.endAll(rows.get(0).get("user_id"));
                marketing(address, input.marketing());
                outbox.enqueue("E04:" + address + ":" + UUID.randomUUID(), "E04", address, Map.of("at", Instant.now().toString()), 2, null, null);
                return;
            }
            if (!db.queryForList("select 1 from public.k_users where lower(email)=? or lower(username)=?", address, address).isEmpty())
                throw CommerceService.conflict("Email đã thuộc tài khoản kế toán. Dùng tài khoản hiện có.");
            if (db.update("insert into portal_v2.provisioned_login(username) values(?) on conflict do nothing", address) == 0)
                throw CommerceService.conflict("Tên đăng nhập đã tồn tại.");
            // Legacy login requires an organization. Its private non-tax identifier cannot match a customer MST.
            String holding = "TBUSR-" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
            var org = db.queryForMap("insert into public.k_orgs(tax_code,k_name,email) values(?,?,?) returning id,u_id", holding, fullName, address);
            var uid = db.queryForObject("""
                insert into public.k_users(username,email,hash_password,password,fullname,org_id,org_u_id)
                values(?,?,?,'',?,?,?) returning u_id
                """, String.class, address, address, hash, fullName, org.get("id"), org.get("u_id"));
            db.update("insert into commerce.identity(email,user_id,phone,terms_version,terms_at,terms_ip) values(?,?,?,?,now(),?)",
                address, uid, phoneNumber, termsVersion, ip);
            marketing(address, input.marketing());
            var data = new HashMap<String, Object>();
            if (input.plan() != null) data.put("plan", input.plan());
            if (input.months() != null) data.put("months", input.months());
            outbox.enqueue("E03:" + uid, "E03", address, data, 3, null, null);
        });
    }

    // Only an explicit opt-in changes the flag; a password reset never withdraws an earlier choice silently.
    private void marketing(String address, Boolean optIn) {
        if (Boolean.TRUE.equals(optIn))
            db.update("update commerce.identity set marketing=true,marketing_at=coalesce(marketing_at,now()) where email=?", address);
    }
}
