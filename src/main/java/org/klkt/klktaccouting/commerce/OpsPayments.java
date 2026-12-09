package org.klkt.klktaccouting.commerce;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.commerce.mail.MailModels;
import org.klkt.klktaccouting.commerce.mail.MailOutbox;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Bank transfers confirmed by operations (spec R4). An operator records a transfer seen on the bank statement with
 * at least one evidence file; a second operator with can_approve approves it, and only then a commerce.receipt is
 * created and applied to the order. Every step is written to ops_log.
 */
@RestController
@RequestMapping("/api/commerce/ops/payments")
public class OpsPayments {
    static final Set<String> REJECT_CODES = Set.of("not_received", "amount_mismatch", "memo_missing", "other");
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final JdbcTemplate db;
    private final OpsAccess ops;
    private final CommerceService commerce;
    private final Provisioning provisioning;
    private final OpsConsole console;
    private final MailOutbox outbox;
    private final ObjectMapper json;
    private final String opsMail;

    public OpsPayments(DataSource source, OpsAccess ops, CommerceService commerce, Provisioning provisioning, OpsConsole console,
                       MailOutbox outbox, ObjectMapper json, @Value("${trustbook.mail.ops:}") String opsMail) {
        db = new JdbcTemplate(source);
        this.ops = ops;
        this.commerce = commerce;
        this.provisioning = provisioning;
        this.console = console;
        this.outbox = outbox;
        this.json = json;
        this.opsMail = opsMail;
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
    private String role(Map<String, Object> user, String... roles) { return ops.require(user, roles); }
    private static String text(String value, int max) {
        String v = value == null ? "" : value.strip();
        if (v.length() > max) throw CommerceService.bad("Nội dung quá dài, tối đa " + max + " ký tự.");
        return v;
    }
    static String time(Object value) {
        Instant at = value instanceof Timestamp t ? t.toInstant() : (Instant) value;
        return DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(ZONE).format(at);
    }

    private static final String ENTRY = """
        select e.id,e.bank_account_id,e.reference,e.amount,e.paid_at,e.memo,e.order_id,e.claim_id,e.action,e.memo_override,e.note,
               e.proposed_by,e.decided_by,e.decided_at,e.decision_note,e.state,e.created_at,
               coalesce(p.name,e.proposed_by) as proposed_name,coalesce(d.name,e.decided_by) as decided_name,
               o.transfer_code,o.buyer_name,o.buyer_tax,o.plan,o.months,o.total,o.allocated,o.state as order_state,o.workspace,
               b.bank_name,b.account_no,
               c.amount as claim_amount,c.paid_at as claim_paid_at,c.bank as claim_bank,c.file_id as claim_file,
               (select coalesce(json_agg(json_build_object('id',f.id,'name',f.name,'type',f.content_type,'size',f.size) order by f.created_at),'[]')::text
                  from commerce.payment_entry_file ef join commerce.payment_file f on f.id=ef.file_id where ef.entry_id=e.id) as files,
               (select json_build_object('id',r.id,'mst',r.mst,'name',r.name,'address',r.address,'mode',r.mode,'opened',r.opened,
                    'status',r.status,'openNow',r.open_now,'note',r.open_note,'lookup',r.lookup,
                    'exists',exists(select from public.k_orgs k where replace(k.tax_code,'-','')=replace(r.mst,'-','')))::text
                  from commerce.unit_request r where r.order_id=e.order_id) as book
        from commerce.payment_entry e join commerce.orders o on o.id=e.order_id join commerce.bank_account b on b.id=e.bank_account_id
        left join commerce.payment_claim c on c.id=e.claim_id
        left join commerce.staff p on p.user_id=e.proposed_by left join commerce.staff d on d.user_id=e.decided_by
        """;

    @GetMapping
    public Object queues(@RequestAttribute("user") Map<String, Object> user,
                         @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        role(user, "ops");
        var out = new LinkedHashMap<String, Object>();
        out.put("claims", db.queryForList("""
            select c.id,c.order_id,c.amount,c.paid_at,c.bank,c.file_id,c.created_at,
                   extract(epoch from now()-c.created_at)/60 as waiting_minutes,
                   o.transfer_code,o.buyer_name,o.total,o.allocated,o.state as order_state,o.workspace,
                   coalesce(nullif(u.fullname,''),u.email) as reporter,
                   exists(select 1 from commerce.payment_entry e where e.claim_id=c.id and e.state='proposed') as has_entry
            from commerce.payment_claim c join commerce.orders o on o.id=c.order_id left join public.k_users u on u.u_id=c.user_id
            where c.state='open' order by c.created_at limit 300
            """));
        out.put("entries", db.queryForList(ENTRY + " where e.state='proposed' order by e.created_at limit 300"));
        out.put("review", console.receipts(user));
        out.put("refunds", db.queryForList("""
            select f.id,f.source,f.reference,f.amount,f.created_at,o.transfer_code,o.buyer_name
            from commerce.refund f left join commerce.orders o on o.id=f.order_id where f.state='open' order by f.created_at
            """));
        LocalDate start = from == null ? LocalDate.now(ZONE).minusDays(30) : from;
        LocalDate end = to == null ? LocalDate.now(ZONE) : to;
        out.put("done", db.queryForList(ENTRY + """
             where e.state in ('approved','returned') and e.decided_at>=? and e.decided_at<?
             order by e.decided_at desc limit 500
            """, Timestamp.from(start.atStartOfDay(ZONE).toInstant()), Timestamp.from(end.plusDays(1).atStartOfDay(ZONE).toInstant())));
        out.put("accounts", db.queryForList("select id,bank_name,account_no,holder,state from commerce.bank_account where state in ('active','retired') order by state,created_at desc"));
        return out;
    }

    /** R4.2: what the operator sees after typing the order code. */
    Map<String, Object> lookup(String code) {
        String c = code == null ? "" : code.strip().toUpperCase(Locale.ROOT);
        var rows = db.queryForList("""
            select o.id,o.transfer_code,o.buyer_name,o.buyer_tax,o.plan,o.months,o.total,o.allocated,o.total-o.allocated as left_amount,
                   o.state,o.expires,o.bank_name,o.bank_account,o.beneficiary,o.bank_account_id,o.offer_version,w.name as workspace_name,
                   exists(select 1 from commerce.offer f where f.plan=o.plan and f.version=o.offer_version and f.terms_version=o.terms_version
                     and f.enabled and f.effective_from<=now() and (f.effective_to is null or f.effective_to>now())) as price_current
            from commerce.orders o join commerce.workspace w on w.id=o.workspace where o.transfer_code=?
            """, c);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không có đơn với mã " + c + ".");
        var o = new LinkedHashMap<String, Object>(rows.get(0));
        o.put("reopenable", Set.of("expired", "cancelled").contains(String.valueOf(o.get("state"))) && Boolean.TRUE.equals(o.get("price_current")));
        return o;
    }

    @GetMapping("/orders")
    public Object order(@RequestAttribute("user") Map<String, Object> user, @RequestParam String code) {
        role(user, "ops");
        return lookup(code);
    }

    /** Same bank reference on the same receiving account: already proposed, approved or present as a receipt. */
    private void duplicateReference(UUID account, String reference) {
        var prior = db.queryForList("""
            select e.created_at as at,coalesce(p.name,e.proposed_by) as who from commerce.payment_entry e
            left join commerce.staff p on p.user_id=e.proposed_by
            where e.bank_account_id=? and lower(e.reference)=lower(?) and e.state in ('proposed','approved')
            union all
            select r.received_at,'hệ thống đối soát' from commerce.receipt r where r.source=? and lower(r.reference)=lower(?)
            limit 1
            """, account, reference, "bank:" + account, reference);
        if (!prior.isEmpty())
            throw CommerceService.conflict("Giao dịch này đã được ghi nhận lúc " + time(prior.get(0).get("at")) + ", bởi " + prior.get(0).get("who") + ".");
    }

    @Transactional
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Object record(@RequestAttribute("user") Map<String, Object> user,
                         @RequestParam String orderCode, @RequestParam UUID bankAccountId, @RequestParam String reference,
                         @RequestParam long amount, @RequestParam String paidAt, @RequestParam String memo,
                         @RequestParam(required = false) UUID claimId, @RequestParam(required = false) String memoOverride,
                         @RequestParam(required = false) String note, @RequestParam(required = false) String action,
                         @RequestParam(defaultValue = "false") boolean confirmDuplicateFile,
                         @RequestPart(name = "files", required = false) List<MultipartFile> files) {
        String uid = role(user, "ops");
        String ref = text(reference, 80);
        if (ref.length() < 3) throw CommerceService.bad("Nhập mã giao dịch ngân hàng, ít nhất 3 ký tự.");
        String statement = text(memo, 500);
        if (statement.isEmpty()) throw CommerceService.bad("Chép nội dung chuyển khoản trên sao kê.");
        if (amount <= 0) throw CommerceService.bad("Số tiền phải lớn hơn 0.");
        Instant at = Payments.paidAt(paidAt);
        if (at.isAfter(Instant.now())) throw CommerceService.bad("Thời điểm tiền về không được ở tương lai.");
        var upload = files == null ? List.<MultipartFile>of() : files.stream().filter(f -> f != null && !f.isEmpty()).toList();
        if (upload.isEmpty()) throw CommerceService.bad("Cần ít nhất một file chứng từ: ảnh chụp sao kê hoặc file sao kê.");
        if (upload.size() > 5) throw CommerceService.bad("Tối đa 5 file chứng từ.");
        var account = db.queryForList("select id from commerce.bank_account where id=? and state in ('active','retired')", bankAccountId);
        if (account.isEmpty()) throw CommerceService.bad("Chọn tài khoản nhận tiền.");
        var o = lookup(orderCode);
        UUID orderId = (UUID) o.get("id");
        db.queryForList("select id from commerce.orders where id=? for update", orderId);
        String state = String.valueOf(o.get("state"));
        long left = CommerceService.number(o, "left_amount");
        String chosen;
        if ("paid".equals(state)) throw CommerceService.conflict("Đơn đã thanh toán đủ. Xử lý khoản này bằng hồ sơ hoàn tiền.");
        if (Set.of("expired", "cancelled").contains(state)) {
            if (!"reopen".equals(action)) throw CommerceService.conflict("Đơn đã hết hạn hoặc đã hủy. Chọn mở lại đơn với giá cũ.");
            if (!Boolean.TRUE.equals(o.get("price_current"))) throw CommerceService.conflict("Giá đã thay đổi, chỉ có thể hoàn tiền.");
            chosen = "reopen";
        } else if (amount > left) {
            if (!"split".equals(action)) throw CommerceService.conflict("Số tiền lớn hơn số còn phải thu. Chọn ghi đủ và lập hồ sơ hoàn phần thừa.");
            chosen = "split";
        } else chosen = "allocate";
        String override = text(memoOverride, 300);
        String code = String.valueOf(o.get("transfer_code"));
        if (!statement.toUpperCase(Locale.ROOT).contains(code.toUpperCase(Locale.ROOT)) && override.length() < 5)
            throw CommerceService.bad("Nội dung sao kê không có mã " + code + ". Xác nhận đã kiểm tra và ghi lý do, ít nhất 5 ký tự.");
        duplicateReference(bankAccountId, ref);
        if (claimId != null && db.queryForList("select 1 from commerce.payment_claim where id=? and order_id=? and state='open'", claimId, orderId).isEmpty())
            throw CommerceService.conflict("Báo chuyển khoản này đã được xử lý hoặc không thuộc đơn " + code + ".");
        if (!confirmDuplicateFile) {
            for (var f : upload) {
                String sha;
                try {
                    sha = PaymentFiles.sha256(f.getBytes());
                } catch (java.io.IOException e) {
                    throw CommerceService.bad("Không đọc được file chứng từ.");
                }
                if (!db.queryForList("""
                    select 1 from commerce.payment_file pf join commerce.payment_entry_file ef on ef.file_id=pf.id where pf.sha256=? limit 1
                    """, sha).isEmpty())
                    throw new CommerceErrors.Coded(HttpStatus.CONFLICT, "duplicate_file",
                        "File " + PaymentFiles.cleanName(f.getOriginalFilename()) + " giống hệt file đã dùng cho một giao dịch khác. Kiểm tra lại trước khi lưu.");
            }
        }
        UUID id = UUID.randomUUID();
        try {
            db.update("""
                insert into commerce.payment_entry(id,bank_account_id,reference,amount,paid_at,memo,order_id,claim_id,action,memo_override,note,proposed_by)
                values(?,?,?,?,?,?,?,?,?,?,?,?)
                """, id, bankAccountId, ref, amount, Timestamp.from(at), statement, orderId, claimId, chosen, override, text(note, 500), uid);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw CommerceService.conflict("Giao dịch này vừa được người khác ghi nhận.");
        }
        UUID workspace = (UUID) db.queryForObject("select workspace from commerce.orders where id=?", UUID.class, orderId);
        for (var f : upload) {
            UUID file = PaymentFiles.store(db, f, uid, "operator", workspace, PaymentFiles.MAX_BYTES);
            db.update("insert into commerce.payment_entry_file(entry_id,file_id) values(?,?)", id, file);
        }
        ops.log(uid, "payment.record", id.toString(), write(Map.of("order", code, "amount", amount, "reference", ref,
            "files", upload.size(), "action", chosen)));
        return Map.of("id", id, "state", "proposed", "action", chosen);
    }

    /** openBook: spec P3, R3.3. Null keeps what the signup decided; false sends the book request to the legal queue. */
    public record Decision(boolean approve, String note, Boolean openBook) {}

    @Transactional
    @PostMapping("/{entryId}/decide")
    public Object decide(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID entryId, @RequestBody Decision in) {
        String uid = OpsAccess.uid(user);
        ops.approver(uid);
        if (in == null) throw CommerceService.bad("Thiếu quyết định.");
        var rows = db.queryForList("select * from commerce.payment_entry where id=? for update", entryId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var e = rows.get(0);
        if (!"proposed".equals(e.get("state"))) throw CommerceService.conflict("Ghi nhận này đã được xử lý.");
        if (uid.equals(e.get("proposed_by"))) throw CommerceService.conflict("Người duyệt phải khác người ghi nhận.");
        UUID orderId = (UUID) e.get("order_id");
        UUID wid = db.queryForObject("select workspace from commerce.orders where id=?", UUID.class, orderId);
        db.queryForMap("select id from commerce.workspace where id=? for update", wid);
        var o = db.queryForMap("select * from commerce.orders where id=? for update", orderId);
        String note = text(in.note(), 500);
        if (!in.approve()) {
            if (note.length() < 5) throw CommerceService.bad("Ghi lý do trả lại, ít nhất 5 ký tự.");
            db.update("update commerce.payment_entry set state='returned',decided_by=?,decided_at=now(),decision_note=? where id=?", uid, note, entryId);
            ops.log(uid, "payment.return", entryId.toString(), write(Map.of("order", o.get("transfer_code"), "note", note)));
            return Map.of("state", "returned");
        }
        String source = "bank:" + e.get("bank_account_id"), ref = e.get("reference").toString();
        long amount = CommerceService.number(e, "amount");
        if (!db.queryForList("select 1 from commerce.receipt where source=? and lower(reference)=lower(?)", source, ref).isEmpty())
            throw CommerceService.conflict("Giao dịch này đã có trong sổ tiền về.");
        db.update("""
            insert into commerce.receipt(source,reference,amount,memo,source_at,state,reason) values(?,?,?,?,?,'review','Ghi nhận thủ công')
            """, source, ref, amount, e.get("memo"), e.get("paid_at"));
        String action = e.get("action").toString();
        if ("reopen".equals(action)) {
            if (!Set.of("expired", "cancelled").contains(String.valueOf(o.get("state"))))
                throw CommerceService.conflict("Đơn không còn ở trạng thái hết hạn hoặc đã hủy.");
            if (!Boolean.TRUE.equals(lookup(o.get("transfer_code").toString()).get("price_current")))
                throw CommerceService.conflict("Giá đã thay đổi, chỉ có thể hoàn tiền.");
            if (!db.queryForList("select 1 from commerce.orders where workspace=? and id<>? and (state in ('pending','confirming') or (state='paid' and period_start is null))",
                wid, orderId).isEmpty()) throw CommerceService.conflict("Không gian đã có đơn khác đang mở. Chỉ có thể hoàn tiền.");
            db.update("update commerce.orders set state='pending',expires=now()+(? * interval '1 hour') where id=?", commerce.orderHours(), orderId);
            ops.log(uid, "order.reopen", orderId.toString(), write(Map.of("order", o.get("transfer_code"), "from", o.get("state"))));
        }
        long left = CommerceService.number(o, "total") - CommerceService.number(o, "allocated");
        if ("allocate".equals(action) && amount > left)
            throw CommerceService.conflict("Số tiền nay lớn hơn số còn phải thu của đơn. Trả lại để ghi nhận lại với lựa chọn hoàn phần thừa.");
        long applied = Math.min(amount, left);
        if (in.openBook() != null)
            db.update("update commerce.unit_request set open_now=? where order_id=? and status='awaiting_payment'", in.openBook(), orderId);
        boolean paid = applied > 0 && commerce.applyManual(source, ref, orderId, applied);
        if (amount > applied) {
            db.update("insert into commerce.refund(id,source,reference,amount,order_id) values(?,?,?,?,?)", UUID.randomUUID(), source, ref, amount - applied, orderId);
            if (applied == 0) db.update("update commerce.receipt set state='refund',order_id=? where source=? and reference=?", orderId, source, ref);
        }
        if (e.get("claim_id") != null)
            db.update("update commerce.payment_claim set state='used',handled_by=?,handled_at=now() where id=? and state='open'", uid, e.get("claim_id"));
        db.update("update commerce.payment_entry set state='approved',decided_by=?,decided_at=now(),decision_note=?,receipt_source=?,receipt_reference=? where id=?",
            uid, note, source, ref, entryId);
        if (paid) {
            db.update("update commerce.payment_claim set state='used',handled_by=?,handled_at=now() where order_id=? and state='open'", uid, orderId);
            // Activation runs after commit, as for receipts from the settlement endpoint.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { provisioning.afterReceipt(source, ref); }
            });
        } else {
            db.update("update commerce.orders set state='pending',expires=greatest(expires,now()+(? * interval '1 hour')) where id=? and state in ('pending','confirming')",
                commerce.orderHours(), orderId);
            if (applied > 0)
                db.update("insert into commerce.notice(workspace,event_key,title,order_id) values(?,?,?,?) on conflict do nothing",
                    wid, "partial-" + entryId, "Đã nhận một phần thanh toán", orderId);
        }
        ops.log(uid, "payment.approve", entryId.toString(), write(Map.of("order", o.get("transfer_code"), "amount", amount,
            "applied", applied, "refund", amount - applied, "paid", paid)));
        return Map.of("state", "approved", "paid", paid, "applied", applied, "refund", amount - applied);
    }

