package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.BillingRepository;
import org.klkt.klktaccouting.repository.commerce.OrderRepository;
import org.klkt.klktaccouting.repository.commerce.SettlementRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;
import static org.klkt.klktaccouting.core.time.SubscriptionCalendar.*;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=SQLException.class)
public class SettlementService {
    public static final Pattern CODE = Pattern.compile("(?<![\\p{L}\\p{N}])TB[0-9]{6}(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE);
    private final SettlementRepository repository;
    private final BillingRepository billing;
    private final OrderRepository orders;
    private final ObjectMapper mapper;

    private Instant instant(JsonNode value) {
        return OffsetDateTime.parse(value.asText()).toInstant();
    }

    private String field(JsonNode input,String key,int limit) {
        String value=input.path(key).asText("");
        if (value.isBlank() || value.length()>limit) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
        return value.strip();
    }

    private JsonNode review(ObjectNode params,String reason) throws SQLException {
        return repository.review(params.put("reason",reason)).get(0);
    }

    public JsonNode receive(JsonNode input) throws SQLException {
        // Preserve the old Jackson long binding at the boundary, including overflow checks.
        BigDecimal received;
        try {
            received=input.hasNonNull("amount") ? BigDecimal.valueOf(mapper.treeToValue(input.get("amount"),long.class)) : BigDecimal.ZERO;
        } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException error) {
            throw new CommerceProblem(INVALID,"Giao dịch thiếu ngày hoặc số tiền.");
        }
        if (!input.hasNonNull("sourceAt") || received.signum()<=0) {
            throw new CommerceProblem(INVALID,"Giao dịch thiếu ngày hoặc số tiền.");
        }
        var params=mapper.createObjectNode().put("source",field(input,"source",80))
                .put("reference",field(input,"reference",160));
        String memo=input.path("memo").asText("");
        if (memo.length()>1000) throw new CommerceProblem(INVALID,"Nội dung giao dịch quá dài.");
        Instant at;
        try {
            at=instant(input.required("sourceAt"));
        } catch (DateTimeException error) {
            throw new CommerceProblem(INVALID,"Giao dịch thiếu ngày hoặc số tiền.");
        }
        params.put("memo",memo).put("amount",received).put("sourceAt",at.toString());
        var row=repository.register(params).get(0);
        if (!row.required("inserted").asBoolean()) {
            if (row.required("amount").decimalValue().compareTo(received)!=0 || !memo.equals(row.path("memo").asText())
                    || !instant(row.required("source_at")).truncatedTo(ChronoUnit.MILLIS).equals(at.truncatedTo(ChronoUnit.MILLIS))) {
                throw new CommerceProblem(CONFLICT,"Tham chiếu đã có với nội dung khác.");
            }
            return mapper.createObjectNode().set("state",row.get("state"));
        }
        var codes=CODE.matcher(memo);
        String code=codes.find() ? codes.group().toUpperCase(Locale.ROOT) : null;
        if (code==null || codes.find()) return review(params,"Mã chuyển khoản thiếu hoặc không duy nhất");
        var link=repository.link(params.put("code",code)).path(0);
        if (link.isMissingNode()) return review(params,"Mã không có đơn");
        params.set("id",link.required("id"));
        params.set("applied",params.required("amount"));
        var result=apply(params,true,false);
        return mapper.createObjectNode().set("state",result.required("state"));
    }

    public JsonNode allocate(JsonNode input) {
        ObjectNode params=input.deepCopy();
        boolean manual=params.has("applied");
        try {
            var row=repository.held(params).path(0);
            if (!"review".equals(row.path("state").asText())) {
                throw new CommerceProblem(CONFLICT,manual ? "Giao dịch không còn ở trạng thái chờ ghi." :
                        "Giao dịch không còn ở hàng chờ đối soát.");
            }
            if (!manual) params.set("applied",row.required("amount"));
            var amount=params.required("applied").decimalValue();
            if (amount.signum()<=0 || amount.compareTo(row.required("amount").decimalValue())>0) {
                throw new CommerceProblem(INVALID,"Số tiền ghi vào đơn không hợp lệ.");
            }
            return apply(params,false,manual);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot apply receipt",error);
        }
    }

