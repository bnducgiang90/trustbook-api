package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.PeriodService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Map;

@VoucherRuleErrors
@RestController
public class BookPeriods {
    private final PeriodService service;
    private final ObjectMapper mapper;

    public BookPeriods(PeriodService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    private ObjectNode scope(Map<String,Object> user) {
        if (!(user.get("tax_code") instanceof String mst) || mst.isBlank() || user.get("uid") == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return mapper.createObjectNode().put("mst",mst).put("uid",user.get("uid").toString());
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static int year(Map<String, Object> user, Integer asked) {
        if (asked != null) {
            if (asked < 2000 || asked > 2100) throw bad("Chọn năm tài chính.");
            return asked;
        }
        Object fy = user.get("financialYear");
        try {
            return fy == null ? LocalDate.now().getYear() : Integer.parseInt(fy.toString());
        } catch (NumberFormatException e) {
            return LocalDate.now().getYear();
        }
    }

    @GetMapping("/api/portal/periods")
    public JsonNode list(@RequestAttribute("user") Map<String,Object> user,
                         @RequestParam(required = false) Integer year) throws SQLException {
        return service.list(scope(user).put("year",year(user,year)));
    }

    @PostMapping("/api/portal/periods/lock")
    public JsonNode lock(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        return change(user,input,true);
    }

    @PostMapping("/api/portal/periods/unlock")
    public JsonNode unlock(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        return change(user,input,false);
    }

    private JsonNode change(Map<String,Object> user, JsonNode input, boolean lock) throws SQLException {
        if (!input.isObject() || input.path("reason").isContainerNode()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        LocalDate date;
        try {
            date = input.hasNonNull("month") ? mapper.convertValue(input.get("month"),LocalDate.class) : null;
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var result = service.change(scope(user).put("locked",lock)
                .put("month",date == null ? null : date.toString()).put("reason",input.path("reason").asText("")));
        if (!result.has("error")) return result;
        throw switch (result.path("error").asText()) {
            case "manager" -> new ResponseStatusException(HttpStatus.FORBIDDEN, lock
                    ? "Chỉ quản trị đơn vị khóa được sổ." : "Chỉ quản trị đơn vị mở khóa được sổ.");
            case "open" -> new ResponseStatusException(HttpStatus.CONFLICT,"Kỳ này đang mở.");
            case "future" -> bad("Không khóa trước tháng chưa tới.");
            case "reason" -> bad("Ghi lý do mở khóa, từ 5 đến 500 ký tự.");
            default -> bad("Chọn tháng.");
        };
    }

    @GetMapping("/api/portal/vouchers/{id}/history")
    public JsonNode history(@RequestAttribute("user") Map<String,Object> user, @PathVariable String id) throws SQLException {
        var result = service.history(scope(user).put("id",id));
        if (result.path("versions").isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return result;
    }
}
