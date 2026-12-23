package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.CashDeskRepository;
import org.klkt.klktaccouting.core.time.WorkingHours;
import org.klkt.klktaccouting.integration.mail.MailModels;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.klkt.klktaccouting.core.transaction.AfterCommit;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;

@Service
@RequiredArgsConstructor
public class CashDeskService {
    private static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    private final CashDeskRepository db;
    private final ConsoleService console;
    private final PaymentService payments;
    private final SettlementService commerce;
    private final ProvisioningService provisioning;
    private final StaffService staff;
    private final MailDataService mail;
    private final ObjectMapper json;
    @Value("${trustbook.order-hours:72}") private int hours;
    @Value("${trustbook.mail.ops:}") private String opsMail;

    private ObjectNode node() { return json.createObjectNode(); }
    private String text(JsonNode input,String key,int max) {
        String value=input.path(key).asText("").strip();
        if (value.length()>max) throw new CommerceProblem(INVALID,"Nội dung quá dài, tối đa "+max+" ký tự.");
        return value;
    }
    private boolean changed(JsonNode rows) { return rows.get(0).required("changed").asBoolean(); }
    private void audit(JsonNode p,String action,String ref,JsonNode detail) {
        var log=node().put("ref",ref).put("action",action);
        log.set("uid",p.required("uid"));
        staff.log(log.set("detail",detail));
    }
    private ObjectNode range(JsonNode p) {
        LocalDate today=LocalDate.now(ZONE);
        var from=LocalDate.parse(p.path("from").asText(today.minusDays(30).toString()));
        var to=LocalDate.parse(p.path("to").asText(today.toString()));
        return node().put("start",from.atStartOfDay(ZONE).toInstant().toString())
                .put("end",to.plusDays(1).atStartOfDay(ZONE).toInstant().toString());
    }

    public JsonNode queues(JsonNode p) throws SQLException {
        var out=node();
        out.set("claims",db.claims(p));
        out.set("entries",db.entries(p));
        out.set("review",console.receipts(p));
        out.set("refunds",db.refunds(p));
        out.set("done",db.history(range(p)));
        return out.set("accounts",db.accounts(p));
    }

