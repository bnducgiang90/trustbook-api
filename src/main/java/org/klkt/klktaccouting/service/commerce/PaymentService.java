package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.commerce.PaymentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = SQLException.class)
public class PaymentService {
    private final PaymentRepository repository;
    private final RateService rates;
    private final CompanyService company;
    private final ObjectMapper mapper;

    private JsonNode scope(ObjectNode params, boolean write) throws SQLException {
        var rows = repository.scope(params.put("write",write));
        if (rows.isEmpty()) throw new SQLException("Missing workspace","TB404");
        var role = rows.get(0).required("role").asText();
        if (!Set.of("owner","billing").contains(role) && (write || !"viewer".equals(role))) {
            throw new SQLException("Forbidden workspace","TB403");
        }
        return rows.get(0);
    }

    private JsonNode order(JsonNode params) throws SQLException {
        var rows = repository.order(params);
        if (rows.isEmpty()) throw new SQLException("Missing order","TB404");
        return rows.get(0);
    }

    private BigDecimal remaining(JsonNode order) {
        return order.required("total").decimalValue().subtract(order.required("allocated").decimalValue());
    }

    public JsonNode qr(JsonNode input) throws SQLException {
        ObjectNode params = input.deepCopy();
        scope(params,false);
        var order = order(params);
        var left = remaining(order);
        if (!Set.of("pending","confirming").contains(order.path("state").asText())
                || !order.hasNonNull("bank_bin") || left.signum() <= 0) throw new SQLException("QR unavailable","TB404");
        var result = mapper.createObjectNode().put("left",left.longValueExact());
        for (String key : List.of("bank_bin","bank_account","transfer_code")) result.set(key,order.get(key));
        return result;
    }

    public JsonNode print(JsonNode input) throws SQLException {
        ObjectNode params = input.deepCopy();
        var space = scope(params,false);
        var o = order(params);
        String kind = params.required("kind").asText();
        if (!Set.of("confirm","receipt","contract").contains(kind)) throw new SQLException("Chọn loại chứng từ in.","TB400");
        if ("receipt".equals(kind) && !"paid".equals(o.path("state").asText())) {
            throw new SQLException("Biên nhận chỉ có sau khi đơn đã thanh toán đủ.","TB409");
        }
        var order = mapper.createObjectNode();
        for (String key : List.of("id", "transfer_code", "plan", "months", "monthly", "discount", "tax_label", "tax", "total", "allocated",
            "state", "accepted_at", "expires", "paid_at", "period_start", "period_end", "units", "seats", "terms_version", "buyer_kind",
            "buyer_name", "buyer_tax", "address", "email", "phone", "bank_name", "bank_account", "beneficiary", "kind"))
            order.set(key, o.get(key));
        if ("contract".equals(kind)) {
            order.set("terms",o.get("terms"));
            var by = repository.buyer(o).path(0);
            order.set("accepted_by",by.get("name"));
            order.set("accepted_email",by.get("email"));
        }
        var result = mapper.createObjectNode().put("kind",kind);
        result.set("workspace",space.get("name"));
        result.set("order",order);
        result.set("company",company.details(input));
        result.set("receipts",repository.receipts(params));
        return result.put("printedAt",Instant.now().toString());
    }

    public JsonNode store(JsonNode file) {
        try {
            return repository.store(file).get(0).required("id");
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot store payment file",error);
        }
    }

    public JsonNode claim(JsonNode input) throws SQLException {
        ObjectNode params = input.deepCopy();
        scope(params,true);
        if (!rates.hit(mapper.createObjectNode().put("kind","claim").put("key",params.required("id").asText())
                .put("max",5).put("seconds",86400)).asBoolean()) {
            throw new SQLException("Mỗi đơn chỉ báo chuyển khoản tối đa 5 lần mỗi ngày. Liên hệ hỗ trợ nếu cần.","TB429");
        }
        var o = order(params);
        String state = o.path("state").asText();
        boolean overdue = "pending".equals(state) && o.path("allocated").decimalValue().signum()==0
                && o.hasNonNull("expires") && !java.time.OffsetDateTime.parse(o.get("expires").asText()).toInstant().isAfter(Instant.now());
        if (overdue || !Set.of("pending","confirming").contains(state)) throw new SQLException("Đơn không còn chờ thanh toán.","TB409");
        var amount = params.required("amount").decimalValue();
        if (amount.signum()<=0 || amount.compareTo(remaining(o).multiply(BigDecimal.valueOf(2)))>0) {
            throw new SQLException("Số tiền từ 1 đ đến hai lần số còn phải trả.","TB400");
        }
        if (params.has("timeError")) throw new SQLException(params.get("timeError").asText(),"TB400");
        if (params.required("bank").asText().length()>100) throw new SQLException("Tên ngân hàng tối đa 100 ký tự.","TB400");
        if (params.has("fileError")) throw new SQLException(params.get("fileError").asText(),"TB400");
        if (params.has("file")) params.set("fileId",store(params.remove("file")));
        return repository.claim(params.put("claim",UUID.randomUUID().toString())).get(0);
    }

    public JsonNode download(JsonNode input) throws SQLException {
        var file = repository.download(input).path(0);
        if (file.path("staff").asBoolean() && input.path("verified").asBoolean()) {
            ObjectNode audit = input.deepCopy();
            repository.audit(audit.set("name",file.get("name")));
        } else if (!file.path("buyer").asBoolean()) throw new SQLException("Missing file","TB404");
        return file;
    }
}
