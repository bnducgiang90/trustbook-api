package org.klkt.klktaccouting.portal;

import jakarta.servlet.http.HttpServletRequest;
import org.klkt.klktaccouting.commerce.RateLimit;
import org.klkt.klktaccouting.commerce.mail.MailOutbox;
import org.klkt.klktaccouting.repository.AuthRepository;
import org.klkt.klktaccouting.security.JwtUtils;
import org.klkt.klktaccouting.security.SessionCookies;
import org.klkt.klktaccouting.security.SessionGuard;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Spec P8 "Hồ sơ của tôi". Every call changes the profile of the signed-in user only; the user comes from the
 * session, never from the request body.
 */
@RestController
@RequestMapping("/api/account")
public class AccountProfile {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final PasswordEncoder encoder;
    private final MailOutbox outbox;
    private final SessionGuard sessions;
    private final JwtUtils jwt;
    private final UserDetailsService users;
    private final AuthRepository accounts;
    private final RateLimit limits;

    public AccountProfile(DataSource source, PlatformTransactionManager transactions, PasswordEncoder encoder, MailOutbox outbox,
                          SessionGuard sessions, JwtUtils jwt, UserDetailsService users, AuthRepository accounts, RateLimit limits) {
        this.db = new JdbcTemplate(source);
        this.tx = new TransactionTemplate(transactions);
        this.encoder = encoder;
        this.outbox = outbox;
        this.sessions = sessions;
        this.jwt = jwt;
        this.users = users;
        this.accounts = accounts;
        this.limits = limits;
    }

    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static String uid(Map<String, Object> user) {
        Object uid = user == null ? null : user.get("uid");
        if (uid == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return uid.toString();
    }

    @GetMapping("/profile")
    public Map<String, Object> profile(@RequestAttribute("user") Map<String, Object> user) {
        var rows = db.queryForList("""
            select u.u_id,u.username,u.email,u.fullname,u.phone,u.address,p.title,a.updated_at as avatar_at,
                   i.email is not null as buyer,coalesce(i.marketing,false) as marketing
            from public.k_users u left join portal_v2.user_profile p on p.user_id=u.u_id
            left join portal_v2.user_avatar a on a.user_id=u.u_id left join commerce.identity i on i.user_id=u.u_id
            where u.u_id=?
            """, uid(user));
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var row = rows.get(0);
        var out = new LinkedHashMap<String, Object>();
        out.put("uid", row.get("u_id"));
        out.put("username", row.get("username"));
        out.put("email", row.get("email"));
        out.put("fullName", Objects.toString(row.get("fullname"), ""));
        out.put("phone", Objects.toString(row.get("phone"), ""));
        out.put("address", Objects.toString(row.get("address"), ""));
        out.put("title", Objects.toString(row.get("title"), ""));
        out.put("avatar", row.get("avatar_at") instanceof Timestamp at ? String.valueOf(at.getTime()) : null);
        out.put("buyer", row.get("buyer"));
        out.put("marketing", row.get("marketing"));
        return out;
    }

    public record ProfileInput(String fullName, String phone, String address, String title, Boolean marketing) {}

    static String text(String value, int min, int max, String label) {
        String clean = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (clean.length() < min || clean.length() > max)
            throw bad(min > 0 ? label + " cần từ " + min + " đến " + max + " ký tự." : label + " tối đa " + max + " ký tự.");
        return clean;
    }
    /** Vietnamese phone: 0 then 9 or 10 digits, spaces and dots ignored. Empty clears it. */
    static String phone(String input) {
        String value = input == null ? "" : input.replaceAll("[\\s.]", "");
        if (value.isEmpty()) return null;
        if (!value.matches("0[0-9]{9,10}")) throw bad("Số điện thoại gồm 10 hoặc 11 chữ số, bắt đầu bằng 0.");
        return value;
    }

    @PutMapping("/profile")
    public Map<String, Object> update(@RequestAttribute("user") Map<String, Object> user, @RequestBody ProfileInput input) {
        if (input == null) throw bad("Thiếu thông tin.");
        String uid = uid(user);
        String name = text(input.fullName(), 2, 100, "Họ tên");
        String phone = phone(input.phone());
        String address = text(input.address(), 0, 200, "Địa chỉ");
        String title = text(input.title(), 0, 100, "Chức danh");
        tx.executeWithoutResult(s -> {
            db.update("update public.k_users set fullname=?,phone=?,address=?,updated_at=now(),updated_by=username where u_id=?",
                name, phone, address.isEmpty() ? null : address, uid);
            db.update("""
                insert into portal_v2.user_profile(user_id,title,updated_at) values(?,?,now())
                on conflict(user_id) do update set title=excluded.title,updated_at=now()
                """, uid, title.isEmpty() ? null : title);
            // Product mail is a choice; transactional mail (codes, orders, payments) is always sent.
            if (input.marketing() != null)
                db.update("""
                    update commerce.identity set marketing=?,marketing_at=case when ? then now() else marketing_at end
                    where user_id=? and marketing is distinct from ?
                    """, input.marketing(), input.marketing(), uid, input.marketing());
        });
        return profile(user);
    }

    public record PasswordInput(String current, String next) {}

    static void checkPassword(String next, String current, String email, String username) {
        if (next == null || next.length() < 12 || next.getBytes(StandardCharsets.UTF_8).length > 72)
            throw bad("Mật khẩu mới cần ít nhất 12 ký tự và tối đa 72 byte.");
        String plain = next.strip();
        if (plain.equalsIgnoreCase(Objects.toString(email, "")) || plain.equalsIgnoreCase(Objects.toString(username, "")))
            throw bad("Mật khẩu mới không được trùng email hoặc tên đăng nhập.");
        if (next.equals(current)) throw bad("Mật khẩu mới cần khác mật khẩu hiện tại.");
    }

    /** Spec P8: changing the password ends every other session; this browser receives a new one. */
    @PutMapping("/password")
    public ResponseEntity<Map<String, Object>> password(@RequestAttribute("user") Map<String, Object> user, @RequestBody PasswordInput input,
                                                        HttpServletRequest request) throws Exception {
        String uid = uid(user);
        if (input == null || input.current() == null || input.current().isEmpty()) throw bad("Nhập mật khẩu hiện tại.");
        tx.executeWithoutResult(s -> limits.hit("password-change", uid, 10, Duration.ofHours(1),
            "Bạn đã thử đổi mật khẩu quá nhiều lần. Thử lại sau ít phút."));
        var row = db.queryForMap("select username,email,hash_password from public.k_users where u_id=?", uid);
        if (!encoder.matches(input.current(), Objects.toString(row.get("hash_password"), "")))
            throw bad("Mật khẩu hiện tại chưa đúng.");
        checkPassword(input.next(), input.current(), Objects.toString(row.get("email"), null), Objects.toString(row.get("username"), null));
        String username = row.get("username").toString();
        String email = Objects.toString(row.get("email"), "");
        tx.executeWithoutResult(s -> {
            db.update("update public.k_users set hash_password=?,updated_at=now(),updated_by=username where u_id=?", encoder.encode(input.next()), uid);
            sessions.endAll(uid);
            if (!email.isBlank())
                outbox.enqueue("E04:" + uid + ":" + UUID.randomUUID(), "E04", email, Map.of("at", Instant.now().toString()), 2, null, null);
        });
        var details = users.loadUserByUsername(username);
        var dto = accounts.getUserByUsername(Map.of("username", username));
        dto.put("financialYear", user.get("financialYear"));
        String token = jwt.generateToken(details, dto);
        var response = ResponseEntity.ok().header("Cache-Control", "no-store");
        if ("1".equals(request.getHeader("X-TrustBook-Session")))
            return response.header("Set-Cookie", SessionCookies.header(request, token, false)).body(Map.of("changed", true));
        return response.body(Map.of("changed", true, "accessToken", token));
    }

    /** Spec P15: "Đăng xuất mọi thiết bị", this browser included. */
    @PostMapping("/sessions/end")
    public ResponseEntity<Map<String, Object>> endSessions(@RequestAttribute("user") Map<String, Object> user, HttpServletRequest request) {
        sessions.endAll(uid(user));
        return ResponseEntity.ok().header("Set-Cookie", SessionCookies.header(request, "", true)).body(Map.of("ended", true));
    }

    @PutMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> avatar(@RequestAttribute("user") Map<String, Object> user, @RequestPart("file") MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) throw bad("Chọn một ảnh.");
        if (file.getSize() > AvatarImages.MAX_BYTES) throw bad("Ảnh tối đa 2 MB.");
        byte[] png = AvatarImages.normalize(file.getBytes());
        db.update("""
            insert into portal_v2.user_avatar(user_id,content,content_type,updated_at) values(?,?,'image/png',now())
            on conflict(user_id) do update set content=excluded.content,content_type=excluded.content_type,updated_at=now()
            """, uid(user), png);
        return profile(user);
    }

    @DeleteMapping("/avatar")
    public Map<String, Object> removeAvatar(@RequestAttribute("user") Map<String, Object> user) {
        db.update("delete from portal_v2.user_avatar where user_id=?", uid(user));
        return profile(user);
    }

    /** Any signed-in user may see a picture; the version in the query changes the address when the picture changes. */
    @GetMapping("/avatar/{uid}")
    public ResponseEntity<byte[]> picture(@RequestAttribute("user") Map<String, Object> user, @PathVariable String uid) {
        uid(user);
        if (uid.length() > 64) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var rows = db.queryForList("select content from portal_v2.user_avatar where user_id=?", byte[].class, uid);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
            .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePrivate())
            .header("X-Content-Type-Options", "nosniff").body(rows.get(0));
    }
}
