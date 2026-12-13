package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.ProviderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.net.URI;
import java.sql.SQLException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=SQLException.class)
public class ProviderService {
    private final ProviderRepository db;
    private final ObjectMapper mapper;

    private String field(JsonNode input,String key,int length) {
        String value=input.path(key).asText("");
        if (value.isBlank() || value.length()>length) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
        return value.strip();
    }

    private String uuid(JsonNode value,String error) {
        try {
            return UUID.fromString(value.asText("")).toString();
        } catch (IllegalArgumentException failure) {
            throw new CommerceProblem(INVALID,error);
        }
    }

    public JsonNode create(JsonNode scope,JsonNode input) throws SQLException {
        ObjectNode p=scope.deepCopy();
        String kind="consult";
        if (scope.hasNonNull("wid")) {
            if (db.member(scope).isEmpty()) throw new CommerceProblem(FORBIDDEN,null);
            kind=input.path("kind").asText("");
            if (!Set.of("change","reconcile","refund","handover","invoice","retention").contains(kind))
                throw new CommerceProblem(INVALID,"Loại yêu cầu không hợp lệ.");
            if ("retention".equals(kind) && db.expired(scope).isEmpty())
                throw new CommerceProblem(INVALID,"Chủ không gian có thể yêu cầu xử lý dữ liệu sau khi hết hạn.");
            if ("invoice".equals(kind)) {
                String error="Chọn hóa đơn đã phát hành trong không gian này.";
                p.put("orderId",uuid(input.path("orderId"),error));
                if (db.invoice(p).isEmpty()) throw new CommerceProblem(INVALID,error);
            }
        }
        if (input.hasNonNull("plan") && !Set.of("Mini","Basic","Pro","Partner").contains(input.get("plan").asText()))
            throw new CommerceProblem(INVALID,"Gói không hợp lệ.");
        String email=field(input,"email",80).toLowerCase(Locale.ROOT);
        if (!email.matches("[a-z0-9_.+%-]+@[a-z0-9.-]+[.][a-z]{2,}")) throw new CommerceProblem(INVALID,"Email không hợp lệ.");
        String id=UUID.randomUUID().toString();
        p.put("id",id).put("kind",kind).put("email",email).put("description",field(input,"description",1500));
        db.create(p.set("plan",input.get("plan")));
        return mapper.createObjectNode().put("id",id);
    }

    public JsonNode transition(JsonNode scope,JsonNode input) throws SQLException {
        String note=field(input,"note",1000);
        if (db.lockmember(scope).isEmpty()) throw new CommerceProblem(FORBIDDEN,null);
        String state=input.path("state").asText("");
        String before=switch(state) {
            case "working" -> "open";
            case "resolved" -> "working";
            case "open" -> "resolved";
            default -> throw new CommerceProblem(INVALID,"Trạng thái không hợp lệ.");
        };
        ObjectNode p=scope.deepCopy();
        if (!db.transition(p.put("before",before).put("state",state).put("note",note)).get(0).required("changed").asBoolean())
            throw new CommerceProblem(CONFLICT,"Tải lại yêu cầu và kiểm tra tiến độ hiện tại.");
        return mapper.createObjectNode().put("state",state);
    }

    public JsonNode invoices(JsonNode scope) throws SQLException {
        return db.feed(scope);
    }

    private String lookup(JsonNode input) {
        String url=field(input,"lookupUrl",1500);
        try {
            URI uri=URI.create(url);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null) return url;
        } catch (IllegalArgumentException ignored) {
            // Invalid URI has the same response as an unsupported scheme.
        }
        throw new CommerceProblem(INVALID,"Liên kết tra cứu không hợp lệ.");
    }

    private Instant issued(JsonNode input,String error) {
        try {
            JsonNode value=input.path("issuedAt");
            if (value.isNumber()) {
                var seconds=value.decimalValue();
                return Instant.ofEpochSecond(seconds.longValue(),seconds.remainder(java.math.BigDecimal.ONE).movePointRight(9).longValue());
            }
            return Instant.parse(value.asText(""));
        } catch (DateTimeException invalid) {
            throw new CommerceProblem(INVALID,error);
        }
    }

    public JsonNode replace(JsonNode scope,JsonNode input) throws SQLException {
        String error="Thiếu ngày phát hành hoặc yêu cầu điều chỉnh.";
        Instant date=issued(input,error);
        ObjectNode p=scope.deepCopy();
        p.put("caseId",uuid(input.path("caseId"),error));
        String ref=field(input,"reference",150),url=lookup(input);
        String buyer=field(input,"buyer",150),address=field(input,"address",350);
        var original=db.cases(p).path(0);
        if (original.isMissingNode()) throw new CommerceProblem(MISSING,null);
        var prior=db.prior(p).path(0);
        if (!prior.isMissingNode()) {
            if (ref.equals(prior.path("reference").asText()) && buyer.equals(prior.path("buyer_name").asText())
                    && address.equals(prior.path("address").asText()) && url.equals(prior.path("lookup_url").asText())
                    && Instant.parse(prior.required("issued_at").asText()).equals(date.truncatedTo(ChronoUnit.MICROS)))
                return mapper.nullNode();
            throw new CommerceProblem(CONFLICT,"Yêu cầu đã có chứng từ thay thế.");
        }
        if ("resolved".equals(original.path("state").asText()) || ref.equals(original.path("reference").asText())
                || date.isBefore(Instant.parse(original.required("issued_at").asText())))
            throw new CommerceProblem(CONFLICT,"Kiểm tra ngày, ký hiệu và trạng thái yêu cầu.");
        db.replace(p.put("reference",ref).put("issuedAt",date.toString()).put("lookupUrl",url).put("buyer",buyer).put("address",address));
        return mapper.nullNode();
    }

    public JsonNode confirm(JsonNode scope,JsonNode input) throws SQLException {
        var current=db.lock(scope).path(0);
        if (current.isMissingNode()) throw new CommerceProblem(MISSING,null);
        if (current.hasNonNull("issued_by")) throw new CommerceProblem(CONFLICT,"Hóa đơn đã được nhân viên ghi nhận thủ công.");
        String state=input.path("state").asText("");
        if ("issued".equals(current.path("state").asText())) {
            if (!"issued".equals(state) || !Objects.equals(current.get("reference"),input.get("reference")))
                throw new CommerceProblem(CONFLICT,"Hóa đơn đã phát hành.");
            return mapper.nullNode();
        }
        if ("error".equals(state)) {
            db.failed(scope);
            return mapper.nullNode();
        }
        String error="Trạng thái hoặc ngày phát hành không hợp lệ.";
        if (!"issued".equals(state)) throw new CommerceProblem(INVALID,error);
        Instant date=issued(input,error);
        ObjectNode p=scope.deepCopy();
        db.issue(p.put("reference",field(input,"reference",150)).put("issuedAt",date.toString()).put("lookupUrl",lookup(input)));
        return mapper.nullNode();
    }
}
