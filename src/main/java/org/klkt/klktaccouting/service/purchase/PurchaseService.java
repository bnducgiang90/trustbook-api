package org.klkt.klktaccouting.service.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.purchase.PurchaseRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional(rollbackFor = Exception.class)
public class PurchaseService {
    private final PurchaseRepository repository;
    private final ObjectMapper mapper;

    public PurchaseService(PurchaseRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    public JsonNode assignments(JsonNode context) throws SQLException {
        return repository.assignments(verified(context));
    }

    public JsonNode workspace(JsonNode context) throws SQLException {
        return repository.workspace(verified(context)).required(0).required("data");
    }

    public JsonNode change(JsonNode context, JsonNode command) throws SQLException {
        String action = string(command, "action");
        Integer version = scalar(command, "version", Integer.class);
        require(action != null && version != null && version >= 0, "Thiếu thao tác hoặc phiên bản.");
        require(Set.of("SAVE","SUBMIT","RETURN","APPROVE","POST","REOPEN").contains(action), "Thao tác không hợp lệ.");
        String reason = string(command, "reason");
        if ("RETURN".equals(action)) require(text(reason,500), "Nhập lý do trả lại (tối đa 500 ký tự).");
        if ("REOPEN".equals(action)) {
            require(text(reason,500), "Nhập lý do mở lại (từ 1 đến 500 ký tự).");
            UUID requestId = scalar(command, "requestId", UUID.class);
            require(requestId != null, "Thiếu mã yêu cầu hợp lệ (requestId).");
            reason = reason.strip();
            ObjectNode params = verified(context).put("action",action).put("version",version)
                    .put("reason",reason).put("requestId",requestId.toString());
            var result = repository.change(params).required(0).required("version");
            if (!result.isIntegralNumber()) throw new SQLException("Invalid purchase version");
            return mapper.createObjectNode().put("id",context.required("id").asText()).put("version",result.intValue());
        }
        ObjectNode params = verified(context).put("action",action).put("version",version).put("reason",reason);
        if ("SAVE".equals(action)) params.set("draft", draft(command.path("draft"), context.path("month").asText()));
        var result = repository.change(params).required(0).required("version");
        if (!result.isIntegralNumber()) throw new SQLException("Invalid purchase version");
        return mapper.createObjectNode().put("id",context.required("id").asText()).put("version",result.intValue());
    }

    public JsonNode pay(JsonNode context, JsonNode payment) throws SQLException {
        UUID id = scalar(payment, "id", UUID.class);
        LocalDate date = scalar(payment, "date", LocalDate.class);
        BigDecimal amount = scalar(payment, "amount", BigDecimal.class);
        String bank = string(payment, "bank");
        require(id != null && date != null && amount != null && amount.signum() > 0 && text(bank,10),
                "Kiểm tra thông tin thanh toán.");
        try {
            return repository.pay(verified(context).put("paymentId",id.toString()).put("date",date.toString())
                    .put("amount",amount.longValueExact()).put("bank",bank));
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Kiểm tra thông tin thanh toán.");
        }
    }

    private ObjectNode verified(JsonNode context) {
        require(context.hasNonNull("uid"), "Phiên đăng nhập thiếu định danh người dùng.");
        // Only server-created fields go into the scope. Membership and reviewer locks stay in PostgreSQL.
        return (ObjectNode) context.deepCopy();
    }

    private <T> T scalar(JsonNode node, String key, Class<T> type) {
        if (!node.hasNonNull(key)) return null;
        try {
            return mapper.convertValue(node.get(key), type);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Dữ liệu không hợp lệ.");
        }
    }

    private String string(JsonNode node, String key) {
        return scalar(node, key, String.class);
    }

    private JsonNode draft(JsonNode input, String month) {
        LocalDate date = scalar(input,"date",LocalDate.class);
        LocalDate invoiceDate = scalar(input,"invoiceDate",LocalDate.class);
        require(date != null && date.withDayOfMonth(1).toString().equals(month), "Ngày hạch toán phải thuộc kỳ đã chọn.");
        require(invoiceDate != null && !invoiceDate.isAfter(date), "Ngày hóa đơn phải trước hoặc bằng ngày hạch toán.");
        String supplier = string(input,"supplier"), invoice = string(input,"invoice");
        String series = string(input,"series"), note = string(input,"note");
        require(text(supplier,15) && text(invoice,15) && text(series,20), "Kiểm tra nhà cung cấp, ký hiệu và số hóa đơn.");
        require(note == null || note.length() <= 150, "Diễn giải tối đa 150 ký tự.");
        var lines = input.path("lines");
        require(lines.isArray() && !lines.isEmpty() && lines.size() <= 100, "Chứng từ cần từ 1 đến 100 dòng.");
        boolean draftNonDeductible = Boolean.TRUE.equals(scalar(input, "nonDeductible", Boolean.class))
                || Boolean.TRUE.equals(scalar(input, "khongKhauTru", Boolean.class));
        var draft = mapper.createObjectNode().put("date",date.toString()).put("invoiceDate",invoiceDate.toString())
                .put("supplier",supplier).put("series",series).put("invoice",invoice).put("note",note)
                .put("nonDeductible", draftNonDeductible);
        var normalized = draft.putArray("lines");
        BigDecimal total = BigDecimal.ZERO;
        for (JsonNode line : lines) {
            String row = "Dòng " + (normalized.size()+1) + ". ";
            String sku = string(line,"sku"), account = string(line,"account");
            String warehouse = string(line,"warehouse"), group = string(line,"group");
            require(text(sku,20) && text(account,10) && text(warehouse,10) && text(group,20),
                    row+"Chọn vật tư trong danh mục kho.");
            BigDecimal qty = scalar(line,"qty",BigDecimal.class), price = scalar(line,"price",BigDecimal.class);
            BigDecimal vat = scalar(line,"vat",BigDecimal.class);
            require(positive(qty,3) && positive(price,2), row+"Kiểm tra số lượng và đơn giá.");
            require(vat != null && vat.signum() >= 0 && vat.compareTo(BigDecimal.valueOf(100)) <= 0
                    && vat.scale() <= 2, row+"Thuế suất phải từ 0 đến 100%.");
            var net = qty.multiply(price).setScale(0, RoundingMode.HALF_UP);
            require(net.signum() > 0, row+"Giá trị phải đạt ít nhất 1 đồng sau làm tròn.");
            var tax = net.multiply(vat).movePointLeft(2).setScale(0, RoundingMode.HALF_UP);
            total = total.add(net).add(tax);
            require(total.compareTo(BigDecimal.valueOf(9007199254740991L)) <= 0,
                    row+"Tổng tiền vượt giới hạn hiển thị chính xác.");
            Boolean lineNd = scalar(line, "nonDeductible", Boolean.class);
            if (lineNd == null) lineNd = scalar(line, "khongKhauTru", Boolean.class);
            boolean nonDeductible = lineNd != null ? lineNd : draftNonDeductible;
            var item = normalized.addObject().put("sku",sku).put("account",account).put("warehouse",warehouse)
                    .put("group",group).put("qty",qty).put("price",price).put("vat",vat)
                    .put("nonDeductible", nonDeductible);
            String lineId = string(line, "lineId");
            if (lineId != null && !lineId.isBlank()) item.put("lineId", lineId.strip());
            BigDecimal ndTax = scalar(line, "nonDeductibleTax", BigDecimal.class);
            if (ndTax != null && ndTax.signum() >= 0) item.put("nonDeductibleTax", ndTax);
            if (line.has("allocations") && line.get("allocations").isArray()) {
                item.set("allocations", line.get("allocations").deepCopy());
            }
        }
        return draft;
    }

    private static boolean positive(BigDecimal value, int scale) {
        return value != null && value.signum() > 0 && value.compareTo(BigDecimal.valueOf(1000000000)) < 0
                && value.scale() <= scale;
    }

    private static boolean text(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
