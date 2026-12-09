package org.klkt.klktaccouting.commerce;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/commerce")
public class BookEnrollment {
    private final JdbcTemplate db;
    private final CommerceService service;
    private final String key;
    private final org.klkt.klktaccouting.commerce.mail.MailOutbox outbox;
    private final String opsMail;
    private final TransactionTemplate tx;
    private static final Logger LOG=LoggerFactory.getLogger(BookEnrollment.class);
    /** Spec R5.2: papers sent with a book request. */
    public static final int MAX_FILES=3, MAX_FILE_BYTES=5*1024*1024;
    /** Catalog template copied into a new unit (spec P6). Household books use the cash book and get none. */
    public static final String CATALOG_TEMPLATE="TT99-2026";
    /** Standard reasons for declining a book request (spec P5); "other" needs the operator's note, which the owner sees. */
    public static final Map<String,String> DECLINE_REASONS=new LinkedHashMap<>();
    static{
        DECLINE_REASONS.put("inactive","Mã số thuế không còn hoạt động theo tra cứu của cơ quan thuế.");
        DECLINE_REASONS.put("no_authority","Chưa chứng minh được quyền đại diện cho đơn vị.");
        DECLINE_REASONS.put("exists","Đơn vị đã có sổ trên TrustBook. Nhờ quản trị của sổ đó cấp quyền cho bạn.");
        DECLINE_REASONS.put("mismatch","Tên hoặc địa chỉ đơn vị không khớp với thông tin tra cứu mã số thuế.");
        DECLINE_REASONS.put("other","");
    }
    public BookEnrollment(DataSource source,CommerceService service,@Value("${TRUSTBOOK_ENROLLMENT_KEY:}") String key,
                          org.klkt.klktaccouting.commerce.mail.MailOutbox outbox,@Value("${trustbook.mail.ops:}") String opsMail,
                          PlatformTransactionManager transactions){
        db=new JdbcTemplate(source);this.service=service;this.key=key;this.outbox=outbox;this.opsMail=opsMail;
        tx=new TransactionTemplate(transactions);
    }
    /** Appends one step to the history of a book request (spec R5.3). */
    private void history(UUID id,String actor,String state,String note){
        db.update("""
            update commerce.unit_request set history=history||jsonb_build_object('at',now(),'actor',?::text,'state',?::text,'note',?::text)
            where id=?
            """,actor,state,note==null?"":note,id);
    }
    private void opsInbox(Object requestId,UUID wid){
        if(outbox!=null && opsMail!=null && !opsMail.isBlank())
            outbox.enqueue("ops-book-"+requestId+"-"+System.currentTimeMillis(),"I02",opsMail,Map.of("request",requestId.toString()),3,wid,null);
    }
    /** Copies the catalog template into a unit that has no accounts yet. Returns the number of accounts added. */
    public int seedCatalog(String mst,String actor){
        var added=db.queryForList("""
            select public.sp_seed_unit_catalog(?,?,?) as added
            where exists(select from public.dm_template where code=? and state='published')
            """,Integer.class,mst,CATALOG_TEMPLATE,actor,CATALOG_TEMPLATE);
        return added.isEmpty()||added.get(0)==null?0:added.get(0);
    }
    public record Book(String mst,String name,String mode,LocalDate opened,String email,boolean authorized,Integer draftVersion,String address){}
    public record Draft(int version,String name,String mst,String email,String opened,String mode,String address){}
    private void checkDraftOwner(UUID wid,String uid){
        if(db.queryForList("""
            select 1 from commerce.workspace w join commerce.membership m on m.workspace=w.id
            where w.id=? and m.user_id=? and m.role='owner' and w.ends>now() for update of w
            """,wid,uid).isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    @Transactional
    @GetMapping("/workspaces/{wid}/setup-draft")
    public Object readDraft(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid){
        String uid=user.get("uid").toString();
        checkDraftOwner(wid,uid);
        return db.queryForList("select version,name,mst,email,opened,mode,address from commerce.setup_draft where workspace=? and applicant=?",wid,uid)
            .stream().findFirst().orElse(Map.of("version",0));
    }
    private String partial(String value,int limit){
        if(value!=null && value.length()>limit)throw CommerceService.bad("Trường thiết lập quá dài.");
        return Objects.toString(value,"").strip();
    }
    @Transactional
    @PutMapping("/workspaces/{wid}/setup-draft")
    public Object saveDraft(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@RequestBody Draft d){
        String uid=user.get("uid").toString();
        checkDraftOwner(wid,uid);
        if(d.version()<0 || d.version()!=draftVersion(wid,uid))throw CommerceService.conflict("Nháp đã thay đổi. Tải lại trước khi lưu.");
        db.update("""
            insert into commerce.setup_draft(workspace,applicant,version,name,mst,email,opened,mode,address) values(?,?,?,?,?,?,?,?,?)
            on conflict(workspace,applicant) do update set version=excluded.version,name=excluded.name,mst=excluded.mst,
              email=excluded.email,opened=excluded.opened,mode=excluded.mode,address=excluded.address
            """,wid,uid,d.version()+1,partial(d.name(),150),partial(d.mst(),14),partial(d.email(),200),partial(d.opened(),10),partial(d.mode(),30),partial(d.address(),300));
        return Map.of("version",d.version()+1);
    }
    private int draftVersion(UUID wid,String uid){
        return db.queryForObject("select coalesce(max(version),0) from commerce.setup_draft where workspace=? and applicant=?",Integer.class,wid,uid);
    }
    public record Review(boolean approve,String evidence,String declineCode){
        public Review(boolean approve,String evidence){this(approve,evidence,null);}
    }
    @Transactional
    @PostMapping("/workspaces/{wid}/book-requests")
    public Object apply(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@RequestBody Book input) {
        String uid=user.get("uid").toString();
        var rows=db.queryForList("""
            select w.plan from commerce.workspace w join commerce.membership m on w.id=m.workspace
            where w.id=? and m.user_id=? and m.role='owner' and w.ends>now() for update of w
            """,wid,uid);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String name=CommerceService.field(input.name(),150), email=Registration.email(input.email());
        if(input.mst()==null || !input.mst().matches("[0-9]{10}(-?[0-9]{3})?") || input.opened()==null ||
            input.opened().getYear()<1900 || input.opened().getYear()>2200 || !input.authorized())throw CommerceService.bad("Kiểm tra ngày mở sổ, MST và quyền đại diện.");
        CommerceService.checkMode((String)rows.get(0).get("plan"),input.mode(),input.authorized());
        String mst=input.mst().replace("-","");
        if(mst.length()==13)mst=mst.substring(0,10)+"-"+mst.substring(10);
        UUID id=UUID.randomUUID();
        var result=db.queryForList("""
            insert into commerce.unit_request(id,workspace,applicant,mst,name,mode,opened,email,address) values(?,?,?,?,?,?,?,?,?)
            on conflict(workspace,mst) do update set name=excluded.name,mode=excluded.mode,opened=excluded.opened,email=excluded.email,address=excluded.address,
                status='pending',applicant=excluded.applicant,evidence=null,reviewed_at=null,assignee=null,info_request=null,info_reply=null,
                decline_code=null where commerce.unit_request.status not in ('approved','awaiting_payment')
            returning id,status
            """,id,wid,uid,mst,name,input.mode(),input.opened(),email,partial(input.address(),300));
        if(result.isEmpty())throw CommerceService.conflict("Đơn vị đã được thiết lập.");
        // E12: the owner is told the request arrived. A request sent again after a decline gets its own key.
        db.update("insert into commerce.notice(workspace,event_key,title) values(?,?,?) on conflict do nothing",
            wid,"book-request-"+result.get(0).get("id")+"-"+System.currentTimeMillis(),"Đã nhận yêu cầu mở sổ cho "+name);
        if(input.draftVersion()!=null){
            if(draftVersion(wid,uid)!=input.draftVersion())throw CommerceService.conflict("Nháp đã thay đổi. Tải lại trước khi gửi.");
            db.update("delete from commerce.setup_draft where workspace=? and applicant=?",wid,uid);
        }
        history((UUID)result.get(0).get("id"),uid,"pending","");
        // I02: the operations inbox learns about the request at once; the bell of the console gets it from a trigger.
        opsInbox(result.get(0).get("id"),wid);
        return result.get(0);
    }
    @Transactional
    @PostMapping(value="/book-reviews/{id}",params="action=confirm-recovery")
    public void confirmRecovery(@PathVariable UUID id,@RequestHeader(value="X-Enrollment-Key",defaultValue="") String supplied,
                                @RequestBody Review input){
        authorize(supplied);
        recover(id,input,"retention-operator");
    }
    // G12: shared by the keyed adapter and the operations console.
    @Transactional
    public void recover(UUID id,Review input,String actor){
        String proof=CommerceService.field(input.evidence(),300);
        if(!input.approve())throw CommerceService.bad("Cần xác nhận kết quả kiểm tra khôi phục.");
        if(db.update("""
            update commerce.service_request set state='resolved',handler=?,history=history||jsonb_build_object(
            'at',now(),'actor',?::text,'state','resolved','note',?::text) where id=? and kind='retention' and state<>'resolved'
            """,actor,actor,proof,id)!=1)throw CommerceService.conflict("Kiểm tra yêu cầu lưu trữ.");
    }
    public record Handover(UUID receivingCase,String mst,String evidence,String operator){}
    @Transactional
    @PostMapping(value="/book-reviews/{id}",params="action=handover")
    public void handover(@PathVariable UUID id,@RequestHeader(value="X-Enrollment-Key",defaultValue="") String supplied,
                         @RequestBody Handover input){
        authorize(supplied);
        transfer(id,input);
    }
    @Transactional
    public void transfer(UUID id,Handover input){
        String proof=CommerceService.field(input.evidence(),300),operator=CommerceService.field(input.operator(),120);
        if(input.receivingCase()==null || id.equals(input.receivingCase()) || input.mst()==null)
            throw CommerceService.bad("Cần hai yêu cầu bàn giao và MST.");
        var cases=db.queryForList("""
            select r.id,r.workspace,r.state,r.description,r.applicant,w.plan,w.ends>now() active,w.unit_limit
            from commerce.service_request r join commerce.workspace w on w.id=r.workspace
            join commerce.membership m on m.workspace=r.workspace and m.user_id=r.applicant and m.role='owner'
            where r.id in (?,?) and r.kind='handover' order by w.id,r.id for update of w,r
            """,id,input.receivingCase());
        if(cases.size()!=2)throw CommerceService.bad("Cần yêu cầu của chủ hai không gian.");
        var origin=cases.stream().filter(r->id.equals(r.get("id"))).findFirst().orElseThrow();
        var dest=cases.stream().filter(r->!id.equals(r.get("id"))).findFirst().orElseThrow();
        var existing=db.queryForList("select target_case,mst from commerce.handover where source_case=?",id);
        if(!existing.isEmpty()){
            if(Objects.equals(existing.get(0).get("target_case"),input.receivingCase()) && Objects.equals(existing.get(0).get("mst"),input.mst()))return;
            throw CommerceService.conflict("Yêu cầu đã bàn giao sổ khác.");
        }
        if(!"Partner".equals(origin.get("plan")) || "Partner".equals(dest.get("plan")) ||
            Objects.equals(origin.get("applicant"),dest.get("applicant")) || !Boolean.TRUE.equals(dest.get("active")) ||
            cases.stream().anyMatch(r->"resolved".equals(r.get("state")) || !Arrays.asList(r.get("description").toString().split("[^0-9-]+")).contains(input.mst())))
            throw CommerceService.bad("Kiểm tra chủ cũ, chủ mới, MST trong cả hai yêu cầu và gói còn hiệu lực.");
        Object from=origin.get("workspace"),to=dest.get("workspace"),owner=dest.get("applicant");
        var units=db.queryForList("select mode from commerce.unit where workspace=? and mst=? for update",from,input.mst());
        if(units.isEmpty())throw CommerceService.conflict("Sổ đã chuyển hoặc chưa được đại lý quản lý.");
        CommerceService.checkMode((String)dest.get("plan"),(String)units.get(0).get("mode"),true);
        if(db.queryForObject("select count(*) from commerce.unit where workspace=?",Long.class,to)>=((Number)dest.get("unit_limit")).longValue())
            throw CommerceService.conflict("Gói tiếp nhận đã đủ số đơn vị.");
        if(Boolean.TRUE.equals(db.queryForObject("""
            select exists(select from public.k_orgs k join public.k_users u on u.org_u_id=k.u_id
              join commerce.membership m on m.user_id=u.u_id where k.tax_code=? and m.workspace=? and u.u_id<>?)
            """,Boolean.class,input.mst(),from,owner)))
            throw CommerceService.conflict("Cần rà soát tài khoản đại lý có đơn vị gốc là sổ bàn giao.");
        db.update("update commerce.invitation set expires=now() where mst=? and accepted_at is null",input.mst());
        db.update("update portal_v2.invoice_connection set revoked=true where mst=?",input.mst());
        db.update("update portal_v2.report_share set revoked=true where mst=?",input.mst());
        db.update("delete from portal_v2.unit_access where mst=? and user_id<>?",input.mst(),owner);
        db.update("delete from purchase.member where mst=? and uid<>?",input.mst(),owner);
        db.update("insert into portal_v2.unit_access(mst,user_id,role) values(?,?,'manager') on conflict(mst,user_id) do update set role='manager'",input.mst(),owner);
        db.update("insert into purchase.member(uid,mst) select ?,mst from purchase.unit where mst=? on conflict do nothing",owner,input.mst());
        db.update("update commerce.unit set workspace=?,structure=null,parent_mst=null where mst=?",to,input.mst());
        db.update("insert into commerce.handover(source_case,target_case,mst,operator,evidence) values(?,?,?,?,?)",id,input.receivingCase(),input.mst(),operator,proof);
        db.update("""
            update commerce.service_request set state='resolved',handler=?,history=history||jsonb_build_object(
              'at',now(),'actor',?::text,'state','resolved','note',?::text) where id in (?,?)
            """,operator,operator,proof,id,input.receivingCase());
    }
    private void authorize(String supplied) {
        if(key.length()<32 || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    @Transactional
    @PostMapping("/book-reviews/{id}")
    public void review(@PathVariable UUID id,@RequestHeader(value="X-Enrollment-Key",defaultValue="") String supplied,@RequestBody Review input){
        authorize(supplied);
        decide(id,input);
    }
    @Transactional
    public void decide(UUID id,Review input){decide(id,input,"enrollment-key",Set.of("pending","in_review"));}
    /** Spec P5: a request is decided while pending or in review; P3 approves straight from awaiting_payment after payment. */
    @Transactional
    public void decide(UUID id,Review input,String actor,Set<String> from){
        String evidence=CommerceService.field(input.evidence(),300);
        var rows=db.queryForList("select * from commerce.unit_request where id=? for update",id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var r=rows.get(0);
        if(!from.contains(String.valueOf(r.get("status"))))return;
        if(input.approve()){
            String mst=(String)r.get("mst"),applicant=(String)r.get("applicant");
            LocalDate day=((java.sql.Date)r.get("opened")).toLocalDate();
            if(!db.queryForList("select 1 from public.k_orgs where replace(tax_code,'-','')=replace(?,'-','')",mst).isEmpty())
                throw CommerceService.conflict("Đơn vị đã có hồ sơ. Dùng quy trình cấp quyền vào sổ hiện hữu.");
            if(db.update("insert into public.k_orgs(tax_code,k_name,email,address) values(?,?,?,?) on conflict do nothing",mst,r.get("name"),r.get("email"),r.get("address"))!=1)
                throw CommerceService.conflict("Đơn vị đang được thiết lập.");
            db.update("insert into public.tbldmnamtaichinh(mst,namtc,ten_namtc,trang_thai) values(?,?,?,1)",mst,day.getYear(),"Năm "+day.getYear());
            db.update("insert into portal_v2.unit_access(mst,user_id,role) values(?,?,'manager')",mst,applicant);
            service.setup((UUID)r.get("workspace"),applicant,new CommerceService.Setup(mst,day,(String)r.get("mode"),true,null,null));
            db.update("insert into portal_v2.unit_profile(mst,mode) values(?,?)",mst,r.get("mode"));
            if(!"household".equals(r.get("mode")))seedCatalog(mst,"book-approval");
        }
        String decline=null;
        if(!input.approve() && input.declineCode()!=null && !input.declineCode().isBlank()){
            decline=input.declineCode().strip();
            if(!DECLINE_REASONS.containsKey(decline))throw CommerceService.bad("Chọn lý do không duyệt.");
        }
        db.update("update commerce.unit_request set status=?,reviewed_at=now(),evidence=?,decline_code=? where id=?",
            input.approve()?"approved":"declined",evidence,decline,id);
        history(id,actor,input.approve()?"approved":"declined",decline==null?"":decline);
        // E13: the owner learns the result.
        db.update("insert into commerce.notice(workspace,event_key,title) values(?,?,?) on conflict do nothing",r.get("workspace"),
            (input.approve()?"book-approved-":"book-declined-")+id+"-"+System.currentTimeMillis(),
            (input.approve()?"Sổ kế toán đã sẵn sàng: ":"Yêu cầu mở sổ chưa được duyệt: ")+r.get("name"));
    }

    // ---- Spec P5: the legal queue and the customer's answers ----

    /** pending to in_review: one staff member takes the request. */
    @Transactional
    public void take(UUID id,String actor){
        if(db.update("update commerce.unit_request set status='in_review',assignee=? where id=? and status='pending'",actor,id)!=1)
            throw CommerceService.conflict("Yêu cầu không còn chờ nhận xử lý. Tải lại danh sách.");
        history(id,actor,"in_review","");
    }
    /** pending or in_review to need_info: the customer gets E19 with what is missing. */
    @Transactional
    public void needInfo(UUID id,String actor,String message){
        String text=Objects.toString(message,"").strip();
        if(text.length()<10 || text.length()>1000)throw CommerceService.bad("Ghi rõ khách cần bổ sung gì, từ 10 đến 1000 ký tự.");
        var rows=db.queryForList("""
            update commerce.unit_request set status='need_info',info_request=?,info_reply=null,assignee=coalesce(assignee,?)
            where id=? and status in ('pending','in_review') returning workspace,name
            """,text,actor,id);
        if(rows.isEmpty())throw CommerceService.conflict("Yêu cầu không còn ở trạng thái xử lý. Tải lại danh sách.");
        history(id,actor,"need_info",text);
        db.update("insert into commerce.notice(workspace,event_key,title) values(?,?,?) on conflict do nothing",
            rows.get(0).get("workspace"),"book-info-"+id+"-"+System.currentTimeMillis(),"Cần bổ sung hồ sơ mở sổ: "+rows.get(0).get("name"));
    }
    private void requireOwner(UUID wid,UUID id,String uid){
        if(db.queryForList("""
            select 1 from commerce.unit_request r join commerce.membership m on m.workspace=r.workspace and m.user_id=? and m.role='owner'
            where r.id=? and r.workspace=?
            """,uid,id,wid).isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    public record Reply(String message){}
    @Transactional
    @PostMapping("/workspaces/{wid}/book-requests/{id}/reply")
    public Object reply(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable UUID id,@RequestBody Reply input){
        String uid=user.get("uid").toString();
        requireOwner(wid,id,uid);
        String text=input==null?"":Objects.toString(input.message(),"").strip();
        if(text.length()<5 || text.length()>2000)throw CommerceService.bad("Trả lời từ 5 đến 2000 ký tự.");
        var rows=db.queryForList("""
            update commerce.unit_request set status='in_review',info_reply=? where id=? and status='need_info' returning assignee,name,mst
            """,text,id);
        if(rows.isEmpty())throw CommerceService.conflict("Yêu cầu không còn chờ bổ sung. Tải lại trang.");
        history(id,uid,"in_review",text);
        var r=rows.get(0);
        // Spec P5: the bell of the person handling it rings; without one, the legal role sees it.
        db.update("""
            insert into commerce.staff_notice(role,kind,ref,title,link,user_id) values('legal','book-reply',?,?,'/noi-bo?tab=books',?)
            on conflict(kind,ref) do update set title=excluded.title,user_id=excluded.user_id,created_at=now()
            """,id.toString(),"Khách đã bổ sung hồ sơ: "+r.get("name")+" (MST "+r.get("mst")+")",r.get("assignee"));
        return Map.of("status","in_review");
    }
    @Transactional
    @PostMapping(value="/workspaces/{wid}/book-requests/{id}/files",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Object attach(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable UUID id,
                         @RequestParam("file") MultipartFile file){
        String uid=user.get("uid").toString();
        requireOwner(wid,id,uid);
        var rows=db.queryForList("select status from commerce.unit_request where id=? for update",id);
        if(rows.isEmpty() || !Set.of("awaiting_payment","pending","in_review","need_info").contains(String.valueOf(rows.get(0).get("status"))))
            throw CommerceService.conflict("Yêu cầu đã có kết quả, không nhận thêm giấy tờ.");
        long count=db.queryForObject("select count(*) from commerce.unit_request_file where request_id=?",Long.class,id);
        if(count>=MAX_FILES)throw CommerceService.conflict("Mỗi yêu cầu nhận tối đa "+MAX_FILES+" tệp.");
        UUID fid=PaymentFiles.store(db,file,uid,"customer",wid,MAX_FILE_BYTES);
        db.update("insert into commerce.unit_request_file(request_id,file_id) values(?,?)",id,fid);
        history(id,uid,"file",PaymentFiles.cleanName(file.getOriginalFilename()));
        return Map.of("id",fid);
    }

    // ---- Spec P3: a book request placed with an order ----

    /**
     * After the order of a short signup is paid and active: open the books when "open now" is set (R3.3),
     * otherwise the request joins the legal queue. A failed opening also leaves it in the queue.
     */
    public void afterPayment(UUID order){
        var rows=db.queryForList("""
            select r.id,r.open_now,r.workspace,o.transfer_code from commerce.unit_request r join commerce.orders o on o.id=r.order_id
            where r.order_id=? and r.status='awaiting_payment' and o.state='paid' and o.period_start is not null
            """,order);
        if(rows.isEmpty())return;
        var r=rows.get(0);
        settle((UUID)r.get("id"),(UUID)r.get("workspace"),Boolean.TRUE.equals(r.get("open_now")),"payment:"+r.get("transfer_code"),"payment");
    }
    /** Spec R3.8: a trial opens its book at once under the same rules as a paid signup, or joins the legal queue. */
    public void afterTrial(UUID requestId){
        var rows=db.queryForList("select id,open_now,workspace,mst from commerce.unit_request where id=? and status='awaiting_payment'",requestId);
        if(rows.isEmpty())return;
        var r=rows.get(0);
        settle(requestId,(UUID)r.get("workspace"),Boolean.TRUE.equals(r.get("open_now")),"trial:"+r.get("mst"),"trial");
    }
    private void settle(UUID id,UUID wid,boolean openNow,String evidence,String actor){
        if(openNow){
            try{
                tx.executeWithoutResult(s->decide(id,new Review(true,evidence),actor,Set.of("awaiting_payment")));
                if(!"awaiting_payment".equals(db.queryForObject("select status from commerce.unit_request where id=?",String.class,id)))return;
            }catch(RuntimeException error){
                LOG.warn("Book request {} could not open at once ({})",id,error.getClass().getSimpleName());
                db.update("update commerce.unit_request set open_note=? where id=?","Mở sổ tự động không thành công: "+
                    Objects.toString(error.getMessage(),error.getClass().getSimpleName()),id);
            }
        }
        tx.executeWithoutResult(s->{
            if(db.update("update commerce.unit_request set status='pending' where id=? and status='awaiting_payment'",id)!=1)return;
            history(id,actor,"pending","");
            db.update("insert into commerce.notice(workspace,event_key,title) values(?,?,?) on conflict do nothing",
                wid,"book-request-"+id+"-"+System.currentTimeMillis(),"Đã nhận yêu cầu mở sổ");
            opsInbox(id,wid);
        });
    }
}
