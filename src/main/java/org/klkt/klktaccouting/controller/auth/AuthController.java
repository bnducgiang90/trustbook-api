package org.klkt.klktaccouting.controller.auth;


import jakarta.servlet.http.HttpServletRequest;
import org.klkt.klktaccouting.web.security.RateLimit;
import org.klkt.klktaccouting.security.JwtUtils;
import org.klkt.klktaccouting.security.LoginGuard;
import org.klkt.klktaccouting.security.SessionCookies;
import org.klkt.klktaccouting.security.SessionGuard;
import org.klkt.klktaccouting.service.auth.AuthService;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

import lombok.RequiredArgsConstructor;

import java.util.Map;
import java.sql.SQLException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AuthService authService;
    private final LoginGuard loginGuard;
    private final SessionGuard sessions;
    private final JwtUtils jwtUtils;

    @PostMapping("/login")
    public ResponseEntity<?> login(HttpServletRequest http,@RequestBody JsonNode request) throws SQLException {
        String ip = RateLimit.ip(http);
        String identifier = request.path("username").asText(null);
        try {
            // Spec P15: too many wrong passwords from this address wait 15 minutes, checked before the password.
            loginGuard.check(identifier, ip);
        } catch (ResponseStatusException locked) {
            return ResponseEntity.status(locked.getStatusCode()).body(Map.of("message", LoginGuard.LOCKED, "code", "login_locked"));
        }
        try {
            var rs = authService.login(request);
            loginGuard.succeeded(identifier, ip);
            if ("1".equals(http.getHeader("X-TrustBook-Session"))) {
                var identity=rs.get("user");
                if(request.hasNonNull("expectedOwner") && !request.get("expectedOwner").asText().equals(identity.get("uId").asText()))
                    throw new AccessDeniedException("Tài khoản khác người lập nháp.");
                return ResponseEntity.ok().header("Set-Cookie",SessionCookies.header(http,rs.get("accessToken").asText(),false))
                    .header("Cache-Control","no-store").body(Map.of("user",identity,"expiresIn",rs.get("expiresIn")));
            }
            return ResponseEntity.ok(rs);
        }
        catch (AccessDeniedException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "error", Map.of("message", e.getMessage()), "message", e.getMessage()));
        }
        catch (AuthenticationException e) {
            loginGuard.failed(identifier, ip);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "error", Map.of("message", "Đăng nhập thất bại"),
                    "message", "Tên đăng nhập, email hoặc mật khẩu chưa đúng."));
        }
        catch (Exception e) {
           return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                   "error", Map.of("message", "Đăng nhập thất bại"),
                   "message", "Vui lòng kiểm tra tên đăng nhập và mật khẩu."));
        }
    }

    @PostMapping("/years")
    public ResponseEntity<JsonNode> years(@RequestBody JsonNode request) {
        var taxCode = request.path("tax_code");
        if (!taxCode.isTextual() || taxCode.asText().isBlank() || taxCode.asText().length()>36) {
            return ResponseEntity.badRequest().body(JsonNodeFactory.instance.objectNode().put("message","Vui lòng nhập mã số thuế."));
        }
        try {
            return ResponseEntity.ok(authService.years(request));
        } catch (SQLException error) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(JsonNodeFactory.instance.objectNode()
                    .put("error_code","001").put("error_message","System busy, please try again!!!").putNull("data"));
        }
    }

    @PostMapping("/refresh-token")
    public ResponseEntity<JsonNode> refreshToken(@RequestBody JsonNode request) throws Exception {
        var result = authService.refreshToken(request);
        if (sessions.revoked(result.required("user").required("uId").asText(),
                jwtUtils.extractClaim(request.required("refreshToken").asText(),io.jsonwebtoken.Claims::getIssuedAt))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(JsonNodeFactory.instance.objectNode()
                    .put("message","Phiên đăng nhập đã kết thúc."));
        }
        return ResponseEntity.ok(result);
    }

    @PostMapping("/logout")
    public ResponseEntity<JsonNode> logout(HttpServletRequest http,@RequestBody JsonNode request) {
        var response = ResponseEntity.ok();
        if ("1".equals(http.getHeader("X-TrustBook-Session"))) {
            response.header("Set-Cookie",SessionCookies.header(http,"",true));
        }
        return response.body(JsonNodeFactory.instance.objectNode().put("accessToken","").put("refreshToken",""));
    }
}
