package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.EnrollmentRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=SQLException.class)
public class EnrollmentService {
    private final EnrollmentRepository db;
    private final OrderService orders;
    private final PaymentService payments;
    private final MailDataService mail;
    private final ObjectMapper mapper;
    @Value("${trustbook.mail.ops:}") private String opsMail;

    private String field(JsonNode input,String key,int length) {
        String value=input.path(key).asText("");
        if (value.isBlank() || value.length()>length) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
        return value.strip();
    }

    private String partial(JsonNode input,String key,int length) {
        String value=input.path(key).asText("");
        if (value.length()>length) throw new CommerceProblem(INVALID,"Trường thiết lập quá dài.");
        return value.strip();
    }

    private void history(JsonNode params,String state,String note) throws SQLException {
        ObjectNode entry=params.deepCopy();
        db.history(entry.put("state",state).put("note",Objects.toString(note,"")));
    }

    private void notice(JsonNode params,String prefix,String title) throws SQLException {
        ObjectNode message=params.deepCopy();
        db.notice(message.put("key",prefix+params.required("id").asText()+"-"+System.currentTimeMillis()).put("title",title));
    }

    private void inbox(JsonNode params) {
        if (opsMail.isBlank()) return;
        String id=params.required("id").asText();
        var message=mapper.createObjectNode().put("key","ops-book-"+id+"-"+System.currentTimeMillis())
                .put("template","I02").put("recipient",opsMail).put("priority",3);
        message.set("workspace",params.required("wid"));
        message.putObject("data").put("request",id);
        mail.enqueue(message);
    }

    private JsonNode owner(JsonNode scope) throws SQLException {
        var row=db.owner(scope).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(FORBIDDEN,null);
        return row;
    }

    public JsonNode draft(JsonNode scope) throws SQLException {
        owner(scope);
        var row=db.draft(scope).path(0);
        return row.isMissingNode()?mapper.createObjectNode().put("version",0):row;
    }

    public JsonNode save(JsonNode scope,JsonNode input) throws SQLException {
        int version=draft(scope).required("version").asInt();
        if (!input.isObject() || input.path("version").asInt(0)!=version || version<0)
            throw new CommerceProblem(CONFLICT,"Nháp đã thay đổi. Tải lại trước khi lưu.");
        ObjectNode params=scope.deepCopy();
        db.save(params.put("version",version+1).put("name",partial(input,"name",150))
                .put("mst",partial(input,"mst",14)).put("email",partial(input,"email",200))
                .put("opened",partial(input,"opened",10)).put("mode",partial(input,"mode",30))
                .put("address",partial(input,"address",300)));
        return mapper.createObjectNode().put("version",version+1);
    }

    private void mode(String plan,String mode) {
        // QA-13 (R3-18): Allow Basic->Pro workspaces to keep sme/enterprise books without hard-locking Pro to enterprise only
        boolean valid=switch(plan) {
            case "Mini" -> mode.equals("household");
            case "Basic", "Pro" -> Set.of("sme","enterprise").contains(mode);
            default -> Set.of("household","sme","enterprise").contains(mode);
        };
        if (!valid) throw new CommerceProblem(INVALID,"Kiểm tra loại đơn vị và quyền phục vụ.");
    }

    public JsonNode apply(JsonNode scope,JsonNode input) throws SQLException {
        String plan=owner(scope).path("plan").asText("");
        String name=field(input,"name",150),email=field(input,"email",80).toLowerCase(Locale.ROOT);
        if (!email.matches("[a-z0-9_.+%-]+@[a-z0-9.-]+[.][a-z]{2,}")) throw new CommerceProblem(INVALID,"Email không hợp lệ.");
        String mst=input.path("mst").asText(""),mode=input.path("mode").asText("");
        LocalDate day;
        try {
            day=LocalDate.parse(input.path("opened").asText(""));
            if (!mst.matches("[0-9]{10}(-?[0-9]{3})?") || day.getYear()<1900 || day.getYear()>2200 ||
                    !input.path("authorized").asBoolean()) throw new DateTimeException("book");
        } catch (DateTimeException error) {
            throw new CommerceProblem(INVALID,"Kiểm tra ngày mở sổ, MST và quyền đại diện.");
        }
        mode(plan,mode);
        if (mst.length()==13) mst=mst.substring(0,10)+"-"+mst.substring(10);
        ObjectNode params=scope.deepCopy();
        var row=db.apply(params.put("id",UUID.randomUUID().toString()).put("name",name).put("mst",mst)
                .put("email",email).put("mode",mode).put("opened",day.toString()).put("address",partial(input,"address",300))).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(CONFLICT,"Đơn vị đã được thiết lập.");
        params.set("id",row.required("id"));
        notice(params,"book-request-","Đã nhận yêu cầu mở sổ cho "+name);
        if (input.hasNonNull("draftVersion")) {
            if (db.draft(scope).path(0).path("version").asInt()!=input.get("draftVersion").asInt(-1))
                throw new CommerceProblem(CONFLICT,"Nháp đã thay đổi. Tải lại trước khi gửi.");
            db.clear(scope);
        }
        history(params,"pending","");
        inbox(params);
        return row;
    }

