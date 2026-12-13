package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.AccountRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static org.klkt.klktaccouting.core.text.AccountRules.*;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Service
@Transactional(rollbackFor = SQLException.class)
public class AccountService {
    private final AccountRepository accounts;
    private final PasswordEncoder encoder;
    private final ObjectMapper mapper;

    public AccountService(AccountRepository accounts, PasswordEncoder encoder, ObjectMapper mapper) {
        this.accounts = accounts;
        this.encoder = encoder;
        this.mapper = mapper;
    }

    public JsonNode profile(JsonNode scope) throws SQLException {
        return accounts.profile(scope).path(0);
    }

    public JsonNode update(JsonNode scope, JsonNode input) throws SQLException {
        ObjectNode params = scope.deepCopy();
        params.put("fullName",text(input.path("fullName").asText(null),2,100,"Họ tên"));
        params.put("phone",phone(input.path("phone").asText(null)));
        params.put("address",text(input.path("address").asText(null),0,200,"Địa chỉ"));
        params.put("title",text(input.path("title").asText(null),0,100,"Chức danh"));
        if (input.hasNonNull("marketing")) params.put("marketing",mapper.convertValue(input.get("marketing"),Boolean.class));
        return accounts.update(params).required(0);
    }

    public JsonNode avatar(JsonNode params) throws SQLException {
        return accounts.avatar(params).required(0);
    }

    public JsonNode picture(JsonNode params) throws SQLException {
        return accounts.picture(params).path(0).path("content");
    }

    public JsonNode password(JsonNode scope, JsonNode input) throws SQLException {
        String current = input.path("current").asText("");
        if (current.isEmpty()) throw new IllegalArgumentException("Nhập mật khẩu hiện tại.");
        var row = accounts.attempt(scope).required(0);
        if (row.has("error")) return row;
        // Refused attempts count towards the hourly limit, including policy failures.
        if (!encoder.matches(current,row.path("hash_password").asText("")))
            return mapper.createObjectNode().put("error","Mật khẩu hiện tại chưa đúng.");
        String next = input.path("next").asText(null);
        try {
            checkPassword(next,current,row.path("email").asText(null),row.path("username").asText(null));
        } catch (IllegalArgumentException refused) {
            return mapper.createObjectNode().put("error",refused.getMessage());
        }
        ObjectNode params = scope.deepCopy();
        Instant now = Instant.now();
        params.put("hash",encoder.encode(next)).put("at",now.truncatedTo(ChronoUnit.SECONDS).toString())
                .put("changedAt",now.toString());
        accounts.change(params).required(0).required("changed");
        return mapper.createObjectNode().set("username",row.required("username"));
    }

    public JsonNode identity(JsonNode params) throws SQLException {
        var identity = accounts.identity(params).required(0);
        ObjectNode claims = mapper.createObjectNode();
        for (String key : new String[]{"u_id","username","email","fullname","org_u_id","tax_code"}) {
            claims.set(key,identity.get(key));
        }
        return claims;
    }
}
