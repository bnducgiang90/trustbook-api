package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.integration.mail.BrevoMail;
import org.klkt.klktaccouting.repository.commerce.RegistrationRepository;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import java.sql.SQLException;
import java.util.Set;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;
import static org.klkt.klktaccouting.core.security.RegistrationRules.*;

@Service
@RequiredArgsConstructor
public class RegistrationService {
    private final RegistrationRepository db;
    private final RegistrationTransactions transactions;
    private final PasswordEncoder encoder;
    private final ObjectMapper mapper;
    private final BrevoMail brevo;
    @Value("${trustbook.mail.from:}") private String sender;
    @Value("${spring.mail.host:}") private String smtp;
    @Value("${trustbook.terms-version:2026-12-07}") private String terms;

    private boolean available() {
        return !sender.isBlank() && (brevo.enabled()?brevo.ready():!smtp.isBlank());
    }

    public JsonNode availability(JsonNode scope) {
        return mapper.createObjectNode().put("available",available()).put("termsVersion",terms);
    }

    public JsonNode start(JsonNode context,JsonNode input) throws SQLException {
        if (!available()) throw new CommerceProblem(UNAVAILABLE,"Chưa kết nối email xác thực.");
        String address=email(input.path("email").asText(null));
        String purpose=input.path("purpose").asText("");
        if (purpose.isBlank()) purpose="signup";
        if (!Set.of("signup","reset").contains(purpose)) throw new CommerceProblem(INVALID,"Yêu cầu không hợp lệ.");
        var scope=mapper.createObjectNode().put("email",address).put("purpose",purpose);
        scope.set("ip",context.required("ip"));
        transactions.throttle(scope);
        return transactions.issue(scope);
    }

    public JsonNode confirm(JsonNode context,JsonNode input) throws SQLException {
        if (!input.isObject()) throw new CommerceProblem(INVALID,"Thiếu thông tin.");
        String address=email(input.path("email").asText(null));
        String code=input.path("code").asText("").replaceAll("\\s","");
        if (!code.matches("[0-9]{6}")) throw new CommerceProblem(INVALID,"Mã xác thực gồm 6 chữ số.");
        String secret=input.path("password").textValue();
        password(secret,address);
        var p=mapper.createObjectNode().put("email",address);
        if (db.known(p).isEmpty()) {
            var legacy=db.legacy(p);
            if (legacy.size()==1 && !db.reset(p).isEmpty()) p.set("uid",legacy.get(0).required("u_id"));
            else {
                if (!input.path("terms").asBoolean()) throw new CommerceProblem(INVALID,"Cần đồng ý Điều khoản sử dụng và Chính sách dữ liệu.");
                String name=input.path("name").asText("");
                if (name.isBlank() || name.length()>100) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
                p.put("name",name.strip()).put("phone",phone(input.path("phone").asText(null),false)).put("terms",terms);
                p.set("ip",context.required("ip"));
            }
        }
        var result=transactions.verify(mapper.createObjectNode().put("email",address),mapper.getNodeFactory().textNode(code));
        switch (result.asText()) {
            case "ok" -> { return transactions.save(p.put("hash",encoder.encode(secret)),input); }
            case "wrong" -> throw new CommerceProblem(INVALID,"Mã xác thực không đúng.");
            default -> throw new CommerceProblem(INVALID,"Mã đã hết hiệu lực. Vui lòng xin mã mới.");
        }
    }
}
