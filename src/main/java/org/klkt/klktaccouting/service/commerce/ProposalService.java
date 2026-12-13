package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.ProposalRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.*;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=SQLException.class)
public class ProposalService {
    private static final SecureRandom RANDOM=new SecureRandom();
    private final ProposalRepository db;
    private final StaffService staff;
    private final OrderService orders;
    private final ObjectMapper mapper;

    private void audit(JsonNode p,String action,JsonNode detail) {
        var event=mapper.createObjectNode().put("action","quote."+action);
        event.set("uid",p.required("uid"));
        event.set("ref",p.required("id"));
        if (detail!=null) event.set("detail",detail);
        staff.log(event);
    }

    private void history(ObjectNode p,String state,String note) {
        p.putArray("history").addObject().put("at",Instant.now().toString())
                .put("actor",p.required("uid").asText()).put("state",state).put("note",note);
    }

    private String uuid(JsonNode node) {
        try {
            return UUID.fromString(node.asText("")).toString();
        } catch (IllegalArgumentException invalid) {
            throw new CommerceProblem(INVALID,"Chọn không gian làm việc.");
        }
    }

    private int integer(JsonNode input,String field,int fallback) {
        if (!input.hasNonNull(field)) return fallback;
        try {
            return new BigDecimal(input.get(field).asText()).intValueExact();
        } catch (ArithmeticException | NumberFormatException bad) {
            throw new CommerceProblem(INVALID,"Hạn mức không hợp lệ.");
        }
    }

    private void price(ObjectNode params,JsonNode lines) {
        BigDecimal net=BigDecimal.ZERO,tax=BigDecimal.ZERO;
        var result=params.putArray("lines");
        for (var line:lines) {
            String label=line.path("label").asText("");
            if (label.isBlank() || label.length()>200) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
            int bps=integer(line,"taxBps",0);
            BigDecimal amount;
            try {
                amount=new BigDecimal(line.path("amount").asText("0")).setScale(0,RoundingMode.UNNECESSARY);
            } catch (ArithmeticException | NumberFormatException bad) {
                throw new CommerceProblem(INVALID,"Dòng báo giá không hợp lệ.");
            }
            if (amount.abs().compareTo(BigDecimal.valueOf(10_000_000_000L))>0 || bps<0 || bps>10000)
                throw new CommerceProblem(INVALID,"Dòng báo giá không hợp lệ.");
            // Preserve Math.round on signed adjustments, including a negative half dong.
            var due=amount.multiply(BigDecimal.valueOf(bps,4)).add(new BigDecimal("0.5")).setScale(0,RoundingMode.FLOOR);
            net=net.add(amount);
            tax=tax.add(due);
            result.addObject().put("label",label.strip()).put("amount",amount).put("taxBps",bps).put("tax",due);
        }
        if (net.add(tax).signum()<=0) throw new CommerceProblem(INVALID,"Tổng báo giá phải lớn hơn 0.");
        params.put("tax",tax).put("total",net.add(tax));
    }

    public JsonNode prepare(JsonNode scope,JsonNode input) throws SQLException {
        ObjectNode p=scope.deepCopy();
        p.put("wid",uuid(input.path("workspace")));
        String kind=input.path("kind").asText("change"),plan=input.path("toPlan").asText("");
        if (!Set.of("change","addon").contains(kind)) throw new CommerceProblem(INVALID,"Loại báo giá không hợp lệ.");
        if (!Set.of("Mini","Basic","Pro","Partner").contains(plan)) throw new CommerceProblem(INVALID,"Gói không hợp lệ.");
        int months=integer(input,"months",0);
        if (!Set.of(0,1,6,12).contains(months)) throw new CommerceProblem(INVALID,"Chu kỳ không hợp lệ.");
        Instant effective;
        try {
            effective=Instant.parse(input.path("effectiveAt").asText(""));
            if (effective.isBefore(Instant.now().minus(5,ChronoUnit.MINUTES))) throw new DateTimeException("date");
        } catch (DateTimeException bad) {
            throw new CommerceProblem(INVALID,"Ngày hiệu lực phải từ bây giờ trở đi.");
        }
        int days=integer(input,"validDays",7);
        if (days<1 || days>30) throw new CommerceProblem(INVALID,"Hạn báo giá từ 1 đến 30 ngày.");
        var lines=input.path("lines");
        if (!lines.isArray() || lines.isEmpty() || lines.size()>20) throw new CommerceProblem(INVALID,"Báo giá cần từ 1 đến 20 dòng.");
        var w=db.space(p).path(0);
        if (w.isMissingNode()) throw new CommerceProblem(MISSING,null);
        if (!w.hasNonNull("plan") || !w.hasNonNull("ends") || !Instant.parse(w.get("ends").asText()).isAfter(Instant.now()))
            throw new CommerceProblem(CONFLICT,"Không gian chưa có gói đang hiệu lực. Dùng đơn mua mới.");
        if (input.hasNonNull("requestId") && db.ticket(p.put("requestId",uuid(input.get("requestId")))).isEmpty())
            throw new CommerceProblem(INVALID,"Yêu cầu không thuộc không gian này.");
        var offer=db.limits(p.put("plan",plan)).path(0);
        if (offer.isMissingNode()) throw new CommerceProblem(CONFLICT,"Gói đích chưa có bảng giá đang hiệu lực.");
        int units=integer(input,"units",offer.required("units").asInt()),seats=integer(input,"seats",offer.required("seats").asInt());
        if (units<1 || seats<1 || units>10000 || seats>10000) throw new CommerceProblem(INVALID,"Hạn mức không hợp lệ.");
        price(p,lines);
        p.put("id",UUID.randomUUID().toString()).put("months",months).put("kind",kind).put("units",units).put("seats",seats)
                .put("effectiveAt",effective.toString()).put("validDays",days).set("fromPlan",w.get("plan"));
        history(p,"draft","Lập báo giá");
        db.prepare(p);
        var detail=mapper.createObjectNode();
        detail.set("workspace",p.get("wid"));
        detail.set("total",p.get("total"));
        audit(p,"prepare",detail);
        return p.retain("id","tax","total");
    }

