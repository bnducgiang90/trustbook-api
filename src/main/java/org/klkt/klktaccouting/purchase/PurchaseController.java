package org.klkt.klktaccouting.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.postgresql.util.PSQLException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/purchases")
public class PurchaseController {
    private final PurchaseRepository repository;
    private final ObjectMapper mapper;

    public PurchaseController(PurchaseRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    public record Line(String sku, String account, String warehouse, String group, BigDecimal qty, BigDecimal price, BigDecimal vat) {}
    public record Draft(LocalDate date, LocalDate invoiceDate, String supplier, String series, String invoice, String note, List<Line> lines) {}
    public enum Action { SAVE, SUBMIT, APPROVE, RETURN, POST }
    public record Command(Action action, Integer version, Draft draft, String reason) {}

    @GetMapping
    public JsonNode assignments(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return repository.assignments(uid(user));
    }

    @GetMapping("/{mst}/{period}")
    public JsonNode workspace(@RequestAttribute("user") Map<String,Object> user, @PathVariable String mst,
                              @PathVariable YearMonth period) throws SQLException {
        return repository.workspace(uid(user), mst, period);
    }

    @PostMapping("/{mst}/{period}/{id}")
    public Map<String,Object> change(@RequestAttribute("user") Map<String,Object> user, @PathVariable String mst,
                  @PathVariable YearMonth period, @PathVariable UUID id, @RequestBody Command command) throws Exception {
        require(command.action()!=null && command.version()!=null && command.version()>=0, "Thiếu thao tác hoặc phiên bản.");
        String payload = null;
        if (command.action()==Action.SAVE) {
            validate(command.draft(), period);
            payload = mapper.writeValueAsString(command.draft());
        }
        if (command.action()==Action.RETURN) require(text(command.reason(),500), "Nhập lý do trả lại (tối đa 500 ký tự).");
        int version = repository.change(uid(user), (String) user.get("username"), mst, period, id, command, payload);
        return Map.of("id", id, "version", version);
    }

    public record Payment(UUID id,LocalDate date,long amount,String bank) {}
    @PostMapping("/{mst}/{period}/{id}/payments")
    public Object pay(@RequestAttribute("user") Map<String,Object> user,@PathVariable String mst,
                      @PathVariable YearMonth period,@PathVariable UUID id,@RequestBody Payment payment) throws SQLException {
        require(payment.id()!=null && payment.date()!=null && payment.amount()>0 && text(payment.bank(),10),"Kiểm tra thông tin thanh toán.");
        return repository.pay(uid(user),mst,period,id,payment);
    }

    private static String uid(Map<String,Object> user) {
        if (user.get("uid")==null) throw new IllegalArgumentException("Phiên đăng nhập thiếu định danh người dùng.");
        return user.get("uid").toString();
    }

    private static void validate(Draft d, YearMonth period) {
        require(d!=null && d.date()!=null && YearMonth.from(d.date()).equals(period), "Ngày hạch toán phải thuộc kỳ đã chọn.");
        require(d.invoiceDate()!=null && !d.invoiceDate().isAfter(d.date()), "Ngày hóa đơn phải trước hoặc bằng ngày hạch toán.");
        require(text(d.supplier(),15) && text(d.invoice(),15) && text(d.series(),20), "Kiểm tra nhà cung cấp, ký hiệu và số hóa đơn.");
        require(d.note()==null || d.note().length()<=150, "Diễn giải tối đa 150 ký tự.");
        require(d.lines()!=null && !d.lines().isEmpty() && d.lines().size()<=100, "Chứng từ cần từ 1 đến 100 dòng.");
        BigDecimal total = BigDecimal.ZERO;
        for (int i=0; i<d.lines().size(); i++) {
            Line l=d.lines().get(i);
            String row="Dòng "+(i+1)+". ";
            require(l!=null && text(l.sku(),20) && text(l.account(),10) && text(l.warehouse(),10) && text(l.group(),20),
                    row+"Chọn vật tư trong danh mục kho.");
            require(positive(l.qty(),3) && positive(l.price(),2), row+"Kiểm tra số lượng và đơn giá.");
            require(l.vat()!=null && l.vat().signum()>=0 && l.vat().compareTo(BigDecimal.valueOf(100))<=0
                    && l.vat().scale()<=2, row+"Thuế suất phải từ 0 đến 100%.");
            require(l.qty().multiply(l.price()).compareTo(new BigDecimal("0.5"))>=0, row+"Giá trị phải đạt ít nhất 1 đồng sau làm tròn.");
            BigDecimal net = l.qty().multiply(l.price()).setScale(0, RoundingMode.HALF_UP);
            BigDecimal tax = net.multiply(l.vat()).movePointLeft(2).setScale(0, RoundingMode.HALF_UP);
            total = total.add(net).add(tax);
            require(total.compareTo(BigDecimal.valueOf(9007199254740991L)) <= 0,
                    row + "Tổng tiền vượt giới hạn hiển thị chính xác.");
        }
    }

    private static boolean positive(BigDecimal v,int decimals) {
        return v!=null && v.signum()>0 && v.compareTo(new BigDecimal("1000000000"))<0 && v.scale()<=decimals;
    }

    private static boolean text(String value,int max) {
        return value!=null && !value.isBlank() && value.length()<=max;
    }

    private static void require(boolean condition,String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> invalid(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("message",ex.getMessage()));
    }

    @ExceptionHandler(SQLException.class)
    public ResponseEntity<?> databaseError(SQLException ex) {
        String state=ex.getSQLState()==null ? "" : ex.getSQLState();
        int status=switch(state) {
            case "42501" -> 403;
            case "P0002" -> 404;
            case "23505","P0001" -> 409;
            default -> 500;
        };
        String message=switch(state) {
            case "23505" -> "Số hóa đơn đã tồn tại cho nhà cung cấp, ký hiệu và năm hóa đơn này.";
            case "P0001","42501" -> ex instanceof PSQLException pg && pg.getServerErrorMessage()!=null
                    ? pg.getServerErrorMessage().getMessage() : "Không thể thực hiện thao tác.";
            case "P0002" -> "Chứng từ hoặc dữ liệu danh mục không còn tồn tại.";
            default -> "Không đọc hoặc ghi được dữ liệu mua hàng.";
        };
        return ResponseEntity.status(status).body(Map.of("message",message));
    }
}
