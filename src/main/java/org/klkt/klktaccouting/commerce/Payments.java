package org.klkt.klktaccouting.commerce;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Buyer side of a bank transfer: the VietQR image of what is left to pay (R2.4), the data of the print pages (R2.8)
 * and the "I have transferred" report (R3). A report never marks the order paid; only a second operator does.
 */
@RestController
@RequestMapping("/api/commerce/workspaces/{wid}/orders/{id}")
public class Payments {
    public static final int CLAIM_MAX_BYTES = 5 * 1024 * 1024;
    private final JdbcTemplate db;
    private final CommerceService commerce;
    private final CompanyController company;
    private final RateLimit limits;

    public Payments(DataSource source, CommerceService commerce, CompanyController company, RateLimit limits) {
        db = new JdbcTemplate(source);
        this.commerce = commerce;
        this.company = company;
        this.limits = limits;
    }

    private Map<String, Object> order(UUID wid, UUID id, boolean forUpdate) {
        var rows = db.queryForList("select * from commerce.orders where id=? and workspace=?" + (forUpdate ? " for update" : ""), id, wid);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.get(0);
    }

    @GetMapping(value = "/qr.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> qr(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID wid, @PathVariable UUID id) {
        commerce.space(wid, OpsAccess.uid(user), false);
        var o = order(wid, id, false);
        long left = CommerceService.number(o, "total") - CommerceService.number(o, "allocated");
        if (!Set.of("pending", "confirming").contains(String.valueOf(o.get("state"))) || o.get("bank_bin") == null || left <= 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        String payload;
        try {
            payload = VietQr.payload(o.get("bank_bin").toString(), String.valueOf(o.get("bank_account")).replaceAll("[^0-9A-Za-z]", ""),
                left, String.valueOf(o.get("transfer_code")));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, max-age=300").body(VietQr.png(payload, 440));
    }

    @GetMapping("/print")
    public Object print(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID wid, @PathVariable UUID id,
                        @RequestParam(defaultValue = "confirm") String kind) {
        var space = commerce.space(wid, OpsAccess.uid(user), false);
        var o = order(wid, id, false);
        if (!Set.of("confirm", "receipt", "contract").contains(kind)) throw CommerceService.bad("Chọn loại chứng từ in.");
        if ("receipt".equals(kind) && !"paid".equals(o.get("state")))
            throw CommerceService.conflict("Biên nhận chỉ có sau khi đơn đã thanh toán đủ.");
        var order = new LinkedHashMap<String, Object>();
        for (String key : List.of("id", "transfer_code", "plan", "months", "monthly", "discount", "tax_label", "tax", "total", "allocated",
            "state", "accepted_at", "expires", "paid_at", "period_start", "period_end", "units", "seats", "terms_version", "buyer_kind",
            "buyer_name", "buyer_tax", "address", "email", "phone", "bank_name", "bank_account", "beneficiary", "kind"))
            order.put(key, o.get(key));
        // The accepted contract: the text and version the buyer agreed to when ordering, kept on the order (G07).
        if ("contract".equals(kind)) {
            order.put("terms", o.get("terms"));
            var by = db.queryForList("select coalesce(nullif(fullname,''),email) as name,email from public.k_users where u_id=?", o.get("created_by"));
            order.put("accepted_by", by.isEmpty() ? null : by.get(0).get("name"));
            order.put("accepted_email", by.isEmpty() ? null : by.get(0).get("email"));
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("kind", kind);
        out.put("workspace", space.get("name"));
        out.put("order", order);
        out.put("company", company.company());
        out.put("receipts", db.queryForList("""
            select reference,allocated as amount,source_at,received_at from commerce.receipt
            where order_id=? and state='allocated' order by source_at
            """, id));
        out.put("printedAt", Instant.now());
        return out;
    }

    static Instant paidAt(String value) {
        if (value == null || value.isBlank()) throw CommerceService.bad("Nhập thời điểm chuyển khoản.");
        Instant at;
        try {
            at = OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            try {
                at = Instant.parse(value);
            } catch (DateTimeParseException e2) {
                throw CommerceService.bad("Thời điểm chuyển khoản không hợp lệ.");
            }
        }
        if (at.isAfter(Instant.now().plus(Duration.ofMinutes(5)))) throw CommerceService.bad("Thời điểm chuyển khoản không được ở tương lai.");
        if (at.isBefore(Instant.now().minus(Duration.ofDays(60)))) throw CommerceService.bad("Thời điểm chuyển khoản quá xa.");
        return at;
    }

    @Transactional
    @PostMapping(value = "/claims", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Object claim(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID wid, @PathVariable UUID id,
                        @RequestParam long amount, @RequestParam String paidAt, @RequestParam(required = false) String bank,
                        @RequestPart(required = false) MultipartFile file, HttpServletRequest request) {
        String uid = OpsAccess.uid(user);
        commerce.space(wid, uid, true);
        limits.hit("claim", id.toString(), 5, Duration.ofDays(1), "Mỗi đơn chỉ báo chuyển khoản tối đa 5 lần mỗi ngày. Liên hệ hỗ trợ nếu cần.");
        var o = order(wid, id, true);
        boolean overdue = "pending".equals(o.get("state")) && CommerceService.number(o, "allocated") == 0
            && o.get("expires") instanceof Timestamp t && !t.toInstant().isAfter(Instant.now());
        if (overdue || !Set.of("pending", "confirming").contains(String.valueOf(o.get("state"))))
            throw CommerceService.conflict("Đơn không còn chờ thanh toán.");
        long left = CommerceService.number(o, "total") - CommerceService.number(o, "allocated");
        if (amount < 1 || amount > 2 * left) throw CommerceService.bad("Số tiền từ 1 đ đến hai lần số còn phải trả.");
        Instant at = paidAt(paidAt);
        String bankName = bank == null ? "" : bank.strip();
        if (bankName.length() > 100) throw CommerceService.bad("Tên ngân hàng tối đa 100 ký tự.");
        UUID file_id = file == null || file.isEmpty() ? null : PaymentFiles.store(db, file, uid, "customer", wid, CLAIM_MAX_BYTES);
        UUID claim = UUID.randomUUID();
        db.update("""
            insert into commerce.payment_claim(id,order_id,user_id,amount,paid_at,bank,file_id,ip,user_agent) values(?,?,?,?,?,?,?,?,?)
            """, claim, id, uid, amount, Timestamp.from(at), bankName, file_id, RateLimit.ip(request), RateLimit.agent(request));
        db.update("update commerce.orders set state='confirming' where id=? and state='pending'", id);
        db.update("insert into commerce.notice(workspace,event_key,title,order_id) values(?,?,?,?) on conflict do nothing",
            wid, "claim-" + claim, "Đã nhận thông tin chuyển khoản", id);
        return Map.of("id", claim, "state", "confirming");
    }
}
