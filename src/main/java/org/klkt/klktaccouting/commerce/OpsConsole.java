package org.klkt.klktaccouting.commerce;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * BA spec G12: the internal operations console. Every route needs a signed-in operator (commerce.staff, spec P4);
 * steps that move money or ownership also need a second person with can_approve. Every action is written to ops_log.
 */
@RestController
@RequestMapping("/api/commerce/ops")
public class OpsConsole {
    private final JdbcTemplate db;
    private final OpsAccess ops;
    private final CommerceService commerce;
    private final BookEnrollment books;
    private final ObjectMapper json;
    private final Map<String,Integer> targets;

    public OpsConsole(DataSource source,OpsAccess ops,CommerceService commerce,BookEnrollment books,ObjectMapper json,
                      @Value("${TRUSTBOOK_SLA_RECONCILE_MIN:240}") int reconcile,@Value("${TRUSTBOOK_SLA_ACTIVATION_MIN:15}") int activation,
                      @Value("${TRUSTBOOK_SLA_INVOICE_MIN:1440}") int invoice,@Value("${TRUSTBOOK_SLA_REQUEST_MIN:480}") int request,
                      @Value("${TRUSTBOOK_SLA_BOOK_MIN:1440}") int book,@Value("${TRUSTBOOK_SLA_PAYMENT_MIN:120}") int payment){
        db=new JdbcTemplate(source);this.ops=ops;this.commerce=commerce;this.books=books;this.json=json;
        targets=Map.of("payments",payment,"receipts",reconcile,"activations",activation,"invoices",invoice,"requests",request,"books",book);
    }

    private String write(Object value){
        try{return json.writeValueAsString(value);}catch(JsonProcessingException e){throw new IllegalStateException(e);}
    }
    /** Spec P4: every staff role reads the overview, the bell and the log; each queue checks its own roles. */
    static final String[] ANY={"admin","ops","sales","legal","finance"};
    private String role(Map<String,Object> user,String... roles){return ops.require(user,roles);}
    private static String optional(String value,int max){
        if(value==null || value.isBlank())return "";
        return CommerceService.field(value,max);
    }
    private static String evidence(String value){
        String text=optional(value,500);
        if(text.length()<5)throw CommerceService.bad("Ghi căn cứ xử lý, tối thiểu 5 ký tự.");
        return text;
    }

    @GetMapping("/overview")
    public Object overview(@RequestAttribute("user") Map<String,Object> user){
        role(user,ANY);
        var queues=new LinkedHashMap<String,String>();
        // R4.1: transfer reports without a recorded entry, and entries waiting for the second person.
        queues.put("payments","""
            select c.created_at as at from commerce.payment_claim c where c.state='open'
              and not exists(select 1 from commerce.payment_entry e where e.claim_id=c.id and e.state='proposed')
            union all select created_at from commerce.payment_entry where state='proposed'
            """);
        queues.put("receipts","select received_at as at from commerce.receipt where state='review'");
        queues.put("activations","select paid_at as at from commerce.orders where state='paid' and period_start is null and (effective_at is null or effective_at<=now())");
        queues.put("invoices","select created_at as at from commerce.invoice_request where state in ('pending','error')");
        queues.put("requests","select created_at as at from commerce.service_request where state<>'resolved'");
        queues.put("books","select created_at as at from commerce.unit_request where status in ('pending','in_review')");
        var out=new ArrayList<Map<String,Object>>();
        for(var q:queues.entrySet()){
            int target=targets.get(q.getKey());
            var row=db.queryForMap("select count(*) as count,min(at) as oldest,count(*) filter (where at<now()-(? * interval '1 minute')) as late from ("+q.getValue()+") q",target);
            row.put("key",q.getKey());row.put("targetMinutes",target);
            out.add(row);
        }
        return out;
    }

