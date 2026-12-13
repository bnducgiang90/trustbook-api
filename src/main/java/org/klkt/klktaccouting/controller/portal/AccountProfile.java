package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.klkt.klktaccouting.security.JwtUtils;
import org.klkt.klktaccouting.security.SessionCookies;
import org.klkt.klktaccouting.security.SessionGuard;
import org.klkt.klktaccouting.service.portal.AccountService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/account")
public class AccountProfile {
    private final AccountService accounts;
    private final SessionGuard sessions;
    private final JwtUtils jwt;
    private final UserDetailsService users;
    private final ObjectMapper mapper;

    public AccountProfile(AccountService accounts, SessionGuard sessions, JwtUtils jwt,
                          UserDetailsService users, ObjectMapper mapper) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.jwt = jwt;
        this.users = users;
        this.mapper = mapper;
    }

    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static String uid(Map<String, Object> user) {
        Object uid = user == null ? null : user.get("uid");
        if (uid == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return uid.toString();
    }

    private ObjectNode scope(Map<String,Object> user) {
        return mapper.createObjectNode().put("uid",uid(user));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<JsonNode> invalid(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(mapper.createObjectNode().put("message",error.getMessage()));
    }

    @GetMapping("/profile")
    public JsonNode profile(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        var row = accounts.profile(scope(user));
        if (row.isMissingNode()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return row;
    }

    @PutMapping("/profile")
    public JsonNode update(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        if (!input.isObject()) throw bad("Thiếu thông tin.");
        return accounts.update(scope(user),input);
    }

    @PutMapping("/password")
    public ResponseEntity<JsonNode> password(@RequestAttribute("user") Map<String,Object> user,
            @RequestBody JsonNode input, HttpServletRequest request) throws SQLException {
        var result = accounts.password(scope(user),input);
        if ("limit".equals(result.path("error").asText())) throw new ResponseStatusException(
                HttpStatus.TOO_MANY_REQUESTS,"Bạn đã thử đổi mật khẩu quá nhiều lần. Thử lại sau ít phút.");
        if (result.has("error")) throw bad(result.get("error").asText());
        var details = users.loadUserByUsername(result.required("username").asText());
        Map<String,Object> claims = mapper.convertValue(accounts.identity(result),new TypeReference<>() {});
        claims.put("financialYear",user.get("financialYear"));
        String token = jwt.generateToken(details,claims);
        var response = ResponseEntity.ok().header("Cache-Control","no-store");
        var body = mapper.createObjectNode().put("changed",true);
        if ("1".equals(request.getHeader("X-TrustBook-Session"))) {
            return response.header("Set-Cookie",SessionCookies.header(request,token,false)).body(body);
        }
        return response.body(body.put("accessToken",token));
    }

    @PostMapping("/sessions/end")
    public ResponseEntity<JsonNode> endSessions(@RequestAttribute("user") Map<String,Object> user, HttpServletRequest request) {
        sessions.endAll(uid(user));
        return ResponseEntity.ok().header("Set-Cookie",SessionCookies.header(request,"",true))
                .body(mapper.createObjectNode().put("ended",true));
    }

    @PutMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public JsonNode avatar(@RequestAttribute("user") Map<String,Object> user, @RequestPart("file") MultipartFile file)
            throws IOException, SQLException {
        if (file == null || file.isEmpty()) throw bad("Chọn một ảnh.");
        if (file.getSize() > AvatarImages.MAX_BYTES) throw bad("Ảnh tối đa 2 MB.");
        return accounts.avatar(scope(user).put("content",AvatarImages.normalize(file.getBytes())));
    }

    @DeleteMapping("/avatar")
    public JsonNode removeAvatar(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return accounts.avatar(scope(user));
    }

    @GetMapping("/avatar/{uid}")
    public ResponseEntity<byte[]> picture(@RequestAttribute("user") Map<String,Object> user, @PathVariable String uid)
            throws SQLException, IOException {
        uid(user);
        if (uid.length() > 64) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var content = accounts.picture(mapper.createObjectNode().put("uid",uid));
        if (content.isMissingNode()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(1,TimeUnit.DAYS).cachePrivate())
                .header("X-Content-Type-Options","nosniff").body(content.binaryValue());
    }
}
