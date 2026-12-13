package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.web.security.RateLimit;
import org.klkt.klktaccouting.service.commerce.StaffService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Duration;
import java.util.*;

@RestController
@RequestMapping("/api/commerce/ops")
public class StaffDesk {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final StaffService service;
    private final OpsAccess ops;
    private final RateLimit limits;
    private final ObjectMapper json;
    private final String pepper;

    public StaffDesk(StaffService service, OpsAccess ops, RateLimit limits,
                     ObjectMapper json, @Value("${app.jwt.secret}") String pepper) {
        this.service = service;
        this.ops = ops;
        this.limits = limits;
        this.json = json;
        this.pepper = pepper;
    }

    private String email(String uid) {
        return service.identity(json.createObjectNode().put("uid",uid)).path("email").asText("").strip();
    }

    @GetMapping("/me")
    public JsonNode me(@RequestAttribute("user") Map<String, Object> user) {
        String uid = OpsAccess.uid(user);
        var row = ops.lookup(uid);
        var roles = row.required("roles");
        var out = json.createObjectNode().put("uid",uid).put("canApprove",OpsAccess.contains(roles,"ops_approver"))
                .put("verified",ops.verified(uid)).put("passHours",ops.passHours()).put("email",email(uid));
        out.set("name",json.valueToTree(row.get("name")));
        return out.set("roles",json.valueToTree(roles));
    }

    String codeDigest(String uid, String code) {
        return OpsAccess.digest(uid + ":staff:" + code + ":" + pepper);
    }

    private static final java.util.regex.Pattern EMAIL = java.util.regex.Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    /**
     * PO decision 2026-12-09: the person may type another address for the code (the account email is the default).
     * This weakens the second factor, so a different address is logged and the account email is told every time (I04).
     */
    @PostMapping("/verify/code")
    public JsonNode sendCode(@RequestAttribute("user") Map<String, Object> user, @RequestBody(required = false) JsonNode input) throws SQLException {
        String uid = OpsAccess.uid(user);
        ops.lookup(uid);
        String account = email(uid);
        String typed = input == null ? "" : input.path("email").asText("").strip();
        if (!typed.isEmpty() && (typed.length() > 254 || !EMAIL.matcher(typed).matches()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email nhận mã chưa đúng định dạng.");
        String email = typed.isEmpty() ? account : typed;
        if (email.isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tài khoản chưa có email để nhận mã. Nhập email nhận mã hoặc nhờ quản trị hệ thống cập nhật email.");
        limits.hit("staff-code", uid, 5, Duration.ofHours(1), "Bạn đã xin mã quá nhiều lần. Thử lại sau ít phút.");
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        return service.issue(json.createObjectNode().put("uid",uid).put("email",email).put("account",account)
                .put("masked",mask(email)).put("digest",codeDigest(uid,code)).put("code",code)
                .put("time",org.klkt.klktaccouting.integration.mail.MailModels.time(java.time.Instant.now())));
    }

    public static String mask(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return email;
        return email.charAt(0) + "***" + email.substring(at);
    }

    @PostMapping("/verify")
    public JsonNode verify(@RequestAttribute("user") Map<String, Object> user, @RequestBody JsonNode input,
                         HttpServletRequest request, HttpServletResponse response) throws SQLException {
        String uid = OpsAccess.uid(user);
        ops.lookup(uid);
        String code = input == null ? "" : input.path("code").asText("").replaceAll("\\s", "");
        if (!code.matches("[0-9]{6}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã xác nhận gồm 6 chữ số.");
        String result = service.attempt(json.createObjectNode().put("uid",uid).put("digest",codeDigest(uid,code))).asText();
        if ("expired".equals(result)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã đã hết hiệu lực. Xin mã mới.");
        if ("wrong".equals(result)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã xác nhận không đúng.");
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String pass = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        int hours = Math.max(1, ops.passHours());
        service.enter(json.createObjectNode().put("uid",uid).put("hours",hours).put("digest",OpsAccess.digest(pass)));
        var cookie = ResponseCookie.from(OpsAccess.PASS_COOKIE, pass).httpOnly(true).sameSite("Strict").path("/api/commerce")
            .secure(request.isSecure() || !Set.of("127.0.0.1", "localhost", "::1").contains(request.getServerName()))
            .maxAge(Duration.ofHours(hours)).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        var out = json.createObjectNode().put("verified",true).put("hours",hours);
        if (request.getHeader("X-TrustBook-Session") == null) out.put("pass", pass);
        return out;
    }

    @GetMapping("/staff")
    public JsonNode staff(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return service.list(json.createObjectNode().put("uid",ops.require(user,"admin")));
    }

    public static JsonNode cleanRoles(JsonNode roles) {
        if (roles == null || !roles.isArray() || roles.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chọn ít nhất một vai trò.");
        var out = new TreeSet<String>();
        for (JsonNode value : roles) {
            String r = value.asText();
            if (!OpsAccess.ROLES.contains(r)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vai trò không hợp lệ.");
            out.add(r);
        }
        var sorted = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        out.forEach(sorted::add);
        return sorted;
    }

    @PutMapping("/staff")
    public JsonNode save(@RequestAttribute("user") Map<String, Object> user, @RequestBody JsonNode input) throws SQLException {
        String uid = ops.require(user, "admin");
        if (input == null || input.path("email").asText("").isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nhập email của nhân viên.");
        String email = input.path("email").asText().strip().toLowerCase(Locale.ROOT);
        var params=json.createObjectNode().put("uid",uid).put("email",email);
        return service.save(params.set("roles",cleanRoles(input.path("roles"))));
    }

    @DeleteMapping("/staff/{target}")
    public JsonNode remove(@RequestAttribute("user") Map<String, Object> user, @PathVariable String target) throws SQLException {
        String uid = ops.require(user, "admin");
        if (target.equals(uid)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Không tự xóa mình khỏi khu nội bộ. Nhờ quản trị hệ thống khác.");
        return service.remove(json.createObjectNode().put("uid",uid).put("target",target));
    }

    @GetMapping("/customers")
    public JsonNode customers(@RequestAttribute("user") Map<String, Object> user, @RequestParam String q) throws SQLException {
        ops.require(user, "admin", "ops", "sales", "legal", "finance");
        String term = q == null ? "" : q.strip();
        if (term.length() < 3 || term.length() > 200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nhập ít nhất 3 ký tự: email, mã số thuế hoặc mã đơn.");
        String like = "%" + term.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return service.customers(json.createObjectNode().put("pattern",like));
    }
}
