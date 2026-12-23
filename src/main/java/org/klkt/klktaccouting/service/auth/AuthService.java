package org.klkt.klktaccouting.service.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.auth.AuthRepository;
import org.klkt.klktaccouting.security.JwtUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.Year;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = SQLException.class)
public class AuthService {
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    private final ObjectMapper mapper;
    private final JwtUtils jwt;
    private final AuthenticationManager manager;
    private final AuthRepository repository;

    private ObjectNode identity(String name) throws SQLException {
        var user = repository.identity(mapper.createObjectNode().put("username",name)).required(0);
        return user.deepCopy();
    }

    private ObjectNode session(UserDetails principal,ObjectNode user) {
        Map<String,Object> claims = mapper.convertValue(user,new TypeReference<>() {});
        var result = mapper.createObjectNode().put("accessToken",jwt.generateToken(principal,claims))
                .put("refreshToken",jwt.generateRefreshToken(principal,claims.get("financialYear")))
                .put("tokenType","Bearer").put("expiresIn",jwt.getJwtExpirationMs());
        var info = result.putObject("user");
        info.set("uId",user.required("u_id"));
        info.set("orgId",user.required("org_u_id"));
        info.set("email",user.required("email"));
        info.set("taxCode",user.required("tax_code"));
        return result;
    }

    public JsonNode login(JsonNode input) throws SQLException {
        String identifier = input.required("username").asText().strip();
        var resolved = repository.identifier(mapper.createObjectNode().put("identifier",identifier));
        String name = resolved.path(0).path("username").asText(identifier);
        var authentication = manager.authenticate(new UsernamePasswordAuthenticationToken(name,input.required("password").asText()));
        var user = identity(name);
        String home = user.required("tax_code").asText();
        String requested = input.path("mst").asText("");
        String unit = requested.isBlank() ? home : requested.trim();
        var scope = mapper.createObjectNode().put("mst",unit);
        if (!unit.equals(home) && repository.access(scope.deepCopy().put("uid",user.required("u_id").asText())).isEmpty()) {
            throw new AccessDeniedException("Tài khoản chưa có quyền vào đơn vị có mã số thuế này.");
        }
        var year = input.path("financialYear");
        if (year.asText("").isBlank()) year = repository.latest(scope).path(0).path("year");
        if (year.isMissingNode() || year.isNull()) year = mapper.valueToTree(Year.now(VIETNAM).getValue());
        user.set("financialYear",year);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        var result = session((UserDetails)authentication.getPrincipal(),user);
        result.withObject("/user").put("unit",unit).set("financialYear",year);
        return result;
    }

    public JsonNode refreshToken(JsonNode input) throws Exception {
        String refresh = input.required("refreshToken").asText();
        if (!jwt.validateToken(refresh)) throw new Exception("Invalid refresh token");
        var user = identity(jwt.extractUsername(refresh));
        Object year = jwt.extractClaim(refresh,claims -> claims.get("financialYear"));
        user.set("financialYear",mapper.valueToTree(year));
        return session(new User(user.required("username").asText(),user.required("hash_password").asText(),List.of()),user);
    }

    public JsonNode years(JsonNode params) throws SQLException {
        var rows = repository.years(mapper.createObjectNode().put("tax_code",params.required("tax_code").asText().strip())
                .put("table_code","tbldmnamtaichinh"));
        // Placeholder rows such as year 0 are not working years.
        var years = mapper.createArrayNode();
        for (var row : rows) {
            if (row.path("namtc").asInt() >= 1900) years.add(row);
        }
        years.forEach(row -> ((ObjectNode) row).put("total", years.size()));
        var response = mapper.createObjectNode().put("error_code","000").put("error_message","");
        var data = response.putObject("data");
        data.put("total", years.size());
        data.set("items",years);
        // The year the sign-in page preselects, the same rule as everywhere else; null when the unit has none.
        var latest = repository.latest(mapper.createObjectNode().put("mst",params.required("tax_code").asText().strip()));
        data.set("default_year", latest.path(0).hasNonNull("year") ? latest.path(0).get("year") : mapper.nullNode());
        return response;
    }
}