    public JsonNode order(JsonNode scope) throws SQLException {
        String code=scope.path("code").asText("").strip().toUpperCase(Locale.ROOT);
        var row=db.lookup(node().put("code",code)).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(MISSING,"Không có đơn với mã "+code+".");
        ObjectNode result=row.deepCopy();
        return result.put("reopenable",Set.of("expired","cancelled").contains(row.path("state").asText())
                && row.path("price_current").asBoolean() && !row.path("refunded").asBoolean());
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode record(JsonNode scope,JsonNode input) throws SQLException {
        String ref=text(input,"reference",80),memo=text(input,"memo",500);
        if (ref.length()<3) throw new CommerceProblem(INVALID,"Nhập mã giao dịch ngân hàng, ít nhất 3 ký tự.");
        if (memo.isEmpty()) throw new CommerceProblem(INVALID,"Chép nội dung chuyển khoản trên sao kê.");
        BigDecimal amount=input.required("amount").decimalValue();
        if (amount.signum()<=0) throw new CommerceProblem(INVALID,"Số tiền phải lớn hơn 0.");
        if (Instant.parse(input.required("paidAt").asText()).isAfter(Instant.now()))
            throw new CommerceProblem(INVALID,"Thời điểm tiền về không được ở tương lai.");
        var files=input.required("files");
        if (files.isEmpty()) throw new CommerceProblem(INVALID,"Cần ít nhất một file chứng từ: ảnh chụp sao kê hoặc file sao kê.");
        if (files.size()>5) throw new CommerceProblem(INVALID,"Tối đa 5 file chứng từ.");
        ObjectNode p=scope.deepCopy();
        for (String key:List.of("account","claim","code","paidAt","amount")) p.set(key,input.get(key));
        p.put("source","bank:"+p.get("account").asText()).put("reference",ref).put("memo",memo);
        if (db.account(p).isEmpty()) throw new CommerceProblem(INVALID,"Chọn tài khoản nhận tiền.");
        var current=order(p);
        p.set("order",current.required("id"));
        db.lockid(p);
        String state=current.get("state").asText(),action=input.path("action").asText(""),chosen="allocate";
        if ("paid".equals(state)) throw new CommerceProblem(CONFLICT,"Đơn đã thanh toán đủ. Xử lý khoản này bằng hồ sơ hoàn tiền.");
        if (current.path("refunded").asBoolean()) {
            // The order was refunded: money arriving now is all sent back and the order stays closed.
            chosen="split";
        } else if (Set.of("expired","cancelled").contains(state)) {
            if (!"reopen".equals(action)) throw new CommerceProblem(CONFLICT,"Đơn đã hết hạn hoặc đã hủy. Chọn mở lại đơn với giá cũ.");
            if (!current.path("price_current").asBoolean()) throw new CommerceProblem(CONFLICT,"Giá đã thay đổi, chỉ có thể hoàn tiền.");
            chosen="reopen";
        } else if (amount.compareTo(current.required("left_amount").decimalValue())>0) {
            if (!"split".equals(action)) throw new CommerceProblem(CONFLICT,"Số tiền lớn hơn số còn phải thu. Chọn ghi đủ và lập hồ sơ hoàn phần thừa.");
            chosen="split";
        }
        String override=text(input,"override",300),code=current.required("transfer_code").asText();
        if (!memo.toUpperCase(Locale.ROOT).contains(code.toUpperCase(Locale.ROOT)) && override.length()<5)
            throw new CommerceProblem(INVALID,"Nội dung sao kê không có mã "+code+". Xác nhận đã kiểm tra và ghi lý do, ít nhất 5 ký tự.");
        var prior=db.prior(p).path(0);
        if (!prior.isMissingNode()) {
            String at=DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(ZONE).format(Instant.parse(prior.get("at").asText()));
            throw new CommerceProblem(CONFLICT,"Giao dịch này đã được ghi nhận lúc "+at+", bởi "+prior.get("who").asText()+".");
        }
        if (p.hasNonNull("claim") && db.claim(p).isEmpty())
            throw new CommerceProblem(CONFLICT,"Báo chuyển khoản này đã được xử lý hoặc không thuộc đơn "+code+".");
        if (!input.path("confirmed").asBoolean()) for (var file:files) {
            if (!db.duplicate(node().set("sha256",file.required("sha256"))).isEmpty())
                throw new CommerceProblem(DUPLICATE_FILE,"File "+file.get("name").asText()+" giống hệt file đã dùng cho một giao dịch khác. Kiểm tra lại trước khi lưu.");
        }
        String id=UUID.randomUUID().toString();
        p.put("id",id).put("action",chosen).put("override",override).put("note",text(input,"note",500));
        if (!changed(db.record(p))) throw new CommerceProblem(CONFLICT,"Giao dịch này vừa được người khác ghi nhận.");
        var wid=db.workspace(p).get(0).required("workspace");
        for (var file:files) {
            ObjectNode payload=file.deepCopy();
            payload.set("wid",wid);
            p.set("file",payments.store(payload));
            db.file(p);
        }
        audit(p,"payment.record",id,node().put("order",code).put("amount",amount).put("reference",ref).put("files",files.size()).put("action",chosen));
        return node().put("id",id).put("state","proposed").put("action",chosen);
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode decide(JsonNode scope,JsonNode input) throws SQLException {
        if (!input.isObject()) throw new CommerceProblem(INVALID,"Thiếu quyết định.");
        var entry=db.entry(scope).path(0);
        if (entry.isMissingNode()) throw new CommerceProblem(MISSING,null);
        if (!"proposed".equals(entry.path("state").asText())) throw new CommerceProblem(CONFLICT,"Ghi nhận này đã được xử lý.");
        if (scope.required("uid").equals(entry.get("proposed_by"))) throw new CommerceProblem(CONFLICT,"Người duyệt phải khác người ghi nhận.");
        ObjectNode p=scope.deepCopy();
        String id=p.required("id").asText(),orderId=entry.required("order_id").asText();
        p.put("order",orderId).put("hours",hours);
        p.set("wid",db.workspace(p).get(0).required("workspace"));
        db.lockspace(p);
        var current=db.lockorder(p).get(0);
        String note=text(input,"note",500),code=current.required("transfer_code").asText();
        p.put("note",note);
        if (!input.path("approve").asBoolean()) {
            if (note.length()<5) throw new CommerceProblem(INVALID,"Ghi lý do trả lại, ít nhất 5 ký tự.");
            db.sendback(p);
            audit(scope,"payment.return",id,node().put("order",code).put("note",note));
            return node().put("state","returned");
        }
        String source="bank:"+entry.get("bank_account_id").asText(),ref=entry.get("reference").asText();
        BigDecimal amount=entry.required("amount").decimalValue();
        p.put("source",source).put("reference",ref).put("amount",amount).set("memo",entry.get("memo"));
        p.set("paidAt",entry.required("precise_time"));
        if (!db.received(p).isEmpty()) throw new CommerceProblem(CONFLICT,"Giao dịch này đã có trong sổ tiền về.");
        db.receipt(p);
        String action=entry.get("action").asText();
        // Also for an entry noted before the refund was approved.
        boolean refundedOrder=order(node().put("code",code)).path("refunded").asBoolean();
        if ("reopen".equals(action) && !refundedOrder) {
            String state=current.path("state").asText();
            if (!Set.of("expired","cancelled").contains(state))
                throw new CommerceProblem(CONFLICT,"Đơn không còn ở trạng thái hết hạn hoặc đã hủy.");
            if (!order(node().put("code",code)).path("price_current").asBoolean())
                throw new CommerceProblem(CONFLICT,"Giá đã thay đổi, chỉ có thể hoàn tiền.");
            if (!db.active(p).isEmpty()) throw new CommerceProblem(CONFLICT,"Không gian đã có đơn khác đang mở. Chỉ có thể hoàn tiền.");
            db.reopen(p);
            audit(scope,"order.reopen",orderId,node().put("order",code).put("from",state));
        }
        BigDecimal left=current.required("total").decimalValue().subtract(current.required("allocated").decimalValue());
        if (!refundedOrder && "allocate".equals(action) && amount.compareTo(left)>0)
            throw new CommerceProblem(CONFLICT,"Số tiền nay lớn hơn số còn phải thu của đơn. Trả lại để ghi nhận lại với lựa chọn hoàn phần thừa.");
        BigDecimal applied=refundedOrder?BigDecimal.ZERO:amount.min(left),refund=amount.subtract(applied);
        if (input.hasNonNull("openBook")) {
            if (!input.get("openBook").isBoolean()) throw new CommerceProblem(INVALID,"Thiếu quyết định.");
            db.opening(p.set("openBook",input.get("openBook")));
        }
        var allocation=node().put("source",source).put("reference",ref).put("id",orderId).put("applied",applied);
        boolean paid=applied.signum()>0 && commerce.allocate(allocation).required("complete").asBoolean();
        if (refund.signum()>0) {
            db.refund(p.put("refundId",UUID.randomUUID().toString()).put("refund",refund));
            if (applied.signum()==0) db.fullrefund(p);
        }
        if (entry.hasNonNull("claim_id")) db.used(p.set("claim",entry.get("claim_id")));
        db.approve(p);
        if (paid) {
            db.settled(p);
            AfterCommit.run(() -> provisioning.afterReceipt(allocation));
        } else {
            db.extend(p);
            if (applied.signum()>0) db.notice(p.put("key","partial-"+id).put("title","Đã nhận một phần thanh toán"));
        }
        var result=node().put("paid",paid).put("applied",applied).put("refund",refund);
        audit(scope,"payment.approve",id,result.deepCopy().put("order",code).put("amount",amount));
        return result.put("state","approved");
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode reject(JsonNode scope,JsonNode input) throws SQLException {
        String code=input.path("code").asText("");
        if (!Set.of("not_received","amount_mismatch","memo_missing","other").contains(code))
            throw new CommerceProblem(INVALID,"Chọn lý do từ chối.");
        String message=text(input,"message",300);
        if ("other".equals(code) && message.length()<5)
            throw new CommerceProblem(INVALID,"Lý do khác cần câu giải thích cho khách, ít nhất 5 ký tự.");
        var row=db.report(scope).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(MISSING,null);
        if (!db.proposed(scope).isEmpty())
            throw new CommerceProblem(CONFLICT,"Báo chuyển khoản này đang có ghi nhận chờ duyệt. Duyệt hoặc trả lại ghi nhận trước.");
        ObjectNode p=scope.deepCopy();
        if (!changed(db.reject(p.put("code",code).put("message",message))))
            throw new CommerceProblem(CONFLICT,"Báo chuyển khoản này đã được xử lý.");
        String id=scope.required("id").asText();
        p.set("order",row.required("order_id"));
        p.set("wid",row.required("workspace"));
        db.restore(p);
        db.alert(p.put("key","claim-rejected-"+id).put("title","Chưa xác nhận được thanh toán"));
        audit(scope,"payment.claim_reject",id,node().put("code",code).put("message",message).set("order",row.get("transfer_code")));
        return node().put("state","rejected");
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode refunded(JsonNode scope,JsonNode input) throws SQLException {
        String reference=text(input,"reference",80);
        if (reference.length()<3) throw new CommerceProblem(INVALID,"Nhập mã giao dịch hoàn tiền.");
        ObjectNode p=scope.deepCopy();
        var row=db.done(p.put("reference",reference));
        if (!changed(row)) throw new CommerceProblem(CONFLICT,"Hồ sơ hoàn tiền đã đóng.");
        audit(scope,"refund.done",scope.required("id").asText(),node().put("reference",reference));
        return node().put("state",row.get(0).required("state").asText());
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode export(JsonNode scope) throws SQLException {
        var result=db.export(range(scope));
        audit(scope,"payment.export",scope.get("from").asText()+".."+scope.get("to").asText(),node().put("rows",result.size()));
        return result;
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode digest(JsonNode scope) throws SQLException {
        if (opsMail.isBlank()) return json.nullNode();
        Instant now=Instant.now();
        var items=json.createArrayNode();
        for (var row:db.waiting(scope)) {
            long mins=Duration.between(Instant.parse(row.get("since").asText()),now).toMinutes();
            String waiting=mins<60?mins+" phút":mins/60+" giờ "+mins%60+" phút";
            items.add(MailModels.item(row.get("code").asText(),row.get("kind").asText(),
                    row.get("amount").decimalValue().longValueExact(),waiting));
        }
        boolean paymentsOnly=!items.isEmpty();
        for (var row:db.tasks(scope)) {
            long minutes=WorkingHours.workingMinutes(Instant.parse(row.get("since").asText()),now);
            if (minutes<240) continue;
            items.add(MailModels.task(row.get("code").asText(),row.get("kind").asText(),minutes/60+" giờ làm việc"));
            paymentsOnly=false;
        }
        if (items.isEmpty()) return json.nullNode();
        String hour=DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH").withZone(ZONE).format(now);
        var payload=node().put("key","ops-"+hour).put("recipient",opsMail.strip().toLowerCase(Locale.ROOT)).put("template","I01").put("priority",4);
        payload.putObject("data").put("count",items.size()).put("paymentsOnly",paymentsOnly).set("items",items);
        return mail.enqueue(payload);
    }
}
