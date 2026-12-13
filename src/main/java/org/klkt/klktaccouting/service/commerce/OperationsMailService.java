package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.integration.mail.MailTemplates;
import org.klkt.klktaccouting.integration.mail.MailModels;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.OperationsMailRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.SQLException;
import java.util.*;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;

@Service
@RequiredArgsConstructor
public class OperationsMailService {
    private final OperationsMailRepository db;
    private final MailDataService mail;
    private final StaffService staff;
    private final MailTemplates templates;
    private final MailModels models;
    private final ObjectMapper mapper;
    @Value("${trustbook.mail.daily-limit:500}") private int dailyLimit;

    private String template(JsonNode input) {
        String code=input.path("template").asText("");
        if (!MailTemplates.CODES.contains(code)) throw new CommerceProblem(INVALID,"Chọn mẫu thư.");
        return code;
    }

    public JsonNode list(JsonNode scope) {
        return mapper.valueToTree(MailTemplates.CATALOG);
    }

    public JsonNode preview(JsonNode scope,JsonNode input) {
        String code=template(input);
        return mapper.valueToTree(templates.render(code,models.sample(code)));
    }

    private void audit(JsonNode scope,String action,String ref,JsonNode detail) {
        ObjectNode event=scope.deepCopy();
        staff.log(event.put("action",action).put("ref",ref).set("detail",detail));
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode test(JsonNode scope,JsonNode input) throws SQLException {
        boolean all=input.path("all").isBoolean() && input.get("all").asBoolean();
        String code=all?"all":template(input);
        String email=input.path("to").asText("").strip().toLowerCase(Locale.ROOT);
        if (email.isEmpty()) {
            email=db.email(scope).path(0).path("email").asText("");
            if (email.isEmpty()) throw new CommerceProblem(INVALID,"Tài khoản vận hành chưa có email. Nhập địa chỉ nhận thư thử.");
        } else {
            if (email.length()>80) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
            if (!email.matches("[a-z0-9_.+%-]+@[a-z0-9.-]+[.][a-z]{2,}")) throw new CommerceProblem(INVALID,"Email không hợp lệ.");
        }
        int count=0;
        for (var entry:MailTemplates.CATALOG) {
            if (!all && !entry.required("code").asText().equals(code)) continue;
            var message=mapper.createObjectNode().put("key","test-"+UUID.randomUUID()).put("template",entry.required("code").asText())
                    .put("recipient",email.strip().toLowerCase(Locale.ROOT)).put("priority",2);
            message.putObject("data").put("sample",true);
            mail.enqueue(message);
            count++;
        }
        var result=mapper.createObjectNode().put("to",email).put("count",count);
        audit(scope,"mail.test",code,result);
        return result.put("state","queued");
    }

    public JsonNode status(JsonNode scope) throws SQLException {
        ObjectNode row=db.status(scope).get(0).deepCopy();
        var last=db.last(scope).path(0);
        row.put("dailyLimit",dailyLimit);
        row.set("lastError",last.get("last_error"));
        row.set("lastErrorAt",last.get("at"));
        return row.set("lastErrorTemplate",last.get("template"));
    }

    public JsonNode history(JsonNode scope) throws SQLException {
        return db.history(scope);
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode resend(JsonNode scope,JsonNode input) throws SQLException {
        String code=template(input);
        if (!Set.of("E05","E10","E14").contains(code))
            throw new CommerceProblem(INVALID,"Chỉ gửi lại được thư đơn hàng, thanh toán thành công và hóa đơn.");
        ObjectNode params=scope.deepCopy();
        var originals=db.originals(params.put("template",code));
        if (originals.isEmpty()) throw new CommerceProblem(MISSING,"Đơn chưa có thư mẫu này để gửi lại.");
        int queued=0;
        for (var original:originals) {
            String base=original.required("event_key").asText()+":resend:";
            long n=db.count(params.put("pattern",base+"%")).get(0).required("count").asLong()+1;
            ObjectNode message=original.deepCopy();
            message.set("order",scope.required("order"));
            if (mail.enqueue(message.put("key",base+n).put("template",code).put("priority",3)).asBoolean()) queued++;
        }
        audit(scope,"mail.resend",scope.required("order").asText(),mapper.createObjectNode().put("template",code).put("count",queued));
        return mapper.createObjectNode().put("queued",queued);
    }
}
