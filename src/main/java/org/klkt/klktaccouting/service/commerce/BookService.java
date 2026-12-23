package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.commerce.BookRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=SQLException.class)
public class BookService {
    private final BookRepository repository;

    private String field(JsonNode node,int limit) throws SQLException {
        String value=node.asText("");
        if (value.isBlank() || value.length()>limit) throw new SQLException("Kiểm tra trường bắt buộc.","TB400");
        return value.strip();
    }

    private ObjectNode managed(JsonNode scope,JsonNode input) throws SQLException {
        YearMonth month;
        try {
            month=YearMonth.parse(input.path("month").asText(""));
        } catch (DateTimeException error) {
            throw new SQLException("Chọn kỳ kế toán.","TB400");
        }
        ObjectNode params=scope.deepCopy();
        params.put("month",month.atDay(1).toString()).put("year",month.getYear());
        var unit=repository.manage(params).path(0);
        if (unit.isMissingNode()) throw new SQLException("Forbidden period","TB403");
        if (month.atEndOfMonth().isBefore(LocalDate.parse(unit.required("opened").asText()))) {
            throw new SQLException("Kỳ trước ngày mở sổ.","TB400");
        }
        params.set("mode",unit.get("mode"));
        params.set("name",unit.get("name"));
        return params;
    }

    public JsonNode assign(JsonNode scope,JsonNode input) throws SQLException {
        var params=managed(scope,input);
        if ("household".equals(params.path("mode").asText())) throw new SQLException("Hộ sử dụng sổ thu chi.","TB400");
        String email=field(input.path("email"),80).toLowerCase(Locale.ROOT);
        if (!email.matches("[a-z0-9_.+%-]+@[a-z0-9.-]+\\.[a-z]{2,}")) throw new SQLException("Email không hợp lệ.","TB400");
        var target=repository.target(params.put("email",email));
        if (target.size()!=1) throw new SQLException("Chọn thành viên được phân công tại đơn vị.","TB400");
        params.set("target",target.get(0).required("u_id"));
        return repository.assign(params.put("reviewer",input.path("reviewer").asBoolean())).get(0);
    }

    public JsonNode period(JsonNode scope,JsonNode input) throws SQLException {
        var params=managed(scope,input);
        var result=repository.period(params.put("locked",input.path("locked").asBoolean())).get(0);
        if (!result.path("changed").asBoolean()) throw new SQLException("Chưa phân công người xử lý trong kỳ.","TB400");
        return result;
    }

    private JsonNode access(JsonNode scope) throws SQLException {
        var unit=repository.access(scope).path(0);
        if (unit.isMissingNode()) throw new SQLException("Missing book","TB404");
        if (scope.required("write").asBoolean() && (!"manager".equals(unit.path("role").asText())
                || !OffsetDateTime.parse(unit.required("ends").asText()).toInstant().isAfter(Instant.now()))) {
            throw new SQLException("Forbidden book","TB403");
        }
        return unit;
    }

    public JsonNode list(JsonNode scope) throws SQLException {
        access(scope);
        return repository.list(scope);
    }

    public JsonNode dues(JsonNode scope) throws SQLException {
        access(scope);
        return repository.dues(scope);
    }

    private ObjectNode prepare(JsonNode scope, JsonNode input, boolean debt) throws SQLException {
        var unit=access(scope);
        ObjectNode params=scope.deepCopy();
        LocalDate day;
        BigDecimal amount;
        try {
            day=LocalDate.parse(input.path("day").asText(""));
            amount=new BigDecimal(input.path("amount").asText("0"));
            params.put("id",UUID.fromString(input.path("id").asText("")).toString());
            if (!debt && input.hasNonNull("dueId")) params.put("dueId",UUID.fromString(input.get("dueId").asText()).toString());
            params.put("amount",amount.longValueExact());
        } catch (DateTimeException | IllegalArgumentException | ArithmeticException error) {
            throw invalid(debt);
        }
        String direction=input.path("direction").asText("");
        if (!Set.of("receipt","expense").contains(direction) || amount.signum()<=0
                || amount.compareTo(BigDecimal.valueOf(1_000_000_000_000L))>0
                || day.isBefore(LocalDate.parse(unit.required("opened").asText()))) throw invalid(debt);
        params.put("direction",direction).put("day",day.toString()).put("year",day.getYear())
                .put("month",day.withDayOfMonth(1).toString());
        if (!debt) params.put("memo",field(input.path("memo"),150));
        var period=repository.lock(params).path(0);
        if (period.isMissingNode()) throw new SQLException(
                "Sổ chưa có năm " + day.getYear() + ". Thêm năm ở màn Đơn vị kế toán.","TB400");
        if (period.path("locked").asBoolean()) throw new SQLException("Kỳ thu chi đã khóa.","TB409");
        if (debt) params.put("partner",field(input.path("partner"),150));
        return params;
    }

    private SQLException invalid(boolean debt) {
        return new SQLException(debt ? "Kiểm tra ngày, loại công nợ và giá trị." :
                "Kiểm tra ngày mở sổ, loại phiếu và số tiền.","TB400");
    }

    public JsonNode entry(JsonNode scope,JsonNode input) throws SQLException {
        var params=prepare(scope,input,false);
        if (params.has("dueId")) {
            var due=repository.remaining(params).path(0);
            if (!params.get("direction").equals(due.get("direction"))
                    || LocalDate.parse(params.get("day").asText()).isBefore(LocalDate.parse(due.required("day").asText()))) {
                throw new SQLException("Kiểm tra khoản công nợ và ngày thu chi.","TB400");
            }
            if (params.get("amount").decimalValue().compareTo(due.required("remaining").decimalValue())>0) {
                throw new SQLException("Số thanh toán vượt số còn lại.","TB409");
            }
        }
        var result=repository.entry(params).get(0);
        if (!result.required("accepted").asBoolean()) throw new SQLException("Mã phiếu đã dùng.","TB409");
        return result;
    }

    public JsonNode due(JsonNode scope,JsonNode input) throws SQLException {
        var result=repository.due(prepare(scope,input,true)).get(0);
        if (!result.required("accepted").asBoolean()) throw new SQLException("Mã công nợ đã dùng.","TB409");
        return result;
    }
}
