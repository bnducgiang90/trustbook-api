package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.ConsoleRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;

@Service
@RequiredArgsConstructor
public class ConsoleService {
    private final ConsoleRepository db;
    private final StaffService staff;
    private final EnrollmentService books;
    private final OpeningService opening;
    private final SettlementService commerce;
    private final ObjectMapper json;
    @Value("${TRUSTBOOK_SLA_RECONCILE_MIN:240}") private int reconcile;
    @Value("${TRUSTBOOK_SLA_ACTIVATION_MIN:15}") private int activation;
    @Value("${TRUSTBOOK_SLA_INVOICE_MIN:1440}") private int invoice;
    @Value("${TRUSTBOOK_SLA_REQUEST_MIN:480}") private int request;
    @Value("${TRUSTBOOK_SLA_BOOK_MIN:1440}") private int book;
    @Value("${TRUSTBOOK_SLA_PAYMENT_MIN:120}") private int payment;

    private ObjectNode node() { return json.createObjectNode(); }
    private String field(String value,int max) {
        if (value==null || value.isBlank() || value.length()>max) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
        return value.strip();
    }
    private String optional(String value,int max) {
        return value==null || value.isBlank()?"":field(value,max);
    }
    private String evidence(JsonNode input) {
        String proof=optional(input.path("evidence").asText(""),500);
        if (proof.length()<5) throw new CommerceProblem(INVALID,"Ghi căn cứ xử lý, tối thiểu 5 ký tự.");
        return proof;
    }
    private boolean changed(JsonNode rows) { return rows.get(0).required("changed").asBoolean(); }
    private void audit(JsonNode scope,String action,String ref,JsonNode detail) {
        var event=node().put("action",action).put("ref",ref);
        event.set("uid",scope.required("uid"));
        if (detail!=null) event.set("detail",detail);
        staff.log(event);
    }
    private void audit(JsonNode scope,String action,JsonNode detail) {
        audit(scope,action,scope.required("id").asText(),detail);
    }

    public JsonNode overview(JsonNode scope) throws SQLException {
        return db.overview(node().put("payments",payment).put("receipts",reconcile).put("activations",activation)
                .put("invoices",invoice).put("requests",request).put("books",book));
    }

