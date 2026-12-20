package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.BillingRepository;
import org.klkt.klktaccouting.repository.commerce.OrderRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;

@Service
@Transactional(rollbackFor=SQLException.class)
public class OrderService {
    private final OrderRepository repository;
    private final BillingRepository billing;
    private final ObjectMapper mapper;
    private final int hours;
    private final SecureRandom random=new SecureRandom();

    public OrderService(OrderRepository repository,BillingRepository billing,ObjectMapper mapper,
                        @Value("${trustbook.order-hours:72}") int hours) {
        this.repository=repository;
        this.billing=billing;
        this.mapper=mapper;
        this.hours=hours;
    }

    private String field(JsonNode input,String key,int limit) {
        String value=input.path(key).asText("");
        if (value.isBlank() || value.length()>limit) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
        return value.strip();
    }

    private JsonNode workspace(JsonNode scope) throws SQLException {
        var row=repository.scope(scope).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(MISSING,null);
        if (!Set.of("owner","billing").contains(row.path("role").asText())) throw new CommerceProblem(FORBIDDEN,null);
        return row;
    }

    public JsonNode quote(JsonNode input) {
        int months=input.required("months").asInt();
        int percent=switch(months) {
            case 1 -> 0;
            case 6 -> 5;
            case 12 -> 10;
            default -> throw new CommerceProblem(INVALID,"Chu kỳ không hợp lệ.");
        };
        var base=input.required("monthly").decimalValue().multiply(BigDecimal.valueOf(months));
        var discount=base.multiply(BigDecimal.valueOf(percent,2)).setScale(0,RoundingMode.HALF_UP);
        var net=base.subtract(discount);
        var tax=net.multiply(input.required("tax_bps").decimalValue().movePointLeft(4)).setScale(0,RoundingMode.HALF_UP);
        return mapper.createObjectNode().put("discount",discount).put("tax",tax).put("total",net.add(tax));
    }

    public JsonNode stamp(JsonNode input) {
        ObjectNode params=input.deepCopy();
        try {
            return repository.stamp(params.put("hours",hours)).get(0);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot set payment window",error);
        }
    }

    public JsonNode buyer(JsonNode input) {
        String kind=input.path("buyerKind").asText("");
        if (!Set.of("company","household","person").contains(kind)) {
            throw new CommerceProblem(INVALID,"Chọn loại bên mua: doanh nghiệp, hộ kinh doanh hoặc cá nhân.");
        }
        if (!"person".equals(kind) && input.path("taxCode").asText("").isBlank()) {
            throw new CommerceProblem(INVALID,"Doanh nghiệp và hộ kinh doanh cần MST để xuất hóa đơn.");
        }
        return input;
    }

    private String phone(JsonNode input) {
        String value=input.path("phone").asText("").replaceAll("[\\s.]","");
        if (!value.matches("0[0-9]{9,10}")) throw new CommerceProblem(INVALID,"Số điện thoại gồm 10 hoặc 11 chữ số, bắt đầu bằng 0.");
        return value;
    }

