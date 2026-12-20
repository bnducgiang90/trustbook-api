package org.klkt.klktaccouting.service.voucher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.voucher.CoreRepository;
import org.klkt.klktaccouting.service.portal.VoucherService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional(rollbackFor = Exception.class)
public class CoreService {
    private static final Set<String> PARTNER_TABLES =
            Set.of("tbldmkhachhang", "tbldmnhacungcap", "tblkhachhang_nhacungcap");
    private final CoreRepository repository;
    private final VoucherService vouchers;
    private final ObjectMapper mapper;

    public CoreService(CoreRepository repository, VoucherService vouchers, ObjectMapper mapper) {
        this.repository = repository;
        this.vouchers = vouchers;
        this.mapper = mapper;
    }

    public JsonNode list(JsonNode user, JsonNode input) throws SQLException {
        ObjectNode params = input.deepCopy();
        params.set("user",user);
        // Partner choices come from the common catalogue; every other list is still the database procedure's.
        return PARTNER_TABLES.contains(input.path("table_code").asText().toLowerCase(Locale.ROOT))
                ? repository.partnerOptions(params) : repository.list(params);
    }

    public JsonNode upsert(JsonNode user, JsonNode input) throws SQLException {
        var scope = mapper.createObjectNode();
        scope.set("mst",user.path("tax_code"));
        scope.set("uid",user.path("uid"));
        scope.set("year",user.path("financialYear"));
        if (vouchers.enabled(scope).asBoolean()) return vouchers.legacy(scope,input);
        ObjectNode normalized = normalizeDirect(scope, input);
        repository.prepareDirect(normalized);
        ObjectNode params = input.deepCopy();
        params.remove("requestId");
        params.set("user",user);
        JsonNode hdrId = repository.upsert(params);
        ObjectNode fin = normalized.deepCopy();
        fin.set("hdrId", hdrId);
        repository.finalizeDirect(fin);
        var response = mapper.createObjectNode().put("errorCode","000");
        response.putObject("data").set("hdr_id", hdrId);
        return response;
    }

    private ObjectNode normalizeDirect(ObjectNode scope, JsonNode raw) {
        JsonNode head = raw.path("nhatKyChung").path("chungTu");
        String request = raw.path("requestId").asText("");
        if (request.isBlank()) request = head.path("hdr_id").asText("");
        String sourceId = request.isBlank()
                ? UUID.nameUUIDFromBytes((scope.path("uid").asText() + "|" + raw).getBytes(StandardCharsets.UTF_8)).toString()
                : request;
        ObjectNode payload = mapper.createObjectNode();
        payload.set("header", raw.path("nhatKyChung").path("thongTinKhachHang"));
        payload.put("currency", raw.path("currency").asText("VND"));
        if (raw.has("rate")) payload.set("rate", raw.get("rate"));
        payload.put("partner", head.path("khachHang").asText(""));
        ArrayNode entries = payload.putArray("entries");
        for (JsonNode l : raw.path("hachToanData")) {
            if (!l.isObject()) throw new IllegalArgumentException("Dòng hạch toán không hợp lệ.");
            ObjectNode entry = ((ObjectNode) l).deepCopy();
            if (!entry.has("debit") && l.has("tkNo")) entry.set("debit", l.path("tkNo"));
            if (!entry.has("credit") && l.has("tkCo")) entry.set("credit", l.path("tkCo"));
            if (!entry.has("amount") && l.has("soTien")) entry.set("amount", l.path("soTien"));
            entries.add(entry);
        }
        Map.of("stockIn", "nhapVatTuData", "stockOut", "xuatVatTuData",
                "invoiceIn", "hoaDonMuaVaoData", "invoiceOut", "hoaDonBanRaData")
                .forEach((k, v) -> { if (raw.has(v)) payload.set(k, raw.get(v)); });
        if (raw.has("assets")) payload.set("assets", raw.get("assets"));
        ObjectNode normalized = scope.deepCopy();
        normalized.put("kind", raw.path("loaiChungTu").asText(""));
        normalized.put("day", parseDay(head.path("ngay").asText("")));
        normalized.put("sourceId", sourceId);
        normalized.set("payload", payload);
        return normalized;
    }

    private static String parseDay(String value) {
        if (value == null || value.isBlank()) return "";
        try {
            if (value.matches("[0-9]{2}/[0-9]{2}/[0-9]{4}")) {
                return LocalDate.parse(value, DateTimeFormatter.ofPattern("dd/MM/uuuu")
                        .withResolverStyle(ResolverStyle.STRICT)).toString();
            }
            if (value.contains("T")) return Instant.parse(value).atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate().toString();
            return LocalDate.parse(value).toString();
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("Kiểm tra ngày chứng từ.");
        }
    }
}