    private boolean changed(JsonNode rows) {
        return rows.get(0).required("changed").asBoolean();
    }

    public JsonNode recover(JsonNode scope,JsonNode input) throws SQLException {
        ObjectNode p=scope.deepCopy();
        p.put("evidence",field(input,"evidence",300));
        if (!input.path("approve").asBoolean()) throw new CommerceProblem(INVALID,"Cần xác nhận kết quả kiểm tra khôi phục.");
        if (!changed(db.recover(p))) throw new CommerceProblem(CONFLICT,"Kiểm tra yêu cầu lưu trữ.");
        return mapper.nullNode();
    }

    public JsonNode transfer(JsonNode scope,JsonNode input) throws SQLException {
        ObjectNode p=scope.deepCopy();
        p.put("evidence",field(input,"evidence",300)).put("operator",field(input,"operator",120));
        String mst=input.path("mst").asText(null);
        try {
            String receiving=UUID.fromString(input.path("receivingCase").asText("")).toString();
            if (receiving.equals(scope.required("id").asText()) || mst==null) throw new IllegalArgumentException();
            p.put("receivingCase",receiving).put("mst",mst);
        } catch (IllegalArgumentException invalid) {
            throw new CommerceProblem(INVALID,"Cần hai yêu cầu bàn giao và MST.");
        }
        var cases=db.cases(p);
        if (cases.size()!=2) throw new CommerceProblem(INVALID,"Cần yêu cầu của chủ hai không gian.");
        int index=cases.get(0).get("id").equals(p.get("id"))?0:1;
        var origin=cases.get(index);
        var dest=cases.get(1-index);
        var prior=db.prior(p).path(0);
        if (!prior.isMissingNode()) {
            if (prior.get("target_case").equals(p.get("receivingCase")) && prior.get("mst").equals(p.get("mst"))) return mapper.nullNode();
            throw new CommerceProblem(CONFLICT,"Yêu cầu đã bàn giao sổ khác.");
        }
        boolean valid="Partner".equals(origin.path("plan").asText()) && !"Partner".equals(dest.path("plan").asText())
                && !origin.get("applicant").equals(dest.get("applicant")) && dest.path("active").asBoolean();
        for (var row:cases) valid &= !"resolved".equals(row.path("state").asText())
                && Arrays.asList(row.path("description").asText().split("[^0-9-]+")).contains(mst);
        if (!valid) throw new CommerceProblem(INVALID,"Kiểm tra chủ cũ, chủ mới, MST trong cả hai yêu cầu và gói còn hiệu lực.");
        p.set("origin",origin.required("workspace"));
        p.set("target",dest.required("workspace"));
        p.set("owner",dest.required("applicant"));
        var unit=db.unit(p).path(0);
        if (unit.isMissingNode()) throw new CommerceProblem(CONFLICT,"Sổ đã chuyển hoặc chưa được đại lý quản lý.");
        mode(dest.path("plan").asText(),unit.path("mode").asText());
        if (db.usage(p).get(0).required("count").asLong()>=dest.required("unit_limit").asLong())
            throw new CommerceProblem(CONFLICT,"Gói tiếp nhận đã đủ số đơn vị.");
        if (db.linked(p).get(0).required("exists").asBoolean())
            throw new CommerceProblem(CONFLICT,"Cần rà soát tài khoản đại lý có đơn vị gốc là sổ bàn giao.");
        db.transfer(p);
        return mapper.nullNode();
    }

    private void open(JsonNode row) throws SQLException {
        ObjectNode book=row.deepCopy();
        int year=LocalDate.parse(row.required("opened").asText()).getYear();
        if (!db.existing(book).isEmpty()) throw new CommerceProblem(CONFLICT,"Đơn vị đã có hồ sơ. Dùng quy trình cấp quyền vào sổ hiện hữu.");
        if (!changed(db.register(book))) throw new CommerceProblem(CONFLICT,"Đơn vị đang được thiết lập.");
        db.year(book.put("year",year).put("label","Năm "+year));
        var scope=mapper.createObjectNode();
        scope.set("wid",row.required("workspace"));
        scope.set("uid",row.required("applicant"));
        orders.setup(scope,book.put("authorized",true));
        db.profile(book);
        if (!"household".equals(row.path("mode").asText()))
            db.seed(book.put("template","TT99-2026").put("actor","book-approval"));
    }