    // The existing checkout contract binds total as a primitive long in whole VND.
    private BigDecimal legacyTotal(JsonNode input) {
        try {
            return input.hasNonNull("total") ? BigDecimal.valueOf(mapper.treeToValue(input.get("total"),long.class)) : BigDecimal.ZERO;
        } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException error) {
            throw new CommerceProblem(INVALID,"Kiểm tra tổng tiền.");
        }
    }

    private boolean matches(JsonNode old,JsonNode input) {
        return Objects.equals(old.get("plan"),input.get("plan"))
                && old.path("months").asInt()==input.path("months").asInt()
                && old.required("total").decimalValue().compareTo(legacyTotal(input))==0
                && old.path("buyer_name").asText().equals(field(input,"buyer",150))
                && old.path("buyer_tax").asText().equals(input.path("taxCode").asText("").strip())
                && old.path("address").asText().equals(field(input,"address",300))
                && old.path("email").asText().equals(field(input,"email",200))
                && Objects.equals(old.get("offer_version"),input.get("version"))
                && Objects.equals(old.get("terms_version"),input.get("termsVersion"))
                && Objects.equals(old.get("buyer_kind"),input.get("buyerKind"))
                && old.path("phone").asText().equals(phone(input));
    }

    public JsonNode place(JsonNode scope,JsonNode input) {
        try {
            return checkout(scope,input);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot place order",error);
        }
    }

    private JsonNode checkout(JsonNode scope,JsonNode input) throws SQLException {
        var workspace=workspace(scope);
        if (!input.hasNonNull("requestId") || !input.path("consent").asBoolean()) {
            throw new CommerceProblem(INVALID,"Cần chấp thuận hợp đồng.");
        }
        ObjectNode params=scope.deepCopy();
        try {
            params.put("requestId",UUID.fromString(input.get("requestId").asText()).toString());
        } catch (IllegalArgumentException error) {
            throw new CommerceProblem(INVALID,"Mã yêu cầu không hợp lệ.");
        }
        var old=repository.prior(params).path(0);
        if (!old.isMissingNode()) {
            if (!matches(old,input)) throw new CommerceProblem(CONFLICT,"Mã yêu cầu đã được dùng cho đơn khác.");
            return old;
        }
        if (workspace.path("trial_archived").asBoolean(false)) {
            throw new CommerceProblem(CONFLICT,"trial_expired","Không gian dùng thử đã hết thời hạn lưu trữ, không thể tạo đơn hàng mới.");
        }
        if (repository.recovery(scope).get(0).required("pending").asBoolean()) {
            throw new CommerceProblem(CONFLICT,"Đang kiểm tra khả năng phục hồi dữ liệu. Vui lòng chờ vận hành xác nhận trước khi gia hạn.");
        }
        if (workspace.hasNonNull("plan") && !workspace.path("is_trial").asBoolean(false)
                && !workspace.get("plan").equals(input.get("plan"))) {
            throw new CommerceProblem(CONFLICT,"Đổi gói cần báo giá riêng.");
        }
        params.put("buyer",field(input,"buyer",150)).put("address",field(input,"address",300));
        String email=field(input,"email",200);
        String tax=input.path("taxCode").asText("").strip();
        buyer(input);
        params.put("email",email).put("taxCode",tax).put("phone",phone(input));
        if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") || !tax.isEmpty() && !tax.matches("\\d{10}(-?\\d{3})?")) {
            throw new CommerceProblem(INVALID,"Kiểm tra MST và email hóa đơn.");
        }
        for (String key:List.of("buyerKind","plan","version","termsVersion")) params.set(key,input.get(key));
        var offer=repository.offer(params).path(0);
        if (offer.isMissingNode()) throw new CommerceProblem(CONFLICT,"Bảng giá hoặc hợp đồng đã thay đổi.");
        ObjectNode pricing=offer.deepCopy();
        int months=input.path("months").asInt();
        var totals=quote(pricing.put("months",months));
        if (totals.required("total").decimalValue().compareTo(legacyTotal(input))!=0) {
            throw new CommerceProblem(CONFLICT,"Vui lòng xác nhận lại tổng tiền.");
        }
        billing.expire(scope);
        if (!repository.pending(scope).isEmpty()) throw new CommerceProblem(CONFLICT,"Không gian đã có đơn chờ thanh toán.");
        params.setAll((ObjectNode)totals);
        params.put("months",months).put("kind",workspace.hasNonNull("plan") ? "renew" : "new");
        for (int attempt=0;attempt<20;attempt++) {
            params.put("code",String.format(Locale.ROOT,"TB%06d",random.nextInt(1000000)));
            if (repository.insertorder(params).get(0).required("inserted").asBoolean()) {
                stamp(mapper.createObjectNode().set("id",params.required("requestId")));
                return repository.finish(params).get(0);
            }
        }
        throw new CommerceProblem(CONFLICT,"Chưa cấp được mã chuyển khoản. Vui lòng thử lại.");
    }

    public JsonNode setup(JsonNode scope,JsonNode input) {
        try {
            return link(scope,input);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot link book",error);
        }
    }

    private JsonNode link(JsonNode scope,JsonNode input) throws SQLException {
        var w=workspace(scope);
        if (!"owner".equals(w.path("role").asText())) throw new CommerceProblem(FORBIDDEN,null);
        if (w.path("trial_read_only").asBoolean(false)) {
            throw new CommerceProblem(FORBIDDEN,"trial_read_only","Gói dùng thử đã chuyển sang chỉ đọc, không thể thêm đơn vị mới.");
        }
        if (w.path("trial_archived").asBoolean(false)) {
            throw new CommerceProblem(CONFLICT,"trial_expired","Không gian dùng thử đã hết thời hạn lưu trữ.");
        }
        if (!w.hasNonNull("ends") || !OffsetDateTime.parse(w.get("ends").asText()).toInstant().isAfter(Instant.now())) {
            throw new CommerceProblem(CONFLICT,"Gói chưa sẵn sàng hoặc đã hết hạn.");
        }
        if (!input.hasNonNull("opened") || !input.hasNonNull("mst") || !input.hasNonNull("mode")) {
            throw new CommerceProblem(INVALID,"Thiếu thông tin sổ.");
        }
        String plan=w.path("plan").asText("");
        String mode=input.required("mode").asText();
        // QA-13 (R3-18): Allow Basic->Pro workspaces to keep sme/enterprise books without hard-locking Pro to enterprise only
        var modes=switch(plan) {
            case "Mini" -> Set.of("household");
            case "Basic", "Pro" -> Set.of("sme","enterprise");
            default -> Set.of("household","sme","enterprise");
        };
        if (!modes.contains(mode) || ("Partner".equals(plan) && !input.path("authorized").asBoolean())) {
            throw new CommerceProblem(INVALID,"Kiểm tra loại đơn vị và quyền phục vụ.");
        }
        ObjectNode params=scope.deepCopy();
        try {
            LocalDate opened=LocalDate.parse(input.get("opened").asText());
            params.put("year",opened.getYear()).put("opened",opened.toString());
        } catch (DateTimeException error) {
            throw new CommerceProblem(INVALID,"Thiếu thông tin sổ.");
        }
        params.put("mode",mode).set("mst",input.get("mst"));
        if ("Pro".equals(plan)) {
            String structure=input.path("structure").asText("company");
            if (!Set.of("company","group","subsidiary","branch").contains(structure)) {
                throw new CommerceProblem(INVALID,"Kiểm tra cấp tổ chức.");
            }
            params.put("structure",structure);
            if (Set.of("subsidiary","branch").contains(structure)) {
                params.set("parent",input.get("parent"));
                if (repository.parent(params).isEmpty()) throw new CommerceProblem(INVALID,"Chọn đơn vị cấp trên trong cùng không gian.");
            }
        }
        var book=repository.books(params).path(0);
        if (book.isMissingNode()) throw new CommerceProblem(INVALID,"Chọn đơn vị đang quản trị và năm tài chính đã mở.");
        long maxUnits = "Partner".equals(plan) && w.hasNonNull("client_limit")
                ? w.path("client_limit").asLong() : w.path("unit_limit").asLong();
        if (repository.count(params).get(0).required("units").asLong() >= maxUnits) {
            throw new CommerceProblem(CONFLICT,"Đã đạt hạn mức đơn vị.");
        }
        var result=repository.setup(params.set("name",book.get("k_name"))).get(0);
        if (!result.required("linked").asBoolean()) throw new CommerceProblem(CONFLICT,"Đơn vị đã được gắn dịch vụ.");
        return result;
    }
}