    // Reconciliation: receipts the matcher could not apply on its own.
    @GetMapping("/receipts")
    public Object receipts(@RequestAttribute("user") Map<String,Object> user){
        role(user,"ops");
        return db.queryForList("""
            select r.source,r.reference,r.amount,r.memo,r.source_at,r.received_at,r.reason,r.order_id,
                   o.transfer_code,o.state as order_state,o.total-o.allocated as order_left,w.name as workspace_name,
                   c.id as case_id,c.action as case_action,c.order_id as case_order,c.evidence as case_evidence,c.proposed_by as case_by,
                   co.transfer_code as case_code
            from commerce.receipt r left join commerce.orders o on o.id=r.order_id left join commerce.workspace w on w.id=o.workspace
            left join commerce.receipt_case c on c.source=r.source and c.reference=r.reference and c.state='proposed'
            left join commerce.orders co on co.id=c.order_id
            where r.state='review' order by r.received_at limit 200
            """);
    }
    public record Proposal(String source,String reference,String action,String transferCode,String evidence){}
    @Transactional
    @PostMapping("/receipts/propose")
    public Object propose(@RequestAttribute("user") Map<String,Object> user,@RequestBody Proposal in){
        String uid=role(user,"ops");
        if(in==null || in.source()==null || in.reference()==null)throw CommerceService.bad("Chọn giao dịch cần xử lý.");
        String action=Objects.toString(in.action(),"");
        if(!Set.of("allocate","refund").contains(action))throw CommerceService.bad("Chọn ghi nhận vào đơn hoặc hoàn tiền.");
        String proof=evidence(in.evidence());
        var receipt=db.queryForList("select state from commerce.receipt where source=? and reference=? for update",in.source(),in.reference());
        if(receipt.isEmpty() || !"review".equals(receipt.get(0).get("state")))throw CommerceService.conflict("Giao dịch không còn ở hàng chờ đối soát.");
        UUID order=null;
        if("allocate".equals(action)){
            String code=CommerceService.field(in.transferCode(),40).toUpperCase(Locale.ROOT);
            var rows=db.queryForList("select id from commerce.orders where transfer_code=?",code);
            if(rows.isEmpty())throw CommerceService.bad("Không có đơn với mã chuyển khoản này.");
            order=(UUID)rows.get(0).get("id");
        }
        UUID id=UUID.randomUUID();
        try{
            db.update("insert into commerce.receipt_case(id,source,reference,action,order_id,evidence,proposed_by) values(?,?,?,?,?,?,?)",
                id,in.source(),in.reference(),action,order,proof,uid);
        }catch(org.springframework.dao.DuplicateKeyException e){
            throw CommerceService.conflict("Giao dịch đã có đề xuất đang chờ duyệt.");
        }
        ops.log(uid,"receipt.propose",in.source()+"/"+in.reference(),write(Map.of("action",action,"order",String.valueOf(order),"evidence",proof)));
        return Map.of("id",id,"state","proposed");
    }
    public record Decision(boolean approve,String note){}
    @Transactional
    @PostMapping("/receipts/cases/{id}")
    public Object decideReceipt(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody Decision in){
        String uid=role(user,"ops_approver");
        var rows=db.queryForList("select * from commerce.receipt_case where id=? for update",id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var c=rows.get(0);
        if(!"proposed".equals(c.get("state")))throw CommerceService.conflict("Đề xuất đã được xử lý.");
        if(uid.equals(c.get("proposed_by")))throw CommerceService.conflict("Người duyệt phải khác người đề xuất.");
        String source=(String)c.get("source"),ref=(String)c.get("reference");
        if(in!=null && in.approve()){
            if("allocate".equals(c.get("action")))commerce.allocateHeld(source,ref,(UUID)c.get("order_id"));
            else if(db.update("update commerce.receipt set state='refund',reason=coalesce(reason,'')||' | Hoàn tiền: '||? where source=? and reference=? and state='review'",
                c.get("evidence"),source,ref)!=1)throw CommerceService.conflict("Giao dịch không còn ở hàng chờ đối soát.");
        }
        String state=in!=null && in.approve()?"applied":"rejected";
        db.update("update commerce.receipt_case set state=?,decided_by=?,decided_at=now() where id=?",state,uid,id);
        ops.log(uid,"receipt."+(state.equals("applied")?"approve":"reject"),source+"/"+ref,
            write(Map.of("case",id.toString(),"action",c.get("action"),"note",in==null?"":optional(in.note(),300))));
        return Map.of("state",state);
    }

    // Activation: paid orders whose service period has not started.
    @GetMapping("/activations")
    public Object activations(@RequestAttribute("user") Map<String,Object> user){
        role(user,"ops");
        return db.queryForList("""
            select o.id,o.transfer_code,o.kind,o.plan,o.months,o.total,o.paid_at,o.effective_at,w.name as workspace_name,w.id as workspace,
                   exists(select from commerce.service_request r where r.workspace=w.id and r.kind='retention' and r.state<>'resolved') as recovery_hold
            from commerce.orders o join commerce.workspace w on w.id=o.workspace
            where o.state='paid' and o.period_start is null order by o.paid_at limit 200
            """);
    }
    @PostMapping("/activations/{id}/retry")
    public Object retry(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id){
        String uid=role(user,"ops");
        String error=null;
        try{commerce.activate(id);}
        catch(ResponseStatusException e){error=e.getReason();}
        catch(RuntimeException e){error="Lỗi hệ thống khi kích hoạt ("+e.getClass().getSimpleName()+").";}
        var started=db.queryForList("select period_start from commerce.orders where id=? and period_start is not null",id);
        boolean done=!started.isEmpty();
        if(done)books.afterPayment(id);
        ops.log(uid,"activation.retry",id.toString(),write(Map.of("done",done,"error",error==null?"":error)));
        var out=new HashMap<String,Object>();
        out.put("done",done);
        if(!done)out.put("message",error!=null?error:"Chưa đến ngày hiệu lực hoặc đơn chưa đủ điều kiện kích hoạt.");
        return out;
    }

    // Invoices: paid orders whose e-invoice is not issued yet, and those recorded by staff in the last 24 hours.
    @GetMapping("/invoices")
    public Object invoices(@RequestAttribute("user") Map<String,Object> user){
        role(user,"finance","ops");
        return db.queryForList("""
            select i.order_id,i.state,i.created_at,o.transfer_code,o.buyer_name,o.buyer_tax,o.email,o.total,o.paid_at,w.name as workspace_name,
                   i.series,i.number,i.lookup_code,i.lookup_url,i.issued_at,i.recorded_at,i.file_id is not null as has_file,
                   coalesce(op.name,i.issued_by) as issued_by_name
            from commerce.invoice_request i join commerce.orders o on o.id=i.order_id join commerce.workspace w on w.id=o.workspace
            left join commerce.staff op on op.user_id=i.issued_by
            where i.state in ('pending','error') or (i.issued_by is not null and i.recorded_at>now()-interval '24 hours')
            order by i.state desc,i.created_at limit 200
            """);
    }

    static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    static final int INVOICE_PDF_MAX=5*1024*1024;
    /**
     * Spec P1: while no e-invoice provider is connected, staff issue the invoice on the provider's site and record it here.
     * The owner gets E14 with the series, number, lookup code and the PDF. A record can be corrected for 24 hours.
     */
    @Transactional
    @PostMapping(value="/invoices/{id}/issue",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Object issueInvoice(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,
                               @RequestParam String series,@RequestParam String number,@RequestParam String issuedOn,
                               @RequestParam String lookupUrl,@RequestParam(required=false) String lookupCode,
                               @RequestPart(name="file",required=false) MultipartFile file){
        String uid=role(user,"finance","ops");
        var rows=db.queryForList("""
            select i.state,i.issued_by,i.recorded_at,i.file_id,o.paid_at from commerce.invoice_request i join commerce.orders o on o.id=i.order_id
            where i.order_id=? for update of i
            """,id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var current=rows.get(0);
        boolean edit="issued".equals(current.get("state"));
        if(edit && current.get("issued_by")==null)throw CommerceService.conflict("Hóa đơn này do nhà cung cấp hóa đơn điện tử phát hành, không sửa ở đây.");
        if(edit && ((Timestamp)current.get("recorded_at")).toInstant().isBefore(Instant.now().minusSeconds(24*3600)))
            throw CommerceService.conflict("Đã quá 24 giờ kể từ khi ghi nhận. Sai sót sau thời hạn này xử lý bằng hóa đơn điều chỉnh hoặc thay thế.");
        String s=Objects.toString(series,"").strip().toUpperCase(Locale.ROOT);
        if(!s.matches("[0-9][CK][0-9]{2}[A-Z]{3}"))throw CommerceService.bad("Ký hiệu hóa đơn gồm 7 ký tự, ví dụ 1C26TTB.");
        String n=Objects.toString(number,"").strip();
        if(!n.matches("[0-9]{1,8}"))throw CommerceService.bad("Số hóa đơn là dãy số, tối đa 8 chữ số.");
        n=n.replaceFirst("^0+(?=.)","");
        LocalDate day;
        try{day=LocalDate.parse(Objects.toString(issuedOn,"").strip());}
        catch(java.time.format.DateTimeParseException e){throw CommerceService.bad("Nhập ngày phát hành.");}
        if(day.isAfter(LocalDate.now(ZONE)))throw CommerceService.bad("Ngày phát hành không được ở tương lai.");
        if(current.get("paid_at")!=null && day.isBefore(((Timestamp)current.get("paid_at")).toInstant().atZone(ZONE).toLocalDate()))
            throw CommerceService.bad("Ngày phát hành không được trước ngày khách thanh toán.");
        String url=CommerceService.field(lookupUrl,1500);
        try{
            var uri=java.net.URI.create(url);
            if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)throw new IllegalArgumentException();
        }catch(IllegalArgumentException e){throw CommerceService.bad("Đường dẫn tra cứu phải bắt đầu bằng https://.");}
        String code=optional(lookupCode,60);
        UUID fileId=(UUID)current.get("file_id");
        if(file!=null && !file.isEmpty()){
            if(file.getSize()>INVOICE_PDF_MAX)throw CommerceService.bad("File PDF tối đa 5 MB.");
            byte[] data;
            try{data=file.getBytes();}catch(java.io.IOException e){throw CommerceService.bad("Không đọc được file PDF.");}
            if(!"application/pdf".equals(PaymentFiles.sniff(data)))throw CommerceService.bad("Chỉ nhận file PDF của hóa đơn.");
            fileId=UUID.randomUUID();
            db.update("insert into commerce.invoice_file(id,order_id,sha256,name,content_type,size,content,uploaded_by) values(?,?,?,?,?,?,?,?)",
                fileId,id,PaymentFiles.sha256(data),PaymentFiles.cleanName(file.getOriginalFilename()),"application/pdf",data.length,data,uid);
        }
        Timestamp issued=Timestamp.from(day.atStartOfDay(ZONE).toInstant());
        db.update("""
            update commerce.invoice_request set state='issued',series=?,number=?,reference=?,issued_at=?,lookup_url=?,lookup_code=?,file_id=?,
              issued_by=?,recorded_at=coalesce(recorded_at,now()) where order_id=?
            """,s,n,s+" "+n,issued,url,code.isEmpty()?null:code,fileId,uid,id);
        if(!edit)
            db.update("""
                insert into commerce.notice(workspace,event_key,title,order_id)
                select workspace,'invoice-'||id,'Hóa đơn dịch vụ đã phát hành',id from commerce.orders where id=?
                on conflict do nothing
                """,id);
        ops.log(uid,edit?"invoice.correct":"invoice.issue",id.toString(),write(Map.of("series",s,"number",n,"issued",day.toString(),
            "file",fileId==null?"":fileId.toString())));
        return Map.of("state","issued","reference",s+" "+n,"corrected",edit);
    }
    @Transactional
    @PostMapping("/invoices/{id}/requeue")
    public Object requeue(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id){
        String uid=role(user,"finance","ops");
        if(db.update("update commerce.invoice_request set state='pending' where order_id=? and state='error'",id)!=1)
            throw CommerceService.conflict("Chỉ gửi lại được hóa đơn đang lỗi.");
        ops.log(uid,"invoice.requeue",id.toString(),null);
        return Map.of("state","pending");
    }

    // Service requests from buyers and the public consultation form.
    @GetMapping("/requests")
    public Object requests(@RequestAttribute("user") Map<String,Object> user){
        role(user,"ops","sales","legal");
        return db.queryForList("""
            select r.id,r.kind,r.email,r.plan,r.description,r.state,r.handler,r.created_at,r.history::text as history,
                   r.workspace,w.name as workspace_name,w.plan as workspace_plan
            from commerce.service_request r left join commerce.workspace w on w.id=r.workspace
            where r.state<>'resolved' order by r.created_at limit 300
            """);
    }
    public record CaseStep(String state,String note){}
    @Transactional
    @PostMapping("/requests/{id}")
    public Object step(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody CaseStep in){
        String uid=role(user,"ops","sales","legal");
        String target=in==null?"":Objects.toString(in.state(),"");
        String before=switch(target){
            case "working" -> "open";
            case "resolved" -> "working";
            default -> throw CommerceService.bad("Trạng thái không hợp lệ.");
        };
        String note=optional(in.note(),1000);
        if("resolved".equals(target) && note.length()<5)throw CommerceService.bad("Ghi kết quả xử lý trước khi đóng yêu cầu.");
        int count=db.update("""
            update commerce.service_request set state=?,handler=?,history=history||jsonb_build_object('at',now(),'actor',?::text,'state',?::text,'note',?::text)
            where id=? and state=? and (kind not in ('retention','handover') or ?<>'resolved')
            """,target,uid,uid,target,note,id,before,target);
        if(count!=1)throw CommerceService.conflict("Tải lại yêu cầu. Yêu cầu lưu trữ và bàn giao được đóng bằng nút xử lý riêng.");
        ops.log(uid,"request."+target,id.toString(),write(Map.of("note",note)));
        return Map.of("state",target);
    }
    public record Recovery(String evidence){}
    @Transactional
    @PostMapping("/requests/{id}/recover")
    public Object recover(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody Recovery in){
        String uid=role(user,"legal");
        String proof=evidence(in==null?null:in.evidence());
        books.recover(id,new BookEnrollment.Review(true,proof),uid);
        ops.log(uid,"retention.confirm",id.toString(),write(Map.of("evidence",proof)));
        return Map.of("state","resolved");
    }
    public record Transfer(UUID receivingCase,String mst,String evidence){}
    @Transactional
    @PostMapping("/requests/{id}/handover")
    public Object handover(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody Transfer in){
        String uid=role(user,"legal");
        if(in==null)throw CommerceService.bad("Thiếu thông tin bàn giao.");
        String proof=evidence(in.evidence());
        String name=Objects.toString(ops.lookup(uid).get("name"),uid);
        books.transfer(id,new BookEnrollment.Handover(in.receivingCase(),in.mst(),proof,name));
        ops.log(uid,"handover",id.toString(),write(Map.of("receiving",String.valueOf(in.receivingCase()),"mst",String.valueOf(in.mst()),"evidence",proof)));
        return Map.of("state","resolved");
    }

    // Book opening requests that need a check before the unit is created.
    @GetMapping("/book-reviews")
    public Object bookReviews(@RequestAttribute("user") Map<String,Object> user){
        role(user,"legal");
        // Spec R5.3: the lookup kept at submission, a warning when the MST already has books, papers and history.
        return db.queryForList("""
            select r.id,r.mst,r.name,r.mode,r.opened,r.email,r.address,r.created_at,r.status,r.assignee,r.info_request,r.info_reply,
                   r.lookup::text as lookup,r.open_note,r.history::text as history,w.name as workspace_name,w.plan,
                   coalesce(s.name,r.assignee) as assignee_name,o.transfer_code,o.state as order_state,
                   exists(select from public.k_orgs k where replace(k.tax_code,'-','')=replace(r.mst,'-','')) as exists_in_books,
                   (select coalesce(json_agg(json_build_object('id',f.id,'name',f.name,'type',f.content_type,'size',f.size) order by f.created_at),'[]')::text
                      from commerce.unit_request_file rf join commerce.payment_file f on f.id=rf.file_id where rf.request_id=r.id) as files
            from commerce.unit_request r join commerce.workspace w on w.id=r.workspace
            left join commerce.staff s on s.user_id=r.assignee left join commerce.orders o on o.id=r.order_id
            where r.status in ('pending','in_review','need_info') order by r.created_at limit 200
            """);
    }
    /** Open first, check after: books opened at once whose tax code, buyer or registry answer staff still have to check. */
    @GetMapping("/book-reviews/check-later")
    public Object checkLater(@RequestAttribute("user") Map<String,Object> user){
        role(user,"legal");
        return db.queryForList("""
            select r.id,r.mst,r.name,r.mode,r.address,r.email,r.reviewed_at,r.verify_note,r.lookup::text as lookup,w.name as workspace_name,
                   w.plan,o.transfer_code,o.buyer_name as buyer,o.buyer_tax,exists(select from commerce.trial t where t.workspace=r.workspace) as trial
            from commerce.unit_request r join commerce.workspace w on w.id=r.workspace left join commerce.orders o on o.id=r.order_id
            where r.status='approved' and r.verify_note is not null and r.verified_at is null order by r.reviewed_at limit 200
            """);
    }
    public record CheckResult(String result,String note){}
    @Transactional
    @PostMapping("/book-reviews/{id}/checked")
    public Object checked(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody CheckResult in){
        String uid=role(user,"legal");
        String result=in==null?"":Objects.toString(in.result(),"");
        if(!Set.of("ok","problem").contains(result))throw CommerceService.bad("Chọn kết quả đối chiếu.");
        String note=in.note()==null?"":in.note().strip();
        if(note.length()<5 || note.length()>500)throw CommerceService.bad("Ghi đã đối chiếu những gì, từ 5 đến 500 ký tự.");
        var rows=db.queryForList("""
            update commerce.unit_request set verified_at=now(),verified_by=?,verify_result=?
            where id=? and status='approved' and verify_note is not null and verified_at is null returning workspace,name
            """,uid,result+": "+note,id);
        if(rows.isEmpty())throw CommerceService.conflict("Đơn vị này đã được đối chiếu. Tải lại danh sách.");
        if("problem".equals(result))
            db.update("insert into commerce.notice(workspace,event_key,title) values(?,?,?) on conflict do nothing",rows.get(0).get("workspace"),
                "book-check-"+id,"TrustBook cần đối chiếu thêm thông tin đơn vị "+rows.get(0).get("name")+". Nhân viên sẽ liên hệ qua email.");
        ops.log(uid,"book.checked",id.toString(),write(Map.of("result",result,"note",note)));
        return Map.of("checked",true,"result",result);
    }
    /** Standard reasons for not approving a book request, in the order the console offers them. */
    @GetMapping("/book-reviews/reasons")
    public Object declineReasons(@RequestAttribute("user") Map<String,Object> user){
        role(user,"legal");
        var labels=Map.of("inactive","MST không hoạt động","no_authority","Không chứng minh được quyền đại diện",
            "exists","Đơn vị đã có sổ trên TrustBook","mismatch","Thông tin không khớp tra cứu","other","Khác");
        var out=new ArrayList<Map<String,Object>>();
        for(var e:BookEnrollment.DECLINE_REASONS.entrySet())
            out.add(Map.of("code",e.getKey(),"label",labels.get(e.getKey()),"message",e.getValue()));
        return out;
    }
    public record BookDecision(boolean approve,String evidence,String declineCode){}
    @Transactional
    @PostMapping("/book-reviews/{id}")
    public Object decideBook(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody BookDecision in){
        String uid=role(user,"legal");
        if(in==null)throw CommerceService.bad("Thiếu kết quả kiểm tra.");
        String proof=evidence(in.evidence());
        var before=db.queryForList("select status from commerce.unit_request where id=?",id);
        if(before.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if(!Set.of("pending","in_review").contains(String.valueOf(before.get(0).get("status"))))
            throw CommerceService.conflict(("need_info".equals(before.get(0).get("status"))?"Đang chờ khách bổ sung hồ sơ.":"Yêu cầu mở sổ đã được xử lý."));
        String reason=in.approve()?null:Objects.toString(in.declineCode(),"").strip();
        if(!in.approve() && !BookEnrollment.DECLINE_REASONS.containsKey(reason))throw CommerceService.bad("Chọn lý do không duyệt.");
        books.decide(id,new BookEnrollment.Review(in.approve(),proof,reason),uid,Set.of("pending","in_review"));
        ops.log(uid,in.approve()?"book.approve":"book.decline",id.toString(),write(Map.of("evidence",proof,"reason",reason==null?"":reason)));
        return Map.of("status",in.approve()?"approved":"declined");
    }

    @Transactional
    @PostMapping("/book-reviews/{id}/take")
    public Object takeBook(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id){
        String uid=role(user,"legal");
        books.take(id,uid);
        ops.log(uid,"book.take",id.toString(),"{}");
        return Map.of("status","in_review");
    }
    public record InfoRequest(String message){}
    @Transactional
    @PostMapping("/book-reviews/{id}/need-info")
    public Object needInfo(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody InfoRequest in){
        String uid=role(user,"legal");
        books.needInfo(id,uid,in==null?null:in.message());
        ops.log(uid,"book.need_info",id.toString(),write(Map.of("message",in==null?"":Objects.toString(in.message(),""))));
        return Map.of("status","need_info");
    }

    // First manager of a unit: a unit carried over from the older system has nobody who can grant access.
    // An operator gives the manager role to one of the unit's own users, with the evidence of the request.
    private static String unitCode(String mst){
        if(mst==null || !mst.strip().matches("[0-9A-Za-z-]{3,20}"))throw CommerceService.bad("Nhập mã số thuế của đơn vị.");
        return mst.strip();
    }
    @GetMapping("/unit-admins")
    public Object unitAdmins(@RequestAttribute("user") Map<String,Object> user,@RequestParam String mst){
        role(user,"legal");
        String code=unitCode(mst);
        var unit=db.queryForList("select tax_code as mst,k_name as name from public.k_orgs where tax_code=?",code);
        if(unit.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy đơn vị có mã số thuế này.");
        var out=new HashMap<String,Object>(unit.get(0));
        out.put("users",db.queryForList("""
            select u.username,u.fullname,u.email,coalesce(k.tax_code=?,false) as home,a.role
            from public.k_users u left join public.k_orgs k on k.u_id=u.org_u_id
            left join portal_v2.unit_access a on a.user_id=u.u_id and a.mst=?
            where k.tax_code=? or a.user_id is not null order by a.role nulls last,u.username limit 200
            """,code,code,code));
        return out;
    }
    public record UnitAdmin(String mst,String username,String evidence){}
    @Transactional
    @PostMapping("/unit-admins")
    public Object grantUnitAdmin(@RequestAttribute("user") Map<String,Object> user,@RequestBody UnitAdmin in){
        String uid=role(user,"legal");
        if(in==null || in.username()==null || in.username().isBlank())throw CommerceService.bad("Chọn người dùng.");
        String code=unitCode(in.mst()),proof=evidence(in.evidence());
        if(Boolean.TRUE.equals(db.queryForObject("select exists(select from public.k_users where username=? and u_id=?)",Boolean.class,in.username().strip(),uid)))
            throw CommerceService.bad("Không tự cấp quyền quản trị cho chính mình. Nhờ người vận hành khác thực hiện.");
        int count=db.update("""
            insert into portal_v2.unit_access(mst,user_id,role)
            select ?,u.u_id,'manager' from public.k_users u
            where u.username=? and (exists(select from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=?) or exists(select from portal_v2.unit_access a where a.mst=? and a.user_id=u.u_id))
            on conflict(mst,user_id) do update set role='manager'
            """,code,in.username().strip(),code,code);
        if(count!=1)throw CommerceService.bad("Chỉ cấp cho người dùng của đơn vị hoặc người đã có quyền vào đơn vị.");
        db.update("insert into purchase.unit(mst,name) select tax_code,k_name from public.k_orgs where tax_code=? on conflict do nothing",code);
        ops.log(uid,"unit.manager",code,write(Map.of("username",in.username().strip(),"evidence",proof)));
        return Map.of("mst",code,"username",in.username().strip(),"role","manager");
    }

    // Spec P5: the bell of the staff area. Each person sees the notices of their roles and those addressed to them.
    @GetMapping("/notices")
    public Object notices(@RequestAttribute("user") Map<String,Object> user){
        String uid=role(user,ANY);
        @SuppressWarnings("unchecked") var roles=(Set<String>)ops.lookup(uid).get("roles");
        String mine="{"+String.join(",",roles)+"}";
        var items=db.queryForList("""
            select n.id,n.kind,n.ref,n.title,n.link,n.created_at,n.created_at>coalesce(r.read_until,'-infinity') as unread
            from commerce.staff_notice n left join commerce.staff_notice_read r on r.user_id=?
            where (n.user_id is null and n.role=any(?::text[])) or n.user_id=? order by n.created_at desc limit 30
            """,uid,mine,uid);
        long unread=db.queryForObject("""
            select count(*) from commerce.staff_notice n left join commerce.staff_notice_read r on r.user_id=?
            where ((n.user_id is null and n.role=any(?::text[])) or n.user_id=?) and n.created_at>coalesce(r.read_until,'-infinity')
            """,Long.class,uid,mine,uid);
        return Map.of("items",items,"unread",unread);
    }
    @PostMapping("/notices/read")
    public Object readNotices(@RequestAttribute("user") Map<String,Object> user){
        String uid=role(user,ANY);
        db.update("""
            insert into commerce.staff_notice_read(user_id,read_until) values(?,now())
            on conflict(user_id) do update set read_until=excluded.read_until
            """,uid);
        return Map.of("unread",0);
    }

    @GetMapping("/log")
    public Object log(@RequestAttribute("user") Map<String,Object> user){
        role(user,ANY);
        return db.queryForList("""
            select l.id,l.at,l.actor,coalesce(o.name,l.actor) as actor_name,l.action,l.ref,l.detail::text as detail
            from commerce.ops_log l left join commerce.staff o on o.user_id=l.actor order by l.id desc limit 200
            """);
    }
}