    public JsonNode receipts(JsonNode scope) throws SQLException { return db.receipts(scope); }
    public JsonNode activations(JsonNode scope) throws SQLException { return db.activations(scope); }
    public JsonNode invoices(JsonNode scope) throws SQLException { return db.invoices(scope); }
    public JsonNode requests(JsonNode scope) throws SQLException { return db.requests(scope); }
    public JsonNode bookReviews(JsonNode scope) throws SQLException { return db.books(scope); }
    public JsonNode checkLater(JsonNode scope) throws SQLException { return db.later(scope); }
    public JsonNode log(JsonNode scope) throws SQLException { return db.log(scope); }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode propose(JsonNode scope,JsonNode input) throws SQLException {
        if (!input.hasNonNull("source") || !input.hasNonNull("reference")) throw new CommerceProblem(INVALID,"Chọn giao dịch cần xử lý.");
        String action=input.path("action").asText("");
        if (!Set.of("allocate","refund").contains(action)) throw new CommerceProblem(INVALID,"Chọn ghi nhận vào đơn hoặc hoàn tiền.");
        String proof=evidence(input);
        ObjectNode p=scope.deepCopy();
        String source=input.get("source").asText(),reference=input.get("reference").asText();
        p.put("source",source).put("reference",reference).put("action",action).put("evidence",proof);
        if (!"review".equals(db.receipt(p).path(0).path("state").asText()))
            throw new CommerceProblem(CONFLICT,"Giao dịch không còn ở hàng chờ đối soát.");
        if ("allocate".equals(action)) {
            p.put("code",field(input.path("transferCode").asText(""),40).toUpperCase(Locale.ROOT));
            var order=db.order(p).path(0);
            if (order.isMissingNode()) throw new CommerceProblem(INVALID,"Không có đơn với mã chuyển khoản này.");
            p.set("order",order.required("id"));
        }
        String id=UUID.randomUUID().toString();
        if (!changed(db.propose(p.put("id",id)))) throw new CommerceProblem(CONFLICT,"Giao dịch đã có đề xuất đang chờ duyệt.");
        audit(scope,"receipt.propose",source+"/"+reference,node().put("action",action).put("order",p.path("order").asText("null")).put("evidence",proof));
        return node().put("id",id).put("state","proposed");
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode decideReceipt(JsonNode scope,JsonNode input) throws SQLException {
        var row=db.proposal(scope).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(MISSING,null);
        if (!"proposed".equals(row.path("state").asText())) throw new CommerceProblem(CONFLICT,"Đề xuất đã được xử lý.");
        if (scope.required("uid").equals(row.get("proposed_by"))) throw new CommerceProblem(CONFLICT,"Người duyệt phải khác người đề xuất.");
        String source=row.required("source").asText(),ref=row.required("reference").asText(),action=row.required("action").asText();
        boolean approved=input.path("approve").asBoolean();
        if (approved) {
            if ("allocate".equals(action)) commerce.allocate(node().put("source",source).put("reference",ref).set("id",row.required("order_id")));
            else if (!changed(db.refund(row))) throw new CommerceProblem(CONFLICT,"Giao dịch không còn ở hàng chờ đối soát.");
        }
        String state=approved?"applied":"rejected";
        ObjectNode p=scope.deepCopy();
        db.decide(p.put("state",state));
        audit(scope,approved?"receipt.approve":"receipt.reject",source+"/"+ref,node().put("case",scope.get("id").asText())
                .put("action",action).put("note",optional(input.path("note").asText(""),300)));
        return node().put("state",state);
    }

    public JsonNode retry(JsonNode scope) throws SQLException {
        String error=null;
        try { commerce.activate(scope); }
        catch (CommerceProblem failure) { error=failure.getMessage(); }
        catch (RuntimeException failure) { error="Lỗi hệ thống khi kích hoạt ("+failure.getClass().getSimpleName()+")."; }
        boolean done=!db.started(scope).isEmpty();
        if (done) opening.settle(scope);
        audit(scope,"activation.retry",node().put("done",done).put("error",Objects.toString(error,"")));
        var result=node().put("done",done);
        if (!done) result.put("message",Objects.toString(error,"Chưa đến ngày hiệu lực hoặc đơn chưa đủ điều kiện kích hoạt."));
        return result;
    }

    // P2-01: refund of a paid order that could not be activated. The procedures lock and re-check everything.
    @Transactional(rollbackFor=SQLException.class)
    public JsonNode proposeRefund(JsonNode scope,JsonNode input) throws SQLException {
        String reason=input.path("reason").asText("").strip();
        if (reason.length()<5 || reason.length()>500) throw new CommerceProblem(INVALID,"Ghi lý do hoàn tiền, từ 5 đến 500 ký tự.");
        ObjectNode p=scope.deepCopy();
        p.set("orderId",scope.required("id"));
        var result=db.refundPropose(p.put("reason",reason)).get(0);
        audit(scope,"refund.propose",node().put("amount",result.required("amount").decimalValue()).put("reason",reason));
        return result;
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode decideRefund(JsonNode scope,JsonNode input) throws SQLException {
        if (!input.path("approve").isBoolean()) throw new CommerceProblem(INVALID,"Thiếu quyết định.");
        boolean approve=input.get("approve").booleanValue();
        String note=optional(input.path("note").asText(""),500);
        ObjectNode p=scope.deepCopy();
        p.set("orderId",scope.required("id"));
        var result=db.refundDecide(p.put("approve",approve).put("note",note)).get(0);
        audit(scope,approve?"refund.approve":"refund.reject",
                node().put("amount",result.required("amount").decimalValue()).put("note",note));
        return result;
    }

    private static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode issueInvoice(JsonNode scope,JsonNode input) throws SQLException {
        var current=db.current(scope).path(0);
        if (current.isMissingNode()) throw new CommerceProblem(MISSING,null);
        String series=input.path("series").asText(""),number=input.path("number").asText("");
        String issuedOn=input.path("issuedOn").asText(""),lookupUrl=input.path("lookupUrl").asText("");
        String lookupCode=input.path("lookupCode").asText("");
        boolean edit="issued".equals(current.path("state").asText());
        if(edit && !current.hasNonNull("issued_by"))throw new CommerceProblem(CONFLICT,"Hóa đơn này do nhà cung cấp hóa đơn điện tử phát hành, không sửa ở đây.");
        if(edit && Instant.parse(current.get("recorded_at").asText()).isBefore(Instant.now().minusSeconds(24*3600)))
            throw new CommerceProblem(CONFLICT,"Đã quá 24 giờ kể từ khi ghi nhận. Sai sót sau thời hạn này xử lý bằng hóa đơn điều chỉnh hoặc thay thế.");
        String s=Objects.toString(series,"").strip().toUpperCase(Locale.ROOT);
        if(!s.matches("[0-9][CK][0-9]{2}[A-Z]{3}"))throw new CommerceProblem(INVALID,"Ký hiệu hóa đơn gồm 7 ký tự, ví dụ 1C26TTB.");
        String n=Objects.toString(number,"").strip();
        if(!n.matches("[0-9]{1,8}"))throw new CommerceProblem(INVALID,"Số hóa đơn là dãy số, tối đa 8 chữ số.");
        n=n.replaceFirst("^0+(?=.)","");
        LocalDate day;
        try{day=LocalDate.parse(Objects.toString(issuedOn,"").strip());}
        catch(java.time.format.DateTimeParseException e){throw new CommerceProblem(INVALID,"Nhập ngày phát hành.");}
        if(day.isAfter(LocalDate.now(ZONE)))throw new CommerceProblem(INVALID,"Ngày phát hành không được ở tương lai.");
        if(current.hasNonNull("paid_at") && day.isBefore(Instant.parse(current.get("paid_at").asText()).atZone(ZONE).toLocalDate()))
            throw new CommerceProblem(INVALID,"Ngày phát hành không được trước ngày khách thanh toán.");
        String url=field(lookupUrl,1500);
        try{
            var uri=java.net.URI.create(url);
            if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)throw new IllegalArgumentException();
        }catch(IllegalArgumentException e){throw new CommerceProblem(INVALID,"Đường dẫn tra cứu phải bắt đầu bằng https://.");}
        String code=optional(lookupCode,60);
        ObjectNode p=scope.deepCopy();
        String fileId=current.path("file_id").asText(null);
        if (input.hasNonNull("content")) {
            fileId=UUID.randomUUID().toString();
            var pdf=p.deepCopy().put("fileId",fileId).put("type","application/pdf");
            for (String key:List.of("content","hash","size","name")) pdf.set(key,input.required(key));
            db.pdf(pdf);
        }
        var saved=db.issue(p.put("series",s).put("number",n).put("reference",s+" "+n)
                .put("issued",day.atStartOfDay(ZONE).toInstant().toString()).put("url",url)
                .put("code",code.isEmpty()?null:code).put("fileId",fileId));
        if (!edit) db.notice(scope);
        audit(scope,edit?"invoice.correct":"invoice.issue",node().put("series",s).put("number",n)
                .put("issued",day.toString()).put("file",Objects.toString(fileId,"")));
        return node().put("state","issued").put("reference",s+" "+n).put("corrected",edit)
                .put("needsAdjustment",saved.path(0).path("needs_adjustment").asBoolean());
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode requeue(JsonNode scope) throws SQLException {
        if (!changed(db.requeue(scope))) throw new CommerceProblem(CONFLICT,"Chỉ gửi lại được hóa đơn đang lỗi.");
        audit(scope,"invoice.requeue",null);
        return node().put("state","pending");
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode step(JsonNode scope,JsonNode input) throws SQLException {
        String state=input.path("state").asText("");
        String before=switch(state) {
            case "working" -> "open";
            case "resolved" -> "working";
            default -> throw new CommerceProblem(INVALID,"Trạng thái không hợp lệ.");
        };
        String note=optional(input.path("note").asText(""),1000);
        if ("resolved".equals(state) && note.length()<5) throw new CommerceProblem(INVALID,"Ghi kết quả xử lý trước khi đóng yêu cầu.");
        ObjectNode p=scope.deepCopy();
        if (!changed(db.step(p.put("state",state).put("before",before).put("note",note))))
            throw new CommerceProblem(CONFLICT,"Tải lại yêu cầu. Yêu cầu lưu trữ và bàn giao được đóng bằng nút xử lý riêng.");
        audit(scope,"request."+state,node().put("note",note));
        return node().put("state",state);
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode recover(JsonNode scope,JsonNode input) throws SQLException {
        String proof=evidence(input);
        books.recover(scope,node().put("approve",true).put("evidence",proof));
        audit(scope,"retention.confirm",node().put("evidence",proof));
        return node().put("state","resolved");
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode handover(JsonNode scope,JsonNode input) throws SQLException {
        if (!input.isObject()) throw new CommerceProblem(INVALID,"Thiếu thông tin bàn giao.");
        String proof=evidence(input);
        ObjectNode transfer=input.deepCopy();
        books.transfer(scope,transfer.put("evidence",proof).set("operator",scope.required("operator")));
        audit(scope,"handover",node().put("receiving",input.path("receivingCase").asText())
                .put("mst",input.path("mst").asText()).put("evidence",proof));
        return node().put("state","resolved");
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode checked(JsonNode scope,JsonNode input) throws SQLException {
        String result=input.path("result").asText("");
        if (!Set.of("ok","problem").contains(result)) throw new CommerceProblem(INVALID,"Chọn kết quả đối chiếu.");
        String note=input.path("note").asText("").strip();
        if (note.length()<5 || note.length()>500) throw new CommerceProblem(INVALID,"Ghi đã đối chiếu những gì, từ 5 đến 500 ký tự.");
        ObjectNode p=scope.deepCopy();
        var row=db.verify(p.put("result",result+": "+note)).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(CONFLICT,"Đơn vị này đã được đối chiếu. Tải lại danh sách.");
        if ("problem".equals(result)) {
            p.set("wid",row.required("workspace"));
            db.alert(p.put("key","book-check-"+scope.get("id").asText()).put("title",
                    "TrustBook cần đối chiếu thêm thông tin đơn vị "+row.get("name").asText()+". Nhân viên sẽ liên hệ qua email."));
        }
        audit(scope,"book.checked",node().put("result",result).put("note",note));
        return node().put("checked",true).put("result",result);
    }

    public JsonNode declineReasons(JsonNode scope) {
        var result=json.createArrayNode();
        DeclineReasons.ALL.forEach((code,message)->{
            String label=switch(code) {
                case "inactive" -> "MST không hoạt động";
                case "no_authority" -> "Không chứng minh được quyền đại diện";
                case "exists" -> "Đơn vị đã có sổ trên TrustBook";
                case "mismatch" -> "Thông tin không khớp tra cứu";
                default -> "Khác";
            };
            result.addObject().put("code",code).put("label",label).put("message",message);
        });
        return result;
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode decideBook(JsonNode scope,JsonNode input) throws SQLException {
        if (!input.isObject()) throw new CommerceProblem(INVALID,"Thiếu kết quả kiểm tra.");
        String proof=evidence(input);
        var row=db.status(scope).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(MISSING,null);
        String status=row.required("status").asText();
        if (!Set.of("pending","in_review").contains(status))
            throw new CommerceProblem(CONFLICT,"need_info".equals(status)?"Đang chờ khách bổ sung hồ sơ.":"Yêu cầu mở sổ đã được xử lý.");
        boolean approve=input.path("approve").asBoolean();
        String reason=approve?"":input.path("declineCode").asText("").strip();
        if (!approve && !DeclineReasons.ALL.containsKey(reason)) throw new CommerceProblem(INVALID,"Chọn lý do không duyệt.");
        books.decide(scope,node().put("approve",approve).put("evidence",proof).put("declineCode",reason));
        audit(scope,approve?"book.approve":"book.decline",node().put("evidence",proof).put("reason",reason));
        return node().put("status",approve?"approved":"declined");
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode takeBook(JsonNode scope) throws SQLException {
        books.take(scope);
        audit(scope,"book.take",node());
        return node().put("status","in_review");
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode needInfo(JsonNode scope,JsonNode input) throws SQLException {
        books.needInfo(scope,input);
        audit(scope,"book.need_info",node().put("message",input.path("message").asText("")));
        return node().put("status","need_info");
    }

    private String unitCode(JsonNode params) {
        String mst=params.path("mst").asText("").strip();
        if (!mst.matches("[0-9A-Za-z-]{3,20}")) throw new CommerceProblem(INVALID,"Nhập mã số thuế của đơn vị.");
        return mst;
    }

    public JsonNode unitAdmins(JsonNode scope) throws SQLException {
        var p=node().put("mst",unitCode(scope));
        var row=db.unit(p).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(MISSING,"Không tìm thấy đơn vị có mã số thuế này.");
        ObjectNode result=row.deepCopy();
        return result.set("users",db.users(p));
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode grantUnitAdmin(JsonNode scope,JsonNode input) throws SQLException {
        String user=input.path("username").asText("").strip();
        if (user.isEmpty()) throw new CommerceProblem(INVALID,"Chọn người dùng.");
        String mst=unitCode(input),proof=evidence(input);
        ObjectNode p=scope.deepCopy();
        p.put("username",user).put("mst",mst);
        if (db.self(p).get(0).required("exists").asBoolean())
            throw new CommerceProblem(INVALID,"Không tự cấp quyền quản trị cho chính mình. Nhờ người vận hành khác thực hiện.");
        if (!changed(db.grantmanager(p))) throw new CommerceProblem(INVALID,"Chỉ cấp cho người dùng của đơn vị hoặc người đã có quyền vào đơn vị.");
        db.purchase(p);
        audit(scope,"unit.manager",mst,node().put("username",user).put("evidence",proof));
        return node().put("mst",mst).put("username",user).put("role","manager");
    }

    public JsonNode notices(JsonNode scope) throws SQLException {
        var result=node();
        result.set("items",db.items(scope));
        return result.set("unread",db.unread(scope).get(0).required("count"));
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode readNotices(JsonNode scope) throws SQLException {
        db.mark(scope);
        return node().put("unread",0);
    }
}