    private JsonNode apply(ObjectNode params,boolean inbound,boolean manual) throws SQLException {
        var space=repository.workspace(params).path(0);
        if (space.isMissingNode()) throw new CommerceProblem(INVALID,"Không tìm thấy đơn.");
        params.set("wid",space.required("id"));
        if (!manual) billing.expire(params);
        var order=repository.order(params).get(0);
        BigDecimal left=order.required("total").decimalValue().subtract(order.required("allocated").decimalValue());
        boolean open=Set.of("pending","confirming").contains(order.required("state").asText());
        boolean excess=params.required("applied").decimalValue().compareTo(left)>0;
        if (inbound && (!open || excess)) return review(params,"Đơn đã đóng hoặc số tiền vượt số còn phải thu");
        if (!open) throw new CommerceProblem(CONFLICT,manual ? "Đơn không còn chờ thanh toán." :
                "Đơn không còn chờ thanh toán. Chọn hoàn tiền cho giao dịch này.");
        if (excess) throw new CommerceProblem(CONFLICT,"Số tiền lớn hơn số còn phải thu của đơn.");
        return repository.apply(params).get(0);
    }

    public JsonNode activate(JsonNode input) {
        try {
            return activateLocked(input);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot activate order",error);
        }
    }

    private JsonNode activateLocked(JsonNode input) throws SQLException {
        var space=repository.workspace(input).required(0);
        var order=repository.order(input).required(0);
        var unchanged=mapper.createObjectNode().put("activated",false);
        if (!"paid".equals(order.path("state").asText()) || order.hasNonNull("period_start")) return unchanged;
        var params=mapper.createObjectNode();
        params.set("wid",space.required("id"));
        if (orders.recovery(params).get(0).required("pending").asBoolean()) {
            throw new CommerceProblem(CONFLICT,"Đang kiểm tra khả năng phục hồi dữ liệu. Vui lòng chờ vận hành xác nhận trước khi gia hạn.");
        }
        Instant now=instant(repository.clock(input).get(0).required("stamp"));
        boolean fromTrial=space.path("is_trial").asBoolean(false);
        boolean change=Set.of("change","addon").contains(order.path("kind").asText());
        Instant previous=space.hasNonNull("ends") ? instant(space.get("ends")) : null;
        Instant start=change && order.hasNonNull("effective_at") ? instant(order.get("effective_at")) : now;
        if (start.isAfter(now)) return unchanged;
        int months=order.required("months").asInt();
        Instant end;
        if (change && months==0) {
            if (previous==null) throw new CommerceProblem(CONFLICT,"Không gian chưa có kỳ dịch vụ để đổi gói.");
            end=previous;
        } else {
            // F-02 (R3-03): Trial -> Paid starts strictly at activation DB clock (never adds remaining trial days!).
            // F-10/Q06 (R3-22): Already-paid workspace early renewal keeps chaining from previous ends!
            boolean early=!fromTrial && previous!=null && previous.isAfter(start);
            if (early) start=previous;
            int anchor=(!fromTrial && (change || early)) && space.hasNonNull("anchor") ? space.get("anchor").asInt() : start.atZone(ZONE).getDayOfMonth();
            params.put("anchor",anchor);
            end=periodEnd(start.atZone(ZONE),anchor,months).toInstant();
        }
        for (String key:List.of("id","plan","units","seats","quote_id")) params.set(key,order.get(key));
        params.put("start",start.toString()).put("end",end.toString()).put("change",change)
                .put("title",change ? "Đổi gói có hiệu lực" : (fromTrial || previous==null) ? "Dịch vụ sẵn sàng" : "Gia hạn thành công");
        return repository.activate(params).get(0);
    }

    public JsonNode reminders(JsonNode params) throws SQLException {
        repository.notices(params);
        return repository.pending(params);
    }

    public JsonNode books(JsonNode params) throws SQLException {
        return repository.books(params);
    }

    public JsonNode allocated(JsonNode params) {
        try {
            return repository.allocated(params);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot read receipt",error);
        }
    }
}
