package org.klkt.klktaccouting.commerce;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class CommerceService {
    private final JdbcTemplate db;
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Pattern CODE = Pattern.compile("(?<![\\p{L}\\p{N}])TB[0-9]{6}(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE);
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final int orderHours;

    public CommerceService(DataSource source, @Value("${trustbook.order-hours:72}") int orderHours) {
        db = new JdbcTemplate(source);
        this.orderHours = orderHours;
    }

    static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
    static String field(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) throw bad("Kiểm tra trường bắt buộc.");
        return value.strip();
    }
    static long number(Map<String,Object> row, String key) { return ((Number)row.get(key)).longValue(); }

    public List<Map<String,Object>> catalog() {
        return db.queryForList("""
            select plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,effective_from,effective_to
            from commerce.offer where enabled and effective_from<=now() and (effective_to is null or effective_to>now())
            order by monthly,plan
            """);
    }
    public List<Map<String,Object>> spaces(String uid) {
        return db.queryForList("""
            select w.*,m.role,
              exists(select from commerce.trial t where t.workspace=w.id and w.ends<=t.ends) as trial
            from commerce.workspace w join commerce.membership m on w.id=m.workspace
            where m.user_id=? order by w.name,w.id
            """,uid);
    }
    @Transactional
    public UUID createSpace(String uid,String name) {
        UUID id=UUID.randomUUID();
        db.update("insert into commerce.workspace(id,name) values(?,?)",id,field(name,150));
        db.update("insert into commerce.membership values(?,?,'owner')",id,uid);
        return id;
    }
    Map<String,Object> space(UUID id,String uid,boolean write) {
        var rows=db.queryForList("""
            select w.*,m.role from commerce.workspace w join commerce.membership m on w.id=m.workspace
            where w.id=? and m.user_id=?
            """ + (write?" for update of w,m":""),id,uid);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        String role=(String)rows.get(0).get("role");
        if (!(write?Set.of("owner","billing"):Set.of("owner","billing","viewer")).contains(role))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return rows.get(0);
    }
    public record Checkout(UUID requestId,String plan,int months,String version,String termsVersion,boolean consent,
                           String buyer,String taxCode,String address,String email,long total,String buyerKind,String phone) {}
    static final Set<String> BUYER_KINDS=Set.of("company","household","person");
    /** R2.2: buyer kind is required; companies and households need an MST to receive a VAT invoice. */
    static void buyerRules(String kind,String taxCode){
        if(kind==null || !BUYER_KINDS.contains(kind)) throw bad("Chọn loại bên mua: doanh nghiệp, hộ kinh doanh hoặc cá nhân.");
        if(!"person".equals(kind) && (taxCode==null || taxCode.isBlank())) throw bad("Doanh nghiệp và hộ kinh doanh cần MST để xuất hóa đơn.");
    }
    public record Quote(long discount,long tax,long total) {}
    static Quote quote(long monthly,int months,int taxBps) {
        int pct=switch(months){case 1 -> 0;case 6 -> 5;case 12 -> 10;default -> throw bad("Chu kỳ không hợp lệ.");};
        long base=monthly*months, discount=(base*pct+50)/100, net=base-discount;
        long tax=(net*taxBps+5000)/10000;
        return new Quote(discount,tax,net+tax);
    }
    @Transactional
    public Map<String,Object> place(UUID wid,String uid,Checkout in) {
        var w=space(wid,uid,true);
        if (in==null || in.requestId()==null || !in.consent()) throw bad("Cần chấp thuận hợp đồng.");
        var existing=db.queryForList("select * from commerce.orders where id=? and workspace=? and created_by=?",in.requestId(),wid,uid);
        if (!existing.isEmpty()) {
            var prior=existing.get(0);
            if(!Objects.equals(prior.get("plan"),in.plan()) || number(prior,"months")!=in.months()
                || number(prior,"total")!=in.total() || !Objects.equals(prior.get("buyer_name"),field(in.buyer(),150))
                || !Objects.equals(prior.get("buyer_tax"),Objects.toString(in.taxCode(),"").strip())
                || !Objects.equals(prior.get("address"),field(in.address(),300)) || !Objects.equals(prior.get("email"),field(in.email(),200))
                || !Objects.equals(prior.get("offer_version"),in.version()) || !Objects.equals(prior.get("terms_version"),in.termsVersion())
                || !Objects.equals(prior.get("buyer_kind"),in.buyerKind()) || !Objects.equals(prior.get("phone"),Registration.phone(in.phone(),true)))
                throw conflict("Mã yêu cầu đã được dùng cho đơn khác.");
            return prior;
        }
        checkRecovery(wid);
        if (w.get("plan")!=null && !w.get("plan").equals(in.plan())) throw conflict("Đổi gói cần báo giá riêng.");
        String buyer=field(in.buyer(),150),address=field(in.address(),300),email=field(in.email(),200);
        String taxCode=Objects.toString(in.taxCode(),"").strip();
        buyerRules(in.buyerKind(),taxCode);
        String phone=Registration.phone(in.phone(),true);
        if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") || !taxCode.isEmpty() && !taxCode.matches("\\d{10}(-?\\d{3})?"))
            throw bad("Kiểm tra MST và email hóa đơn.");
        // G01: only the version effective right now accepts orders; a stale version answers "price list changed".
        var offers=db.queryForList("""
            select * from commerce.offer where enabled and plan=? and version=? and terms_version=?
              and effective_from<=now() and (effective_to is null or effective_to>now()) for share
            """,in.plan(),in.version(),in.termsVersion());
        if (offers.isEmpty()) throw conflict("Bảng giá hoặc hợp đồng đã thay đổi.");
        var o=offers.get(0);
        var q=quote(number(o,"monthly"),in.months(),(int)number(o,"tax_bps"));
        if (q.total()!=in.total()) throw conflict("Vui lòng xác nhận lại tổng tiền.");
        expire(wid);
        if (!db.queryForList("select id from commerce.orders where workspace=? and (state in ('pending','confirming') or (state='paid' and period_start is null))",wid).isEmpty())
            throw conflict("Không gian đã có đơn chờ thanh toán.");
        for(int attempt=0;attempt<20;attempt++){
            String code="TB"+String.format(Locale.ROOT,"%06d",RANDOM.nextInt(1000000));
            var placed=db.queryForList("""
                insert into commerce.orders(id,workspace,created_by,buyer_name,buyer_tax,address,email,plan,months,
                offer_version,terms_version,terms,monthly,discount,tax_label,tax,total,units,seats,bank_name,bank_account,beneficiary,transfer_code,kind,
                buyer_kind,phone)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) on conflict(transfer_code) do nothing returning *
                """,in.requestId(),wid,uid,buyer,taxCode,address,email,in.plan(),in.months(),in.version(),in.termsVersion(),
                o.get("terms"),o.get("monthly"),q.discount(),o.get("tax_label"),q.tax(),q.total(),o.get("units"),o.get("seats"),
                o.get("bank_name"),o.get("bank_account"),o.get("beneficiary"),code,w.get("plan")==null?"new":"renew",in.buyerKind(),phone);
            if (!placed.isEmpty()) {
                stamp(in.requestId());
                db.update("""
                    insert into commerce.billing_profile(workspace,buyer_kind,buyer_name,buyer_tax,address,email,phone) values(?,?,?,?,?,?,?)
                    on conflict(workspace) do update set buyer_kind=excluded.buyer_kind,buyer_name=excluded.buyer_name,buyer_tax=excluded.buyer_tax,
                      address=excluded.address,email=excluded.email,phone=excluded.phone,updated_at=now()
                    """,wid,in.buyerKind(),buyer,taxCode,address,email,phone);
                db.update("""
                    update commerce.orders n set replaces=(select p.id from commerce.orders p where p.workspace=n.workspace
                      and p.state in ('cancelled','expired') and p.accepted_at<n.accepted_at and not exists(
                        select 1 from commerce.orders later where later.workspace=p.workspace and later.accepted_at>p.accepted_at and later.accepted_at<n.accepted_at)
                      order by p.accepted_at desc limit 1) where n.id=?
                    """,in.requestId());
                notice(wid,in.requestId(),"order","Đơn hàng đã tạo");
                return db.queryForMap("select * from commerce.orders where id=?",in.requestId());
            }
        }
        throw conflict("Chưa cấp được mã chuyển khoản. Vui lòng thử lại.");
    }
    /**
     * R2.3, R2.6: the payment window starts now and the order copies the active receiving account.
     * Without an approved account the bank details of the price list stay on the order.
     */
    void stamp(UUID order){
        db.update("update commerce.orders set expires=now()+(? * interval '1 hour') where id=?",orderHours,order);
        db.update("""
            update commerce.orders o set bank_account_id=b.id,bank_bin=b.bin,bank_name=b.bank_name,bank_account=b.account_no,beneficiary=b.holder
            from commerce.bank_account b where b.state='active' and o.id=?
            """,order);
    }
    int orderHours(){return orderHours;}
    /**
     * Orders still waiting past their deadline expire; the buyer gets E07. Orders with a transfer report never expire (Q1),
     * nor orders that received part of the money, which would otherwise hold it without a refund case.
     */
    private void expire(UUID wid) {
        db.update("""
            with gone as (update commerce.orders set state='expired' where workspace=? and state='pending' and allocated=0 and expires<=now() returning id,workspace)
            insert into commerce.notice(workspace,event_key,title,order_id) select workspace,'expired-'||id,'Đơn đã hết hạn thanh toán',id from gone
            on conflict do nothing
            """,wid);
    }
    @Transactional
    public Map<String,Object> billing(UUID wid,String uid) {
        var member=db.queryForList("select role from commerce.membership where workspace=? and user_id=?",wid,uid);
        if(member.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var units=db.queryForList("""
            select u.mst,u.name,u.opened,u.mode,u.structure,u.parent_mst,u.read_only,
                (select count(*) from purchase.receipt d where d.mst=u.mst and d.status='POSTED') as posted
            from commerce.unit u join portal_v2.unit_access a on a.mst=u.mst
            where u.workspace=? and a.user_id=? order by u.name
            """,wid,uid);
        if("member".equals(member.get(0).get("role")))return Map.of("units",units,"payments",List.of(),"orders",List.of());
        expire(wid);
        var out=new HashMap<String,Object>(Map.of("orders",db.queryForList("""
            select o.*,i.state as invoice_state,i.reference as invoice_reference,i.lookup_url,i.issued_at from commerce.orders o
            left join commerce.invoice_request i on i.order_id=o.id where o.workspace=? order by o.accepted_at desc
            """,wid),"payments",db.queryForList("""
            select r.reference,r.source,r.amount,r.allocated,r.memo,r.source_at,r.received_at,r.order_id,r.state,r.reason,o.transfer_code
            from commerce.receipt r join commerce.orders o on o.id=r.order_id where o.workspace=? order by r.received_at desc
            """,wid),"usage",usage(wid),"units",units,"requests",db.queryForList("""
                select r.id,r.mst,r.name,r.address,r.opened,r.mode,r.status,r.info_request,r.info_reply,r.decline_code,r.created_at,r.reviewed_at,
                       o.transfer_code,
                       (select coalesce(json_agg(json_build_object('id',f.id,'name',f.name,'type',f.content_type,'size',f.size) order by f.created_at),'[]')::text
                          from commerce.unit_request_file rf join commerce.payment_file f on f.id=rf.file_id where rf.request_id=r.id) as files
                from commerce.unit_request r left join commerce.orders o on o.id=r.order_id
                where r.workspace=? and r.applicant=? order by r.name
                """,wid,uid),
            "amendments",db.queryForList("""
                select a.case_id,a.order_id,a.reference,a.lookup_url,a.issued_at from commerce.invoice_amendment a
                join commerce.orders o on o.id=a.order_id where o.workspace=? order by a.issued_at
                """,wid),
            "cases",db.queryForList("select id,order_id,description,state,handler,created_at,history::text as timeline from commerce.service_request where workspace=? order by created_at desc",wid),
            "quotes",quotes(wid),
            "notices",db.queryForList("""
                select n.title,n.created_at,n.order_id from commerce.notice n join commerce.workspace w on w.id=n.workspace
                where w.id=? and (n.expected_end is null or n.expected_end=w.ends) order by n.created_at desc limit 40
                """,wid)));
        out.put("profile",profile(wid));
        out.put("readUntil",db.queryForList("select read_until from commerce.notice_read where workspace=? and user_id=?",wid,uid)
            .stream().findFirst().map(r->r.get("read_until")).orElse(null));
        out.put("claims",db.queryForList("""
                select c.id,c.order_id,c.amount,c.paid_at,c.bank,c.file_id,c.state,c.reject_code,c.reject_message,c.created_at
                from commerce.payment_claim c join commerce.orders o on o.id=c.order_id where o.workspace=? order by c.created_at desc
                """,wid));
        out.put("mails",db.queryForList("""
                select m.order_id,m.template,m.recipient,m.state,m.sent_at,m.created_at from commerce.mail_outbox m
                where m.workspace=? and m.order_id is not null and m.state in ('sent','queued') order by m.id
                """,wid));
        return out;
    }
    @Transactional
    public Map<String,Object> markRead(UUID wid,String uid){
        space(wid,uid,false);
        db.update("""
            insert into commerce.notice_read(workspace,user_id,read_until) values(?,?,now())
            on conflict(workspace,user_id) do update set read_until=excluded.read_until
            """,wid,uid);
        return Map.of("unread",0);
    }
    Map<String,Object> profile(UUID wid){
        var rows=db.queryForList("select buyer_kind,buyer_name,buyer_tax,address,email,phone from commerce.billing_profile where workspace=?",wid);
        return rows.isEmpty()?null:rows.get(0);
    }
    @Transactional
    public void cancel(UUID wid,String uid,UUID order) {
        space(wid,uid,true); expire(wid);
        if(db.update("update commerce.orders set state='cancelled' where workspace=? and id=? and state='pending' and allocated=0",wid,order)!=1)
            throw conflict("Chỉ hủy được đơn chờ chưa nhận tiền.");
    }

    public record Setup(String mst, LocalDate opened,String mode,boolean authorized,String structure,String parent) {}
    @Transactional
    public void setup(UUID wid,String uid,Setup input) {
        var w=space(wid,uid,true);
        if (!"owner".equals(w.get("role"))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var end=(Timestamp)w.get("ends");
        if(end==null || !end.toInstant().isAfter(Instant.now())) throw conflict("Gói chưa sẵn sàng hoặc đã hết hạn.");
        if(input.opened()==null || input.mst()==null || input.mode()==null) throw bad("Thiếu thông tin sổ.");
        String plan=(String)w.get("plan");
        checkMode(plan,input.mode(),input.authorized());
        String structure=null,parent=null;
        if("Pro".equals(plan)){
            structure=Objects.toString(input.structure(),"company");
            if(!Set.of("company","group","subsidiary","branch").contains(structure))throw bad("Kiểm tra cấp tổ chức.");
            if(Set.of("subsidiary","branch").contains(structure)){
                parent=input.parent();
                if(db.queryForList("select 1 from commerce.unit where workspace=? and mst=? and structure in ('company','group','subsidiary')",wid,parent).isEmpty())
                    throw bad("Chọn đơn vị cấp trên trong cùng không gian.");
            }
        }
        // The commercial role cannot grant access to books. Link only an independently managed unit.
        var books=db.queryForList("""
            select k.k_name from public.k_orgs k join portal_v2.unit_access a on a.mst=k.tax_code
            join public.tbldmnamtaichinh y on y.mst=k.tax_code and y.namtc=?
            where a.user_id=? and a.role='manager' and k.tax_code=?
            """,input.opened().getYear(),uid,input.mst());
        if(books.isEmpty()) throw bad("Chọn đơn vị đang quản trị và năm tài chính đã mở.");
        if(db.queryForObject("select count(*) from commerce.unit where workspace=?",Long.class,wid)>=number(w,"unit_limit"))
            throw conflict("Đã đạt hạn mức đơn vị.");
        if(db.update("insert into commerce.unit(mst,workspace,opened,mode,name,structure,parent_mst) values(?,?,?,?,?,?,?) on conflict do nothing",
                input.mst(),wid,input.opened(),input.mode(),books.get(0).get("k_name"),structure,parent)==0)
            throw conflict("Đơn vị đã được gắn dịch vụ.");
        if(!"household".equals(input.mode())) {
            db.update("insert into purchase.unit(mst,name) values(?,?) on conflict do nothing",input.mst(),books.get(0).get("k_name"));
            db.update("insert into purchase.member(uid,mst,reviewer) values(?,?,false) on conflict do nothing",uid,input.mst());
            db.update("insert into purchase.period(mst,month) values(?,?) on conflict do nothing",input.mst(),input.opened().withDayOfMonth(1));
        }
    }

    static void checkMode(String plan,String mode,boolean authorized){
        Set<String> modes=switch(plan){
            case "Mini" -> Set.of("household"); case "Basic" -> Set.of("sme");
            case "Pro" -> Set.of("enterprise"); default -> Set.of("household","sme","enterprise");
        };
        if(mode==null || !modes.contains(mode) || ("Partner".equals(plan) && !authorized))
            throw bad("Kiểm tra loại đơn vị và quyền phục vụ.");
    }

    public record Receipt(String source,String reference,long amount,String memo,Instant sourceAt) {}
    @Transactional
    public String receive(Receipt in) {
        if (in==null || in.sourceAt()==null || in.amount()<=0) throw bad("Giao dịch thiếu ngày hoặc số tiền.");
        String source=field(in.source(),80),ref=field(in.reference(),160);
        String memo=Objects.toString(in.memo(),"");
        if(memo.length()>1000) throw bad("Nội dung giao dịch quá dài.");
        Timestamp at=Timestamp.from(in.sourceAt());
        int inserted=db.update("""
            insert into commerce.receipt(source,reference,amount,memo,source_at) values(?,?,?,?,?)
            on conflict(source,reference) do nothing
            """,source,ref,in.amount(),memo,at);
        if(inserted==0) {
            var old=db.queryForMap("select * from commerce.receipt where source=? and reference=?",source,ref);
            if(number(old,"amount")!=in.amount() || !memo.equals(old.get("memo")) || !((Timestamp)old.get("source_at")).toInstant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).equals(in.sourceAt().truncatedTo(java.time.temporal.ChronoUnit.MILLIS)))
                throw conflict("Tham chiếu đã có với nội dung khác.");
            return (String)old.get("state");
        }
        var codes=CODE.matcher(memo);
        String code=codes.find()?codes.group().toUpperCase(Locale.ROOT):null;
        if(code==null || codes.find()) return review(source,ref,null,"Mã chuyển khoản thiếu hoặc không duy nhất");
        var linked=db.queryForList("select id,workspace from commerce.orders where transfer_code=?",code);
        if(linked.isEmpty()) return review(source,ref,null,"Mã không có đơn");
        UUID wid=(UUID)linked.get(0).get("workspace"),id=(UUID)linked.get(0).get("id");
        db.queryForMap("select id from commerce.workspace where id=? for update",wid);
        expire(wid);
        var o=db.queryForMap("select * from commerce.orders where id=? for update",id);
        long left=number(o,"total")-number(o,"allocated");
        if(!Set.of("pending","confirming").contains(String.valueOf(o.get("state"))) || in.amount()>left)
            return review(source,ref,id,"Đơn đã đóng hoặc số tiền vượt số còn phải thu");
        settle(wid,id,source,ref,in.amount(),left);
        return "allocated";
    }
    // G12: an operator applies a receipt held for reconciliation to an order, after a second person approved it.
    @Transactional
    public void allocateHeld(String source,String ref,UUID id){
        var rows=db.queryForList("select amount,state from commerce.receipt where source=? and reference=? for update",source,ref);
        if(rows.isEmpty() || !"review".equals(rows.get(0).get("state")))throw conflict("Giao dịch không còn ở hàng chờ đối soát.");
        long amount=number(rows.get(0),"amount");
        var linked=db.queryForList("select workspace from commerce.orders where id=?",id);
        if(linked.isEmpty())throw bad("Không tìm thấy đơn.");
        UUID wid=(UUID)linked.get(0).get("workspace");
        db.queryForMap("select id from commerce.workspace where id=? for update",wid);
        expire(wid);
        var o=db.queryForMap("select * from commerce.orders where id=? for update",id);
        long left=number(o,"total")-number(o,"allocated");
        if(!Set.of("pending","confirming").contains(String.valueOf(o.get("state"))))throw conflict("Đơn không còn chờ thanh toán. Chọn hoàn tiền cho giao dịch này.");
        if(amount>left)throw conflict("Số tiền lớn hơn số còn phải thu của đơn.");
        settle(wid,id,source,ref,amount,left);
    }
    /**
     * R4.8: an approved manual entry applies its receipt to an order waiting for payment or confirmation.
     * Returns true when the order became paid.
     */
    @Transactional
    public boolean applyManual(String source,String ref,UUID id,long applied){
        var rows=db.queryForList("select amount,state from commerce.receipt where source=? and reference=? for update",source,ref);
        if(rows.isEmpty() || !"review".equals(rows.get(0).get("state")))throw conflict("Giao dịch không còn ở trạng thái chờ ghi.");
        if(applied<=0 || applied>number(rows.get(0),"amount"))throw bad("Số tiền ghi vào đơn không hợp lệ.");
        var linked=db.queryForList("select workspace from commerce.orders where id=?",id);
        if(linked.isEmpty())throw bad("Không tìm thấy đơn.");
        UUID wid=(UUID)linked.get(0).get("workspace");
        db.queryForMap("select id from commerce.workspace where id=? for update",wid);
        var o=db.queryForMap("select * from commerce.orders where id=? for update",id);
        long left=number(o,"total")-number(o,"allocated");
        if(!Set.of("pending","confirming").contains(String.valueOf(o.get("state"))))throw conflict("Đơn không còn chờ thanh toán.");
        if(applied>left)throw conflict("Số tiền lớn hơn số còn phải thu của đơn.");
        settle(wid,id,source,ref,applied,left);
        return applied==left;
    }
    /** Applies part or all of a receipt to an order. The order is paid when the applied amount covers what is left. */
    private void settle(UUID wid,UUID id,String source,String ref,long applied,long left){
        db.update("update commerce.receipt set order_id=?,allocated=?,state='allocated' where source=? and reference=?",id,applied,source,ref);
        db.update("update commerce.orders set allocated=allocated+? where id=?",applied,id);
        if(left==applied) {
            db.update("update commerce.orders set state='paid',paid_at=clock_timestamp() where id=?",id);
            db.update("insert into commerce.invoice_request(order_id) values(?)",id);
            // G10: the queue holds the "paid" mail 5 minutes so it can merge into "ready" when activation follows quickly.
            notice(wid,id,"paid","Đã xác nhận đủ tiền");
        }
    }
    @Transactional
    public void activate(UUID id) {
            var w=db.queryForMap("select w.* from commerce.workspace w join commerce.orders o on o.workspace=w.id where o.id=? for update of w",id);
            var o=db.queryForMap("select * from commerce.orders where id=? for update",id);
            if(!"paid".equals(o.get("state")) || o.get("period_start")!=null)return;
            UUID wid=(UUID)w.get("id");
            checkRecovery(wid);
            Instant now=db.queryForObject("select clock_timestamp()",Timestamp.class).toInstant();
            if(Set.of("change","addon").contains(String.valueOf(o.get("kind")))){activateChange(wid,w,o,now);return;}
            var previous=(Timestamp)w.get("ends");
            boolean early=previous!=null && previous.toInstant().isAfter(now);
            ZonedDateTime start=(early?previous.toInstant():now).atZone(ZONE);
            int anchor=early?(int)number(w,"anchor"):start.getDayOfMonth();
            ZonedDateTime end=periodEnd(start,anchor,(int)number(o,"months"));
            db.update("update commerce.workspace set plan=?,begins=coalesce(begins,?),ends=?,anchor=?,unit_limit=?,seat_limit=? where id=?",
                o.get("plan"),Timestamp.from(start.toInstant()),Timestamp.from(end.toInstant()),anchor,o.get("units"),o.get("seats"),wid);
            db.update("update commerce.orders set period_start=?,period_end=? where id=?",
                Timestamp.from(start.toInstant()),Timestamp.from(end.toInstant()),id);
            notice(wid,id,"ready",previous==null?"Dịch vụ sẵn sàng":"Gia hạn thành công");
    }
    // G02: a quoted plan change or add-on takes effect at its effective date, never earlier.
    // months=0 keeps the current end date; months>0 starts a new period at the later of the effective date and the current end.
    // Units outside the kept list become read-only; nothing is deleted to fit a smaller plan.
    private void activateChange(UUID wid,Map<String,Object> w,Map<String,Object> o,Instant now){
        Instant effective=o.get("effective_at")==null?now:((Timestamp)o.get("effective_at")).toInstant();
        if(effective.isAfter(now))return;
        var previous=(Timestamp)w.get("ends");
        Instant start=effective;
        Instant end;
        int months=(int)number(o,"months");
        if(months==0){
            if(previous==null)throw conflict("Không gian chưa có kỳ dịch vụ để đổi gói.");
            end=previous.toInstant();
        }else{
            if(previous!=null && previous.toInstant().isAfter(start))start=previous.toInstant();
            int anchor=w.get("anchor")==null?start.atZone(ZONE).getDayOfMonth():(int)number(w,"anchor");
            end=periodEnd(start.atZone(ZONE),anchor,months).toInstant();
        }
        db.update("update commerce.workspace set plan=?,ends=?,unit_limit=?,seat_limit=? where id=?",
            o.get("plan"),Timestamp.from(end),o.get("units"),o.get("seats"),wid);
        var keep=o.get("quote_id")==null?List.<Map<String,Object>>of():
            db.queryForList("select keep_units::text as keep from commerce.quote where id=? and keep_units is not null",o.get("quote_id"));
        if(keep.isEmpty())db.update("update commerce.unit set read_only=false where workspace=?",wid);
        else db.update("""
            update commerce.unit u set read_only=not exists(select 1 from jsonb_array_elements_text(?::jsonb) k where k=u.mst)
            where u.workspace=?
            """,keep.get(0).get("keep"),wid);
        db.update("update commerce.orders set period_start=?,period_end=? where id=?",Timestamp.from(start),Timestamp.from(end),o.get("id"));
        notice(wid,(UUID)o.get("id"),"ready","Đổi gói có hiệu lực");
    }
    private void checkRecovery(UUID wid){
        if(Boolean.TRUE.equals(db.queryForObject("select exists(select from commerce.service_request where workspace=? and kind='retention' and state<>'resolved')",Boolean.class,wid)))
            throw conflict("Đang kiểm tra khả năng phục hồi dữ liệu. Vui lòng chờ vận hành xác nhận trước khi gia hạn.");
    }
    static ZonedDateTime periodEnd(ZonedDateTime start,int anchor,int months) {
        var target=start.plusMonths(months);
        return target.withDayOfMonth(Math.min(anchor,target.toLocalDate().lengthOfMonth()));
    }
    private void notice(UUID wid,UUID order,String type,String title){
        db.update("insert into commerce.notice(workspace,event_key,title,order_id) values(?,?,?,?) on conflict do nothing",wid,type+"-"+order,title,order);
    }
    private String review(String source,String ref,UUID order,String reason) {
        db.update("update commerce.receipt set order_id=?,reason=? where source=? and reference=?",order,reason,source,ref);
        // G10: a receipt matched to an order but held for reconciliation is told to the buyer, once per receipt.
        if(order!=null){
            db.update("""
                insert into commerce.notice(workspace,event_key,title,order_id)
                select workspace,'reconcile-'||?||'-'||?,'Giao dịch cần đối soát',id from commerce.orders where id=?
                on conflict do nothing
                """,source,ref,order);
        }
        return "review";
    }
    // G02: quotes the buyer can see. Drafts and withdrawn quotes stay with operations.
    List<Map<String,Object>> quotes(UUID wid){
        db.update("update commerce.quote set state='expired' where workspace=? and state='sent' and valid_until<=now()",wid);
        return db.queryForList("""
            select id,kind,from_plan,to_plan,months,units,seats,effective_at,lines::text as lines,tax,total,valid_until,state,order_id
            from commerce.quote where workspace=? and state in ('sent','accepted','expired') order by created_at desc
            """,wid);
    }
    // G03: seats count members plus open invitations, the same rule CommerceInvites enforces.
    Map<String,Object> usage(UUID wid){
        var row=db.queryForMap("""
            select w.unit_limit,w.seat_limit,
              (select count(*) from commerce.unit u where u.workspace=w.id) as units,
              (select count(*) from commerce.membership m where m.workspace=w.id)
                + (select count(*) from commerce.invitation i where i.workspace=w.id and i.accepted_at is null and i.expires>now()) as seats
            from commerce.workspace w where w.id=?
            """,wid);
        var out=new HashMap<String,Object>();
        out.put("units",row.get("units"));out.put("unitLimit",row.get("unit_limit"));
        out.put("seats",row.get("seats"));out.put("seatLimit",row.get("seat_limit"));
        return out;
    }
    // G06: open orders the user can still pay, across every workspace they buy for.
    public List<Map<String,Object>> pendingOrders(String uid){
        return db.queryForList("""
            select o.id,o.workspace,w.name as workspace_name,o.plan,o.months,o.total,o.allocated,o.expires,o.transfer_code,o.state
            from commerce.orders o join commerce.workspace w on w.id=o.workspace
            join commerce.membership m on m.workspace=o.workspace and m.user_id=? and m.role in ('owner','billing')
            where (o.state='pending' and o.expires>now()) or o.state='confirming' order by o.expires
            """,uid);
    }
    // G09: subscription state of the accounting unit the user has open, for the in-app banner.
    public Map<String,Object> unitStatus(String uid,String mst,int exportDays){
        var rows=db.queryForList("""
            select w.id as workspace,w.plan,w.ends,m.role
            from commerce.unit u join commerce.workspace w on w.id=u.workspace
            join portal_v2.unit_access a on a.mst=u.mst and a.user_id=?
            left join commerce.membership m on m.workspace=w.id and m.user_id=?
            where u.mst=?
            """,uid,uid,field(mst,20));
        var out=new HashMap<String,Object>();
        out.put("managed",!rows.isEmpty());
        if(rows.isEmpty())return out;
        var row=rows.get(0);
        out.put("workspace",row.get("workspace"));out.put("plan",row.get("plan"));out.put("ends",row.get("ends"));
        out.put("canBill",Set.of("owner","billing").contains(Objects.toString(row.get("role"),"")));
        out.put("exportDays",exportDays);
        return out;
    }
    // G07: contract text by version, from the live offer or from any order that accepted it.
    public Map<String,Object> terms(String version){
        var rows=db.queryForList("""
            select terms_version,terms from (
              select terms_version,terms,0 as rank from commerce.offer where terms_version=?
              union all select terms_version,terms,1 from commerce.orders where terms_version=?
            ) t order by rank limit 1
            """,field(version,60),field(version,60));
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.get(0);
    }
}
