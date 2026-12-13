package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.commerce.RegistrationRepository;
import org.klkt.klktaccouting.security.SessionGuard;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.CONFLICT;
import static org.klkt.klktaccouting.core.security.RegistrationRules.*;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=SQLException.class)
public class RegistrationTransactions {
    private final RegistrationRepository db;
    private final MailDataService mail;
    private final RateService rates;
    private final SessionGuard sessions;
    private final ObjectMapper mapper;
    @Value("${app.jwt.secret}") private String pepper;
    @Value("${trustbook.code-ip-limit:20}") private int ipLimit;
    @Value("${trustbook.code-global-limit:200}") private int globalLimit;

    private void limit(String kind,String key,int max,String message) throws SQLException {
        if (!rates.hit(mapper.createObjectNode().put("kind",kind).put("key",key).put("max",max).put("seconds",3600)).asBoolean())
            throw new SQLException(message,"TB429");
    }

    public JsonNode throttle(JsonNode scope) throws SQLException {
        String message="Bạn đã yêu cầu mã quá nhiều lần. Thử lại sau ít phút.";
        limit("code-ip",scope.required("ip").asText(),ipLimit,message);
        limit("code-email",scope.required("email").asText(),5,message);
        limit("code-all","all",globalLimit,"Hệ thống đang nhận quá nhiều yêu cầu mã. Thử lại sau ít phút.");
        return mapper.nullNode();
    }

    private void enqueue(String template,String email,int priority,JsonNode data,String ref) {
        var message=mapper.createObjectNode().put("key",template+":"+ref).put("template",template)
                .put("recipient",email).put("priority",priority);
        mail.enqueue(message.set("data",data));
    }

    private String fingerprint(String email,String code) {
        return digest(email+":"+code+":"+pepper);
    }

    public JsonNode issue(JsonNode scope) throws SQLException {
        boolean reset="reset".equals(scope.required("purpose").asText());
        boolean known=!db.known(scope).isEmpty() || reset && db.legacy(scope).size()==1;
        if (!known && reset) return mapper.nullNode();
        String email=scope.required("email").asText(),code=newCode();
        ObjectNode p=scope.deepCopy();
        p.put("digest",fingerprint(email,code)).put("purpose",known?"reset":"signup");
        if (db.issue(p).get(0).required("changed").asBoolean())
            enqueue(known?"E02":"E01",email,1,mapper.createObjectNode().put("code",code),email+":"+UUID.randomUUID());
        return mapper.nullNode();
    }

    // The caller reports the outcome after this transaction commits the attempt counter.
    public JsonNode verify(JsonNode scope,JsonNode code) throws SQLException {
        var row=db.attempt(scope).path(0);
        if (row.isMissingNode() || row.required("attempts").asInt()>5) {
            db.consume(scope);
            return mapper.getNodeFactory().textNode("expired");
        }
        String candidate=fingerprint(scope.required("email").asText(),code.asText());
        if (!MessageDigest.isEqual(row.required("digest").asText().getBytes(StandardCharsets.UTF_8),
                candidate.getBytes(StandardCharsets.UTF_8))) return mapper.getNodeFactory().textNode("wrong");
        db.consume(scope);
        return mapper.getNodeFactory().textNode("ok");
    }

    public JsonNode save(JsonNode params,JsonNode input) throws SQLException {
        String email=params.required("email").asText();
        ObjectNode p=params.deepCopy();
        boolean legacy=p.hasNonNull("uid");
        if (!legacy) {
            var existing=db.lock(p).path(0);
            if (!existing.isMissingNode()) p.set("uid",existing.required("user_id"));
        }
        if (p.hasNonNull("uid")) {
            if (legacy) db.legacychange(p);
            else db.change(p);
            sessions.endAll(p.get("uid").asText());
            if (!legacy && input.path("marketing").asBoolean()) db.marketing(p);
            enqueue("E04",email,2,mapper.createObjectNode().put("at",Instant.now().toString()),email+":"+UUID.randomUUID());
        } else {
            if (!db.used(p).isEmpty()) throw new CommerceProblem(CONFLICT,"Email đã thuộc tài khoản kế toán. Dùng tài khoản hiện có.");
            if (!db.reserve(p).get(0).required("changed").asBoolean()) throw new CommerceProblem(CONFLICT,"Tên đăng nhập đã tồn tại.");
            p.put("holding","TBUSR-"+UUID.randomUUID().toString().replace("-","").substring(0,24));
            String uid=db.create(p).get(0).required("uid").asText();
            if (input.path("marketing").asBoolean()) db.marketing(p);
            var data=mapper.createObjectNode();
            if (input.hasNonNull("plan")) data.set("plan",input.get("plan"));
            if (input.hasNonNull("months")) data.set("months",input.get("months"));
            enqueue("E03",email,3,data,uid);
        }
        return mapper.nullNode();
    }
}
