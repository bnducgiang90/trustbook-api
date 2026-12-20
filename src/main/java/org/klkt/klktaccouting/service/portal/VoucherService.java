package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.VoucherRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@Transactional(rollbackFor = Exception.class)
public class VoucherService {
    private final ObjectMapper json;
    private final VoucherRepository vouchers;
    private static final Set<String> KINDS=Set.of("phieuthutienmat","phieuchitienmat","banhangthutiensau","phieunhapvattucongcu",
        "phieuxuatvattucongcu","chungtunganhang","chungtughiso","chungtuluuchuyennoibo","tangtaisan","giamtaisan","khauhaotaisan");
    private static final Set<String> INVOICE_TEXT=Set.of("mauHoaDon","kyHieu","soHoaDon","ngayHoaDon","maTraCuu","reason");

    public VoucherService(ObjectMapper json, VoucherRepository vouchers) {
        this.json = json;
        this.vouchers = vouchers;
    }

    private static IllegalArgumentException bad(String message) {
        return new IllegalArgumentException(message);
    }

    private static LocalDate date(String value){
        try {
            if(value.matches("[0-9]{2}/[0-9]{2}/[0-9]{4}"))return LocalDate.parse(value,DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT));
            if(value.contains("T"))return Instant.parse(value).atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
            return LocalDate.parse(value);
        } catch(DateTimeException e){throw bad("Kiểm tra ngày chứng từ.");}
    }

    private void validateHeader(JsonNode header) {
        String email = header.path("email").asText("").trim();
        if (header.path("email").isContainerNode() || email.length()>254
                || (!email.isEmpty() && !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))) {
            throw bad("Email đối tác không hợp lệ.");
        }
        if (header.path("soTaiKhoan").asText("").trim().length()>50 || header.path("nganHang").asText("").trim().length()>150) {
            throw bad("Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.");
        }
    }

    private boolean stockNumber(JsonNode row, String key, int scale, int n) {
        var field = row.path(key);
        String raw = field.asText("").trim();
        boolean quantity = "soLuong".equals(key);
        if (!quantity && !field.isContainerNode() && raw.isEmpty()) return false;
        try {
            var number = new BigDecimal(raw);
            if (number.signum() >= (quantity ? 1 : 0) && number.stripTrailingZeros().scale() <= scale
                    && number.precision() <= 18) return true;
        } catch (NumberFormatException invalid) {
            // Report the same field and row for malformed and out-of-range values.
        }
        throw bad("Dòng " + n + " · " + key + " không hợp lệ.");
    }

    private void validateStock(JsonNode rows, boolean incoming, int places, int entries) {
        if (!rows.isArray()) return;
        int n = 0;
        for (var row : rows) {
            n++;
            stockNumber(row,"soLuong",8,n);
            stockNumber(row,"donGiaVon",8,n);
            boolean price = stockNumber(row,"donGiaBan",8,n);
            boolean amount = stockNumber(row,"thanhTien",places,n);
            stockNumber(row,"thanhTienBan",places,n);
            if (incoming && !price && !amount) throw bad("Dòng " + n + " · Thiếu giá trị nhập kho.");
            var link = row.path("dongHachToan");
            String raw = link.asText("").trim();
            if (raw.isEmpty() && !link.isContainerNode()) continue;
            try {
                int index = Integer.parseInt(raw);
                if (raw.matches("[0-9]+") && index >= 1 && index <= entries) continue;
            } catch (NumberFormatException invalid) {
                // Includes integer overflow.
            }
            throw bad("Dòng " + n + " · Dòng hạch toán không hợp lệ.");
        }
    }

    private void validate(JsonNode s){
        String title = s.path("title").asText(null);
        String kind = s.path("kind").asText("");
        var payload = s.path("payload");
        if (!s.hasNonNull("id") || !s.hasNonNull("day") || !KINDS.contains(kind) || !payload.isObject() ||
           title==null || title.isBlank() || title.length()>150 || payload.toString().length()>500000)
            throw bad("Thiếu thông tin chứng từ.");
        // A foreign currency voucher carries its amounts in that currency (2 decimals) and the rate to VND.
        String currency=payload.path("currency").asText("VND").strip().toUpperCase(java.util.Locale.ROOT);
        if(currency.isEmpty())currency="VND";
        if(!currency.matches("[A-Z]{3}"))throw bad("Mã tiền tệ không hợp lệ.");
        boolean foreign=!currency.equals("VND");
        if(foreign){
            if(Set.of("tangtaisan","giamtaisan","khauhaotaisan").contains(kind))throw bad("Chứng từ tài sản ghi bằng VND.");
            try{
                BigDecimal rate=new BigDecimal(payload.path("rate").asText(""));
                if(rate.signum()<=0 || rate.stripTrailingZeros().scale()>4 || rate.precision()>18)throw bad("Kiểm tra tỷ giá quy đổi sang VND.");
            }catch(NumberFormatException ex){throw bad("Nhập tỷ giá quy đổi "+currency+" sang VND.");}
        }
        int places=foreign?2:0;
        JsonNode lines=payload.path("entries");
        if(!lines.isArray() || lines.isEmpty() || lines.size()>1000)throw bad("Cần ít nhất một dòng hạch toán.");
        validateHeader(payload.path("header"));
        validateStock(payload.path("stockIn"),true,places,lines.size());
        validateStock(payload.path("stockOut"),false,places,lines.size());
        boolean cashDebit=false,cashCredit=false,bank=false;
        for(var line:lines){
            String debit=line.path("debit").asText(),credit=line.path("credit").asText();
            cashDebit|=debit.startsWith("111");
            cashCredit|=credit.startsWith("111");
            bank|=debit.startsWith("112") || credit.startsWith("112");
            try {
                BigDecimal amount=new BigDecimal(line.path("amount").asText());
                if(amount.signum()<=0 || amount.stripTrailingZeros().scale()>places || amount.precision()>18 ||
                    !line.path("debit").asText().matches("[0-9A-Za-z.]{1,10}") || !line.path("credit").asText().matches("[0-9A-Za-z.]{1,10}"))
                    throw bad(foreign?"Kiểm tra tài khoản Nợ, Có và số tiền "+currency+", tối đa 2 chữ số thập phân.":"Kiểm tra tài khoản Nợ, Có và số tiền VND.");
            }catch(NumberFormatException ex){throw bad("Số tiền hạch toán không hợp lệ.");}
        }
        if(("phieuthutienmat".equals(kind) && !cashDebit) || ("phieuchitienmat".equals(kind) && !cashCredit))
            throw bad("Phiếu thu cần ghi Nợ tài khoản 111. Phiếu chi cần ghi Có tài khoản 111.");
        if("chungtunganhang".equals(kind) && !bank)throw bad("Chứng từ ngân hàng cần tài khoản 112.");
    }

    private ObjectNode scope(JsonNode context) throws SQLException {
        if (!context.path("mst").isTextual() || context.get("mst").asText().isBlank() || !context.hasNonNull("uid")) {
            throw new SQLException("Yêu cầu không hợp lệ.","V0403");
        }
        return context.deepCopy();
    }

    public JsonNode queue(JsonNode context) throws SQLException {
        return vouchers.queue(scope(context));
    }

    private <T> T scalar(JsonNode input, String key, Class<T> type) {
        try {
            return input.hasNonNull(key) ? json.convertValue(input.get(key),type) : null;
        } catch (IllegalArgumentException invalid) {
            throw bad("Yêu cầu không hợp lệ.");
        }
    }

    public JsonNode assign(JsonNode context, JsonNode input) throws SQLException {
        var params = scope(context).put("username",scalar(input,"username",String.class))
                .put("reviewer",Boolean.TRUE.equals(scalar(input,"reviewer",Boolean.class)))
                .put("signer",Boolean.TRUE.equals(scalar(input,"signer",Boolean.class)));
        if (input.has("reopen")) params.put("reopen", Boolean.TRUE.equals(scalar(input,"reopen",Boolean.class)));
        return vouchers.assign(params).required(0);
    }

    public JsonNode reopen(JsonNode context, JsonNode input) throws SQLException {
        if (!input.isObject()) throw bad("Yêu cầu không hợp lệ.");
        Integer version = scalar(input, "version", Integer.class);
        UUID requestId = scalar(input, "requestId", UUID.class);
        String reason = scalar(input, "reason", String.class);
        String trimmed = reason == null ? "" : reason.strip();
        if (version == null || version < 1 || requestId == null || trimmed.isEmpty() || trimmed.length() > 500) {
            throw bad("Nhập phiên bản, mã yêu cầu hợp lệ và lý do mở lại từ 1 đến 500 ký tự.");
        }
        var params = scope(context).put("version", version).put("requestId", requestId.toString()).put("reason", trimmed);
        return vouchers.reopen(params).required(0);
    }

    public JsonNode check(JsonNode context, JsonNode input) throws SQLException {
        var params = scope(context);
        if (input.has("kind")) params.set("kind", input.get("kind"));
        if (input.has("day")) params.set("day", input.get("day"));
        if (input.has("mode")) params.set("mode", input.get("mode"));
        params.set("payload", input.path("payload"));
        if (input.has("existing")) params.set("existing", input.get("existing"));
        return vouchers.check(params).required(0);
    }

    public JsonNode allocate(JsonNode input) throws SQLException {
        return vouchers.allocate(input).required(0);
    }

    public JsonNode period(JsonNode context, JsonNode input) throws SQLException {
        var month = scalar(input,"month",LocalDate.class);
        var params = scope(context).put("month",Objects.toString(month,null))
                .put("open",Boolean.TRUE.equals(scalar(input,"open",Boolean.class)));
        return vouchers.period(params).required(0);
    }

    public JsonNode decide(JsonNode context, JsonNode input) throws SQLException {
        var reason = scalar(input,"reason",String.class);
        var params = scope(context).put("reason",reason).put("action",scalar(input,"action",String.class))
                .put("validReason",reason != null && !reason.isBlank() && reason.length() <= 500)
                .put("version",Objects.requireNonNullElse(scalar(input,"version",Integer.class),0));
        return vouchers.decide(params).required(0);
    }

    /** Number of a sales invoice issued after posting. Money and the voucher itself cannot be sent. */
    public JsonNode invoice(JsonNode context, JsonNode input) throws SQLException {
        if (!input.isObject()) throw bad("Yêu cầu không hợp lệ.");
        var params = scope(context);
        for (var fields = input.fields(); fields.hasNext();) {
            var field = fields.next();
            String name = field.getKey();
            var value = field.getValue();
            boolean number = "version".equals(name) || "line".equals(name);
            if (!number && !INVOICE_TEXT.contains(name)) throw bad("Trường không được sửa sau khi ghi sổ: " + name + ".");
            if (number ? !value.isIntegralNumber() || !value.canConvertToInt() : !value.isNull() && !value.isTextual()) {
                throw bad("Kiểm tra giá trị của " + name + ".");
            }
            params.set(name, value);
        }
        if (!input.has("version") || !input.has("line") || input.path("line").asInt() < 1) {
            throw bad("Thiếu phiên bản hoặc dòng hóa đơn.");
        }
        return vouchers.invoice(params).required(0);
    }

    public JsonNode submit(JsonNode context, JsonNode input) throws SQLException {
        validate(input);
        var params = scope(context).put("id",Objects.toString(scalar(input,"id",UUID.class),null))
                .put("kind",scalar(input,"kind",String.class)).put("title",scalar(input,"title",String.class))
                .put("day",Objects.toString(scalar(input,"day",LocalDate.class),null));
        // The version lets the database tell a resend from a request made before the voucher was returned.
        if (input.hasNonNull("version")) params.put("version",scalar(input,"version",Integer.class));
        params.set("payload",input.required("payload"));
        return vouchers.submit(params).required(0);
    }

    public JsonNode enabled(JsonNode context) throws SQLException {
        return vouchers.enabled(scope(context)).required(0).required("enabled");
    }

    public JsonNode legacy(JsonNode context, JsonNode raw) throws SQLException {
        var head=raw.path("nhatKyChung").path("chungTu");
        UUID id;
        String request=raw.path("requestId").asText("");
        if(request.isBlank())request=head.path("hdr_id").asText("");
        try{id=request.isBlank()?UUID.nameUUIDFromBytes((context.get("uid").asText()+"|"+raw).getBytes(java.nio.charset.StandardCharsets.UTF_8)):UUID.fromString(request);}
        catch(IllegalArgumentException ex){throw bad("Lập chứng từ điều chỉnh cho chứng từ đã ghi sổ.");}
        if(!head.path("hdr_id").asText("").isBlank() && !id.toString().equals(head.path("hdr_id").asText()))
            throw bad("Chứng từ đã ghi sổ. Lập chứng từ điều chỉnh để giữ lịch sử.");
        ObjectNode payload=json.createObjectNode();
        payload.set("header",raw.path("nhatKyChung").path("thongTinKhachHang"));payload.put("currency","VND");payload.put("partner",head.path("khachHang").asText(""));
        ArrayNode entries=payload.putArray("entries");
        for(var l:raw.path("hachToanData")){
            if(!l.isObject())throw bad("Dòng hạch toán không hợp lệ.");
            var entry=((ObjectNode)l).deepCopy();entry.set("debit",l.path("tkNo"));entry.set("credit",l.path("tkCo"));entry.set("amount",l.path("soTien"));entries.add(entry);
        }
        Map.of("stockIn","nhapVatTuData","stockOut","xuatVatTuData","invoiceIn","hoaDonMuaVaoData","invoiceOut","hoaDonBanRaData")
            .forEach((k,v)->{if(raw.has(v))payload.set(k,raw.get(v));});
        String title=head.path("noiDung").asText("").trim();
        if(title.isEmpty())title=raw.path("loaiChungTu").asText();
        var input = json.createObjectNode().put("id",id.toString()).put("kind",raw.path("loaiChungTu").asText(""))
                .put("day",date(head.path("ngay").asText()).toString()).put("title",title);
        input.set("payload",payload);
        var result = submit(context,input);
        var response = json.createObjectNode().put("errorCode","000");
        response.putObject("data").put("hdr_id",id.toString()).set("state",result.required("state"));
        return response;
    }
}