    public JsonNode decide(JsonNode scope,JsonNode input) throws SQLException {
        ObjectNode p=scope.deepCopy();
        p.put("evidence",field(input,"evidence",300));
        var row=db.lock(p).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(MISSING,null);
        String status=row.required("status").asText();
        if (scope.path("automatic").asBoolean() ? !"awaiting_payment".equals(status) : !Set.of("pending","in_review").contains(status))
            return mapper.nullNode();
        boolean approve=input.path("approve").asBoolean();
        if (approve) open(row);
        String reason=approve ? "" : input.path("declineCode").asText("").strip();
        if (!reason.isEmpty() && !DeclineReasons.ALL.containsKey(reason)) throw new CommerceProblem(INVALID,"Chọn lý do không duyệt.");
        String state=approve?"approved":"declined";
        p.set("wid",row.required("workspace"));
        db.decision(p.put("state",state).put("declineCode",reason.isEmpty()?null:reason));
        history(p,state,reason);
        notice(p,approve?"book-approved-":"book-declined-",
                (approve?"Sổ kế toán đã sẵn sàng: ":"Yêu cầu mở sổ chưa được duyệt: ")+row.required("name").asText());
        return mapper.nullNode();
    }

    public JsonNode take(JsonNode scope) throws SQLException {
        if (!changed(db.take(scope))) throw new CommerceProblem(CONFLICT,"Yêu cầu không còn chờ nhận xử lý. Tải lại danh sách.");
        history(scope,"in_review","");
        return mapper.nullNode();
    }

    public JsonNode needInfo(JsonNode scope,JsonNode input) throws SQLException {
        String text=input.path("message").asText("").strip();
        if (text.length()<10 || text.length()>1000) throw new CommerceProblem(INVALID,"Ghi rõ khách cần bổ sung gì, từ 10 đến 1000 ký tự.");
        ObjectNode p=scope.deepCopy();
        var row=db.info(p.put("message",text)).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(CONFLICT,"Yêu cầu không còn ở trạng thái xử lý. Tải lại danh sách.");
        history(p,"need_info",text);
        p.set("wid",row.required("workspace"));
        notice(p,"book-info-","Cần bổ sung hồ sơ mở sổ: "+row.required("name").asText());
        return mapper.nullNode();
    }

    public JsonNode reply(JsonNode scope,JsonNode input) throws SQLException {
        if (db.access(scope).isEmpty()) throw new CommerceProblem(MISSING,null);
        String text=input.path("message").asText("").strip();
        if (text.length()<5 || text.length()>2000) throw new CommerceProblem(INVALID,"Trả lời từ 5 đến 2000 ký tự.");
        ObjectNode p=scope.deepCopy();
        var row=db.reply(p.put("message",text)).path(0);
        if (row.isMissingNode()) throw new CommerceProblem(CONFLICT,"Yêu cầu không còn chờ bổ sung. Tải lại trang.");
        history(p,"in_review",text);
        p.set("ref",scope.required("id"));
        p.set("assignee",row.get("assignee"));
        db.alert(p.put("title","Khách đã bổ sung hồ sơ: "+row.get("name").asText()+" (MST "+row.get("mst").asText()+")"));
        return mapper.createObjectNode().put("status","in_review");
    }

    public JsonNode attach(JsonNode scope,JsonNode file) throws SQLException {
        if (db.access(scope).isEmpty()) throw new CommerceProblem(MISSING,null);
        String status=db.lock(scope).path(0).path("status").asText("");
        if (!Set.of("awaiting_payment","pending","in_review","need_info").contains(status))
            throw new CommerceProblem(CONFLICT,"Yêu cầu đã có kết quả, không nhận thêm giấy tờ.");
        if (db.files(scope).get(0).required("count").asInt()>=3)
            throw new CommerceProblem(CONFLICT,"Mỗi yêu cầu nhận tối đa 3 tệp.");
        ObjectNode p=scope.deepCopy();
        var id=payments.store(file);
        p.set("file",id);
        db.attach(p);
        history(scope,"file",file.required("name").asText());
        return mapper.createObjectNode().set("id",id);
    }

    public JsonNode pending(JsonNode scope) throws SQLException {
        if (changed(db.pending(scope))) {
            if (scope.hasNonNull("error")) db.failure(scope);
            history(scope,"pending","");
            notice(scope,"book-request-","Đã nhận yêu cầu mở sổ");
            inbox(scope);
        }
        return mapper.nullNode();
    }
}
