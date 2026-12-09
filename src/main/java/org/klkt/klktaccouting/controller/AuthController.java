package org.klkt.klktaccouting.controller;


import jakarta.servlet.http.HttpServletRequest;
import org.hibernate.service.spi.ServiceException;
import org.klkt.klktaccouting.commerce.RateLimit;
import org.klkt.klktaccouting.security.JwtUtils;
import org.klkt.klktaccouting.security.LoginGuard;
import org.klkt.klktaccouting.security.SessionCookies;
import org.klkt.klktaccouting.security.SessionGuard;
import org.klkt.klktaccouting.service.AuthService;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.server.ResponseStatusException;
import org.klkt.klktaccouting.portal.PortalUserService;
import org.klkt.klktaccouting.service.CateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {
    private static final Logger LOGGER = LoggerFactory.getLogger(AuthController.class);

    private final AuthService authService;
    private final CateService cateService;
    private final PortalUserService users;
    private final LoginGuard loginGuard;
    private final SessionGuard sessions;
    private final JwtUtils jwtUtils;

    private String sessionCookie(HttpServletRequest req,String token,boolean clear) {
        return SessionCookies.header(req,token,clear);
    }
    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(HttpServletRequest http,@RequestBody Map<String, Object> request) {
        String ip = RateLimit.ip(http);
        Object identifier = request.get("username");
        try {
            // Spec P15: too many wrong passwords from this address wait 15 minutes, checked before the password.
            loginGuard.check(identifier, ip);
        } catch (ResponseStatusException locked) {
            return ResponseEntity.status(locked.getStatusCode()).body(Map.of("message", LoginGuard.LOCKED, "code", "login_locked"));
        }
        try {
            Map<String, Object> rs = authService.login(request);
            loginGuard.succeeded(identifier, ip);
            if ("1".equals(http.getHeader("X-TrustBook-Session"))) {
                var identity=(Map<?,?>)rs.get("user");
                if(request.get("expectedOwner")!=null && !request.get("expectedOwner").toString().equals(identity.get("uId").toString()))
                    throw new AccessDeniedException("Tài khoản khác người lập nháp.");
                return ResponseEntity.ok().header("Set-Cookie",sessionCookie(http,rs.get("accessToken").toString(),false))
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
    public ResponseEntity<Map<String, Object>> get_fiscal_year(HttpServletRequest request, @RequestBody Map<String, Object> data) {
        Map<String, Object> response = new HashMap<>();

        try {
            if (!(data.get("tax_code") instanceof String taxCode) || taxCode.isBlank() || taxCode.length()>36) {
                return ResponseEntity.badRequest().body(Map.of("message","Vui lòng nhập mã số thuế."));
            }
            List<Map<String, Object>> rs = this.cateService.get_list_cate_search(
                    Map.of("tax_code",taxCode.strip(),"table_code","tbldmnamtaichinh"));

            // Tạo response data theo format yêu cầu
            Map<String, Object> responseData = new HashMap<>();
            response.put("error_code", "000");
            response.put("error_message", "");
            if (!rs.isEmpty()) {
                responseData.put("total", rs.get(0).get("total"));
                responseData.put("items", rs);
            } else {
                responseData.put("total", 0);
                responseData.put("items", new ArrayList());
            }

            response.put("data", responseData);

            return ResponseEntity.ok(response);

        } catch (ServiceException e) {
            LOGGER.error("Controller error: get_fiscal_year failed", e);

            response.put("error_code", "001");
            response.put("error_message", e.getMessage());
            response.put("data", null);

            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);

        } catch (Exception e) {
            LOGGER.error("Unexpected error: get_fiscal_year failed", e);

            response.put("error_code", "500");
            response.put("error_message", "System busy, please try again!!!, Internal server error");
            response.put("data", null);

            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    @PostMapping("/refresh-token")
    public ResponseEntity<Map<String, Object>> refreshToken(@RequestBody Map<String, Object> request) throws Exception {
        Map<String, Object> rs = authService.refreshToken(request);
        // A refresh token issued before the sessions were ended cannot start a new one.
        Object refresh = request.get("refreshToken");
        if (refresh != null && sessions.revoked(((Map<?, ?>) rs.get("user")).get("uId"),
                jwtUtils.extractClaim(refresh.toString(), io.jsonwebtoken.Claims::getIssuedAt)))
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Phiên đăng nhập đã kết thúc."));
        return ResponseEntity.ok(rs);
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(HttpServletRequest http,@RequestBody Map<String, Object> request) {
        try {
            Map<String, Object> rs = authService.logout(request);
            if ("1".equals(http.getHeader("X-TrustBook-Session")))
                return ResponseEntity.ok().header("Set-Cookie",sessionCookie(http,"",true)).body(rs);
            return ResponseEntity.ok(rs);
        }
        catch (Exception e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", e));
        }
    }

    @PostMapping("/register")
    public ResponseEntity<String> register(@RequestAttribute("user") Map<String,Object> user, @RequestBody Map<String,String> request) throws java.sql.SQLException {
        String username = request.get("username");
        users.create(user, new PortalUserService.NewUser(username, request.get("password"),
                request.get("email"), request.getOrDefault("fullname", username)));
        return new ResponseEntity<>("User registered successfully", HttpStatus.CREATED);
    }

}
