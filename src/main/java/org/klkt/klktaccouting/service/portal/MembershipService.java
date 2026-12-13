package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.MembershipRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.klkt.klktaccouting.core.text.MembershipText;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.*;

@Service
@Transactional(rollbackFor = SQLException.class)
public class MembershipService {
    private final MembershipRepository repository;
    private final String pepper;
    private static final SecureRandom RANDOM = new SecureRandom();

    public MembershipService(MembershipRepository repository, @Value("${app.jwt.secret}") String pepper) {
        this.repository = repository;
        this.pepper = pepper;
    }

    private String digest(String uid, String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest((uid + ":transfer:" + code + ":" + pepper).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private ObjectNode error(String key) {
        return JsonNodeFactory.instance.objectNode().put("error",key);
    }

    private ObjectNode target(JsonNode scope, JsonNode input, boolean leave) throws SQLException {
        ObjectNode params = scope.deepCopy();
        params.put("username",input.path("username").asText("").strip());
        var state = repository.scope(params).required(0);
        if (!state.path("manager").asBoolean()) return error("manager");
        if (!state.hasNonNull("target")) return error("unknown");
        if (state.get("target").equals(scope.get("uid"))) return error("self");
        if (!"accountant".equals(state.path("target_role").asText())) return error("role");
        if (leave && state.path("owner").asBoolean()) return error("owner");
        if (leave && state.path("home").asBoolean()) return error("home");
        params.set("target",state.get("target"));
        params.set("email",state.get("email"));
        return params.put("leave",leave);
    }

    public JsonNode history(JsonNode scope) throws SQLException {
        if (!repository.scope(scope).required(0).path("manager").asBoolean()) return error("manager");
        return repository.history(scope);
    }

    public JsonNode issue(JsonNode scope, JsonNode input) throws SQLException {
        var params = target(scope,input,false);
        if (params.has("error")) return params;
        String email = params.path("email").asText("");
        if (email.isBlank()) return error("email");
        String code = String.format(Locale.ROOT,"%06d",RANDOM.nextInt(1_000_000));
        params.put("digest",digest(params.get("uid").asText(),code)).put("code",code);
        var row = repository.issue(params).required(0);
        if (row.has("error")) return row;
        return params.objectNode().put("sentTo",MembershipText.mask(email));
    }

    public JsonNode transfer(JsonNode scope, JsonNode input) throws SQLException {
        String after = input.path("after").asText("accountant");
        if (!Set.of("accountant","leave").contains(after)) return error("after");
        String code = input.path("code").asText("").replaceAll("\\s","");
        if (!code.matches("[0-9]{6}")) return error("code");
        var params = target(scope,input,"leave".equals(after));
        if (params.has("error")) return params;
        var attempt = repository.attempt(params).required(0);
        // Invalid attempts intentionally commit. Only the controller converts this outcome to HTTP 400.
        if (attempt.has("error")) return attempt;
        String expected = digest(params.get("uid").asText(),code);
        if (!MessageDigest.isEqual(attempt.required("digest").asText().getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8))) return error("wrong");
        params.put("digest",expected).put("change",MembershipText.change("transfer","accountant","manager"));
        return repository.transfer(params).required(0);
    }

    public JsonNode leave(JsonNode scope) throws SQLException {
        var state = repository.scope(scope).required(0);
        if (state.path("home").asBoolean()) return error("home");
        if (state.path("owner").asBoolean()) return error("owner");
        return repository.leave(scope).required(0);
    }
}