    public JsonNode approve(JsonNode scope) throws SQLException {
        var row=db.lock(scope).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(MISSING,null);
        if (!"draft".equals(row.path("state").asText())) throw new CommerceProblem(CONFLICT,"Chỉ duyệt được báo giá nháp.");
        if (scope.required("uid").equals(row.get("prepared_by"))) throw new CommerceProblem(CONFLICT,"Người duyệt phải khác người lập báo giá.");
        ObjectNode p=scope.deepCopy();
        p.put("key","quote-"+scope.get("id").asText()).set("wid",row.required("workspace"));
        history(p,"sent","Duyệt và gửi khách");
        db.approve(p);
        audit(scope,"approve",null);
        return mapper.createObjectNode().put("state","sent");
    }

    public JsonNode withdraw(JsonNode scope) throws SQLException {
        ObjectNode p=scope.deepCopy();
        history(p,"withdrawn","Rút báo giá");
        if (!db.withdraw(p).get(0).required("changed").asBoolean())
            throw new CommerceProblem(CONFLICT,"Báo giá đã được chấp thuận hoặc đã đóng.");
        audit(scope,"withdraw",null);
        return mapper.createObjectNode().put("state","withdrawn");
    }

    public JsonNode list(JsonNode scope) throws SQLException {
        return db.list(scope);
    }

    public JsonNode accept(JsonNode scope,JsonNode input) throws SQLException {
        if (db.member(scope).isEmpty()) throw new CommerceProblem(FORBIDDEN,null);
        db.space(scope);
        var quote=db.quote(scope).path(0);
        if (quote.isMissingNode()) throw new CommerceProblem(MISSING,null);
        if (!"sent".equals(quote.path("state").asText())) throw new CommerceProblem(CONFLICT,"Báo giá không còn chờ chấp thuận.");
        if (!Instant.parse(quote.required("valid_until").asText()).isAfter(Instant.now()))
            throw new CommerceProblem(CONFLICT,"Báo giá đã hết hạn. Gửi yêu cầu để nhận báo giá mới.");
        if (!input.path("consent").asBoolean()) throw new CommerceProblem(INVALID,"Cần chấp thuận báo giá và hợp đồng.");
        ObjectNode p=scope.deepCopy();
        int limit=quote.required("units").asInt();
        var current=db.units(scope);
        if (current.size()>limit) {
            var available=new HashSet<String>();
            current.forEach(row->available.add(row.required("mst").asText()));
            var keep=p.putArray("keep");
            var seen=new HashSet<String>();
            var selection=input.path("keepUnits");
            boolean valid=selection.isArray();
            for (var code:selection) {
                valid &= code.isTextual() && available.contains(code.asText());
                if (seen.add(code.asText())) keep.add(code);
            }
            if (!valid || keep.isEmpty() || keep.size()>limit)
                throw new CommerceProblem(INVALID,"Chọn tối đa "+limit+" đơn vị tiếp tục hoạt động. Các đơn vị còn lại chuyển sang chỉ đọc và vẫn xuất được dữ liệu.");
        }
        if (!db.pending(scope).isEmpty()) throw new CommerceProblem(CONFLICT,"Không gian đã có đơn chờ thanh toán hoặc chờ hiệu lực.");
        p.set("plan",quote.required("to_plan"));
        var offer=db.offer(p).path(0);
        if (offer.isMissingNode()) throw new CommerceProblem(CONFLICT,"Gói đích chưa có bảng giá đang hiệu lực.");
        var buyer=db.buyer(scope).path(0);
        if (buyer.isMissingNode()) throw new CommerceProblem(CONFLICT,"Chưa có thông tin bên mua từ đơn trước.");
        for (String field:List.of("months","kind","tax","total","units","seats")) p.set(field,quote.required(field));
        for (String field:List.of("version","terms_version","terms","monthly","tax_label","bank_name","bank_account","beneficiary"))
            p.set(field,offer.required(field));
        for (String field:List.of("buyer_name","buyer_tax","address","email","buyer_kind","phone")) p.set(field,buyer.required(field));
        p.set("effectiveAt",quote.required("precise_time"));
        String order=UUID.randomUUID().toString();
        p.put("order",order).put("key","order-"+order);
        for (int attempt=0;attempt<20;attempt++) {
            p.put("code","TB"+String.format(Locale.ROOT,"%06d",RANDOM.nextInt(1_000_000)));
            if (!db.place(p).get(0).required("changed").asBoolean()) continue;
            db.contact(p);
            orders.stamp(mapper.createObjectNode().put("id",order));
            history(p,"accepted","Khách chấp thuận");
            return db.accept(p).get(0);
        }
        throw new CommerceProblem(CONFLICT,"Chưa cấp được mã chuyển khoản. Vui lòng thử lại.");
    }
}
