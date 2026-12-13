package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.repository.portal.UnitRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

@Service
public class PortalUserService {
    private final UnitRepository repository;
    private final PasswordEncoder encoder;
    private final ObjectMapper mapper;

    public PortalUserService(UnitRepository repository, PasswordEncoder encoder, ObjectMapper mapper) {
        this.repository = repository;
        this.encoder = encoder;
        this.mapper = mapper;
    }

    @Transactional(rollbackFor = SQLException.class)
    public JsonNode create(JsonNode context, JsonNode input) throws SQLException {
        String mst = context.path("mst").textValue();
        if (mst == null || mst.isBlank() || !context.hasNonNull("uid")) {
            return mapper.createObjectNode().put("error","scope");
        }
        String username = input.path("username").asText("");
        String password = input.path("password").asText("");
        String email = input.path("email").asText("");
        String name = input.path("name").asText("");
        if (!username.matches("[a-zA-Z0-9_.@-]{3,80}") || password.length() < 12
                || password.getBytes(StandardCharsets.UTF_8).length > 72
                || email.length() > 200 || !email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")
                || name.isBlank() || name.length() > 150) {
            return mapper.createObjectNode().put("error","invalid");
        }
        var params = mapper.createObjectNode().put("mst",mst).put("uid",context.get("uid").asText())
                .put("username",username).put("hash",encoder.encode(password)).put("email",email).put("name",name.strip());
        var rows = repository.createUser(params);
        if (rows.isEmpty()) return mapper.createObjectNode().put("error","conflict");
        return rows.get(0);
    }
}
