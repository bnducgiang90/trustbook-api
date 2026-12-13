package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.commerce.InvitationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.SQLException;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=SQLException.class)
public class InvitationService {
    private final InvitationRepository repository;
    private final MailDataService mail;
    private final ObjectMapper mapper;

    private SQLException forbidden() {
        return new SQLException("Forbidden invitation","TB403");
    }

    public JsonNode invite(JsonNode scope,JsonNode input) throws SQLException {
        ObjectNode params=scope.deepCopy();
        String email=input.path("email").asText("");
        if (email.isBlank() || email.length()>80) throw new SQLException("Kiểm tra trường bắt buộc.","TB400");
        email=email.strip().toLowerCase(Locale.ROOT);
        if (!email.matches("[a-z0-9_.+%-]+@[a-z0-9.-]+[.][a-z]{2,}")) throw new SQLException("Email không hợp lệ.","TB400");
        String role=input.path("role").asText("");
        if (!Set.of("billing","viewer","member").contains(role)) throw new SQLException("Vai trò không hợp lệ.","TB400");
        var owner=repository.owner(scope).path(0);
        if (owner.isMissingNode()) throw forbidden();
        params.put("email",email).put("role",role).putNull("mst");
        if ("member".equals(role)) {
            params.set("mst",input.get("mst"));
            if (repository.manager(params).isEmpty()) throw forbidden();
        }
        if (!repository.member(params).isEmpty()) throw new SQLException("Người dùng đã là thành viên.","TB409");
        var prior=repository.prior(params).path(0);
        if (!prior.isMissingNode()) {
            if (prior.required("mst").equals(params.get("mst")) && role.equals(prior.required("role").asText())) {
                return mapper.createObjectNode().set("id",prior.required("id"));
            }
            throw new SQLException("Đã có lời mời khác cho email này.","TB409");
        }
        if (repository.usage(scope).get(0).required("seats").asLong()>=owner.required("seat_limit").asLong()) {
            throw new SQLException("Đã đạt hạn mức người dùng.","TB409");
        }
        String id=UUID.randomUUID().toString();
        repository.create(params.put("id",id));
        var message=mapper.createObjectNode().put("key","invite-"+id).put("recipient",email).put("template","E16").put("priority",4);
        message.set("workspace",scope.required("wid"));
        message.putObject("data").put("invitation",id);
        return mapper.createObjectNode().put("id",id).set("mailed",mail.enqueue(message));
    }

    public JsonNode accept(JsonNode params) throws SQLException {
        var row=repository.lock(params).path(0);
        if (row.isMissingNode()) throw forbidden();
        if (row.hasNonNull("accepted_by")) {
            if (!row.get("accepted_by").equals(params.get("uid"))) throw forbidden();
            return mapper.createObjectNode().set("workspace",row.required("workspace"));
        }
        ObjectNode invite=row.deepCopy();
        var result=repository.accept(invite.set("uid",params.required("uid")));
        if (result.isEmpty()) throw forbidden();
        return result.get(0);
    }
}