    public record Rejection(String code, String message) {}

    @Transactional
    @PostMapping("/claims/{claimId}/reject")
    public Object reject(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID claimId, @RequestBody Rejection in) {
        String uid = role(user, "ops");
        if (in == null || !REJECT_CODES.contains(in.code())) throw CommerceService.bad("Chọn lý do từ chối.");
        String message = text(in.message(), 300);
        if ("other".equals(in.code()) && message.length() < 5) throw CommerceService.bad("Lý do khác cần câu giải thích cho khách, ít nhất 5 ký tự.");
        var rows = db.queryForList("select c.order_id,o.workspace,o.transfer_code from commerce.payment_claim c join commerce.orders o on o.id=c.order_id where c.id=? for update of c", claimId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        // A colleague already recorded money for this report: the buyer must not be told it was not found.
        if (!db.queryForList("select 1 from commerce.payment_entry where claim_id=? and state='proposed'", claimId).isEmpty())
            throw CommerceService.conflict("Báo chuyển khoản này đang có ghi nhận chờ duyệt. Duyệt hoặc trả lại ghi nhận trước.");
        if (db.update("""
            update commerce.payment_claim set state='rejected',reject_code=?,reject_message=?,handled_by=?,handled_at=now() where id=? and state='open'
            """, in.code(), message, uid, claimId) != 1) throw CommerceService.conflict("Báo chuyển khoản này đã được xử lý.");
        var r = rows.get(0);
        UUID orderId = (UUID) r.get("order_id");
        db.update("""
            update commerce.orders set state='pending',expires=greatest(expires,now()+interval '24 hours')
            where id=? and state='confirming' and not exists(select 1 from commerce.payment_claim c where c.order_id=? and c.state='open')
            """, orderId, orderId);
        db.update("insert into commerce.notice(workspace,event_key,title,order_id) values(?,?,?,?) on conflict do nothing",
            r.get("workspace"), "claim-rejected-" + claimId, "Chưa xác nhận được thanh toán", orderId);
        ops.log(uid, "payment.claim_reject", claimId.toString(), write(Map.of("order", r.get("transfer_code"), "code", in.code(), "message", message)));
        return Map.of("state", "rejected");
    }

    public record RefundDone(String reference) {}

    @Transactional
    @PostMapping("/refunds/{id}/done")
    public Object refunded(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID id, @RequestBody RefundDone in) {
        String uid = OpsAccess.uid(user);
        ops.approver(uid);
        String ref = text(in == null ? null : in.reference(), 80);
        if (ref.length() < 3) throw CommerceService.bad("Nhập mã giao dịch hoàn tiền.");
        if (db.update("update commerce.refund set state='done',done_reference=?,done_by=?,done_at=now() where id=? and state='open'", ref, uid, id) != 1)
            throw CommerceService.conflict("Hồ sơ hoàn tiền đã đóng.");
        ops.log(uid, "refund.done", id.toString(), write(Map.of("reference", ref)));
        return Map.of("state", "done");
    }

    static String csv(Object value) {
        String v = value == null ? "" : value.toString();
        return v.matches(".*[\",\\n\\r].*") || v.startsWith("=") || v.startsWith("+") || v.startsWith("-") || v.startsWith("@")
            ? "\"" + (v.startsWith("=") || v.startsWith("+") || v.startsWith("-") || v.startsWith("@") ? "'" : "") + v.replace("\"", "\"\"") + "\"" : v;
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestAttribute("user") Map<String, Object> user,
                                         @RequestParam LocalDate from, @RequestParam LocalDate to) {
        String uid = role(user, "ops", "finance");
        var rows = db.queryForList(ENTRY + """
             where e.state in ('approved','returned') and e.decided_at>=? and e.decided_at<? order by e.paid_at
            """, Timestamp.from(from.atStartOfDay(ZONE).toInstant()), Timestamp.from(to.plusDays(1).atStartOfDay(ZONE).toInstant()));
        var out = new StringBuilder("﻿Thời điểm tiền về,Tài khoản nhận,Mã giao dịch,Số tiền,Mã đơn,Người ghi nhận,Người duyệt,Thời điểm duyệt,Trạng thái\r\n");
        for (var r : rows) {
            out.append(String.join(",", csv(time(r.get("paid_at"))), csv(r.get("bank_name") + " " + r.get("account_no")), csv(r.get("reference")),
                csv(r.get("amount")), csv(r.get("transfer_code")), csv(r.get("proposed_name")), csv(r.get("decided_name")),
                csv(r.get("decided_at") == null ? "" : time(r.get("decided_at"))), csv("approved".equals(r.get("state")) ? "Đã duyệt" : "Đã trả lại"))).append("\r\n");
        }
        ops.log(uid, "payment.export", from + ".." + to, write(Map.of("rows", rows.size())));
        return ResponseEntity.ok()
            .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"thanh-toan-" + from + "-" + to + ".csv\"")
            .body(out.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Minutes between two instants that fall on working time, Monday to Friday 08:00 to 17:30 in Vietnam. */
    static long workingMinutes(Instant from, Instant to) {
        if (!from.isBefore(to)) return 0;
        long total = 0;
        var day = from.atZone(ZONE).toLocalDate();
        var last = to.atZone(ZONE).toLocalDate();
        for (; !day.isAfter(last); day = day.plusDays(1)) {
            var dow = day.getDayOfWeek();
            if (dow == java.time.DayOfWeek.SATURDAY || dow == java.time.DayOfWeek.SUNDAY) continue;
            Instant open = day.atTime(8, 0).atZone(ZONE).toInstant(), close = day.atTime(17, 30).atZone(ZONE).toInstant();
            Instant a = from.isAfter(open) ? from : open, b = to.isBefore(close) ? to : close;
            if (a.isBefore(b)) total += Duration.between(a, b).toMinutes();
        }
        return total;
    }

    private static String waiting(long minutes) {
        return minutes < 60 ? minutes + " phút" : (minutes / 60) + " giờ " + (minutes % 60) + " phút";
    }

    /** I01: at most one mail an hour to the shared operations inbox, listing reports and entries waiting. */
    @Scheduled(fixedDelayString = "${trustbook.ops-digest-ms:300000}", initialDelayString = "${trustbook.ops-digest-initial-ms:60000}")
    public void digest() {
        if (opsMail == null || opsMail.isBlank()) return;
        var rows = db.queryForList("""
            select o.transfer_code as code,'Khách báo đã chuyển' as kind,c.amount,c.created_at as since from commerce.payment_claim c
            join commerce.orders o on o.id=c.order_id where c.state='open'
              and not exists(select 1 from commerce.payment_entry e where e.claim_id=c.id and e.state='proposed')
            union all
            select o.transfer_code,'Chờ duyệt',e.amount,e.created_at from commerce.payment_entry e join commerce.orders o on o.id=e.order_id
            where e.state='proposed' and e.created_at<now()-interval '30 minutes'
            order by since limit 30
            """);
        var items = new ArrayList<Map<String, Object>>();
        Instant now = Instant.now();
        for (var r : rows) {
            long minutes = Duration.between(((Timestamp) r.get("since")).toInstant(), now).toMinutes();
            items.add(MailModels.item(String.valueOf(r.get("code")), String.valueOf(r.get("kind")), CommerceService.number(r, "amount"), waiting(minutes)));
        }
        boolean paymentsOnly = !items.isEmpty();
        // Spec P5: book requests and customer requests left more than 4 working hours.
        var tasks = db.queryForList("""
            select mst as code,'Yêu cầu mở sổ' as kind,created_at as since from commerce.unit_request
            where status='pending' and created_at<now()-interval '4 hours'
            union all
            select coalesce(nullif(email,''),'Khách hàng'),'Yêu cầu của khách',created_at from commerce.service_request
            where state='open' and created_at<now()-interval '4 hours'
            order by since limit 30
            """);
        for (var t : tasks) {
            long minutes = workingMinutes(((Timestamp) t.get("since")).toInstant(), now);
            if (minutes < 240) continue;
            items.add(MailModels.task(String.valueOf(t.get("code")), String.valueOf(t.get("kind")), (minutes / 60) + " giờ làm việc"));
            paymentsOnly = false;
        }
        if (items.isEmpty()) return;
        String hour = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH").withZone(ZONE).format(now);
        outbox.enqueue("ops-" + hour, "I01", opsMail, Map.of("items", items, "count", items.size(), "paymentsOnly", paymentsOnly), 4, null, null);
    }
}
