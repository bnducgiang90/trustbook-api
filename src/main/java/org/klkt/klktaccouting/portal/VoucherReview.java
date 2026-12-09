package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@RestController
public class VoucherReview {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final CatalogGuard guard;
    private static final Set<String> KINDS=Set.of("phieuthutienmat","phieuchitienmat","banhangthutiensau","phieunhapvattucongcu",
        "phieuxuatvattucongcu","chungtunganhang","chungtughiso","chungtuluuchuyennoibo","tangtaisan","giamtaisan","khauhaotaisan");
    public VoucherReview(DataSource ds,ObjectMapper json,CatalogGuard guard){db=new JdbcTemplate(ds);this.json=json;this.guard=guard;}
    private static ResponseStatusException bad(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT,"Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.");}
    private static LocalDate date(String value){
        try {
            if(value.matches("[0-9]{2}/[0-9]{2}/[0-9]{4}"))return LocalDate.parse(value,DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT));
            if(value.contains("T"))return Instant.parse(value).atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
            return LocalDate.parse(value);
        } catch(DateTimeException e){throw bad("Kiểm tra ngày chứng từ.");}
    }
    private boolean access(PortalActor a,LocalDate day){
        var rows=db.queryForList("""
            select m.reviewer,p.is_open,u.opened from purchase.member m join purchase.period p using(mst)
            left join commerce.unit u using(mst) where m.uid=? and m.mst=? and p.month=? for share of m,p
            """,a.owner(),a.mst(),day.withDayOfMonth(1));
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Cần phân công người làm việc và mở kỳ của đơn vị.");
        var row=rows.get(0);
        if(!Boolean.TRUE.equals(row.get("is_open")) || row.get("opened") instanceof java.sql.Date opened && day.isBefore(opened.toLocalDate()))
            throw bad("Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.");
        if(!db.queryForList("select 1 from portal_v2.period_lock where mst=? and month=?",a.mst(),day.withDayOfMonth(1)).isEmpty())
            throw bad("Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.");
        return Boolean.TRUE.equals(row.get("reviewer"));
    }
    public record Submission(UUID id,String kind,LocalDate day,String title,ObjectNode payload){}
    private void validate(Submission s){
        if(s.id()==null || s.day()==null || !KINDS.contains(Objects.toString(s.kind(),"")) || s.payload()==null ||
           s.title()==null || s.title().isBlank() || s.title().length()>150 || s.payload().toString().length()>500000)
            throw bad("Thiếu thông tin chứng từ.");
        // A foreign currency voucher carries its amounts in that currency (2 decimals) and the rate to VND.
        String currency=s.payload().path("currency").asText("VND").strip().toUpperCase(java.util.Locale.ROOT);
        if(currency.isEmpty())currency="VND";
        if(!currency.matches("[A-Z]{3}"))throw bad("Mã tiền tệ không hợp lệ.");
        boolean foreign=!currency.equals("VND");
        if(foreign){
            if(Set.of("tangtaisan","giamtaisan","khauhaotaisan").contains(s.kind()))throw bad("Chứng từ tài sản ghi bằng VND.");
            try{
                BigDecimal rate=new BigDecimal(s.payload().path("rate").asText(""));
                if(rate.signum()<=0 || rate.stripTrailingZeros().scale()>4 || rate.precision()>18)throw bad("Kiểm tra tỷ giá quy đổi sang VND.");
            }catch(NumberFormatException ex){throw bad("Nhập tỷ giá quy đổi "+currency+" sang VND.");}
        }
        int places=foreign?2:0;
        JsonNode lines=s.payload().path("entries");
        if(!lines.isArray() || lines.isEmpty() || lines.size()>1000)throw bad("Cần ít nhất một dòng hạch toán.");
        boolean cashDebit=false,cashCredit=false,bank=false;
        for(var line:lines){
            String debit=line.path("debit").asText(),credit=line.path("credit").asText();
            cashDebit|=debit.startsWith("111");
            cashCredit|=credit.startsWith("111");
            bank|=debit.startsWith("112") || credit.startsWith("112");
            try {
                BigDecimal amount=new BigDecimal(line.path("amount").asText());
                if(amount.signum()<=0 || amount.stripTrailingZeros().scale()>places || amount.precision()>18 ||
                    !line.path("debit").asText().matches("[0-9A-Za-z.]{1,10}") || !line.path("credit").asText().matches("[0-9A-Za-z.]{1,10}"))
                    throw bad(foreign?"Kiểm tra tài khoản Nợ, Có và số tiền "+currency+", tối đa 2 chữ số thập phân.":"Kiểm tra tài khoản Nợ, Có và số tiền VND.");
            }catch(NumberFormatException ex){throw bad("Số tiền hạch toán không hợp lệ.");}
        }
        if(("phieuthutienmat".equals(s.kind()) && !cashDebit) || ("phieuchitienmat".equals(s.kind()) && !cashCredit))
            throw bad("Phiếu thu cần ghi Nợ tài khoản 111. Phiếu chi cần ghi Có tài khoản 111.");
        if("chungtunganhang".equals(s.kind()) && !bank)throw bad("Chứng từ ngân hàng cần tài khoản 112.");
    }
    @Transactional
    @PostMapping("/api/portal/voucher-reviews")
    public Map<String,Object> submit(@RequestAttribute("user") Map<String,Object> user,@RequestBody Submission s){
        validate(s);
        var actor=PortalActor.from(user);
        access(actor,s.day());
        if(Boolean.TRUE.equals(db.queryForObject("""
            select exists(select from jsonb_array_elements(?::jsonb) l cross join lateral (values (l->>'debit'),(l->>'credit')) k(code)
                where not exists(select from public.tbldmtaikhoan a where a.mst=? and a.sohieutk=k.code and a.trang_thai=1))
            """,Boolean.class,s.payload().get("entries").toString(),actor.mst()))) throw bad("Có tài khoản chưa mở trong sổ của đơn vị.");
        if(user.get("financialYear")!=null && !String.valueOf(s.day().getYear()).equals(user.get("financialYear").toString()))
            throw bad("Ngày chứng từ thuộc năm khác năm làm việc.");
        // G14: duplicate invoices are reported when the voucher is submitted, not only at posting.
        guard.invoicesUnique(actor.mst(),s.id(),s.payload());
        db.update("""
            insert into portal_v2.voucher_review(mst,id,author,day,kind,title,payload,state,version,history,signing_required)
            values(?,?,?,?,?,?,?::jsonb,'pending',1,jsonb_build_array(jsonb_build_object('action','submit','actor',?::text,'at',now())),exists(select from portal_v2.voucher_signer s join purchase.member p using(mst,uid)
                join public.k_users u on u.u_id=s.uid where s.mst=? and p.reviewer
                and (exists(select from portal_v2.unit_access g where g.mst=s.mst and g.user_id=s.uid)
                  or exists(select from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=s.mst))))
            on conflict(mst,id) do nothing
            """,actor.mst(),s.id(),actor.owner(),s.day(),s.kind(),s.title(),s.payload().toString(),actor.owner(),actor.mst());
        var r=db.queryForMap("select *,payload::text as body from portal_v2.voucher_review where mst=? and id=? for update",actor.mst(),s.id());
        if(!actor.owner().equals(r.get("author")))throw conflict();
        if("returned".equals(r.get("state"))){
            db.update("""
                update portal_v2.voucher_review set day=?,kind=?,title=?,payload=?::jsonb,state='pending',version=version+1,
                history=history||jsonb_build_object('action','resubmit','actor',?::text,'at',now()) where mst=? and id=?
                """,s.day(),s.kind(),s.title(),s.payload().toString(),actor.owner(),actor.mst(),s.id());
        }else if(!Boolean.TRUE.equals(db.queryForObject("select (payload,day,kind,title)=(?::jsonb,?::date,?,?) from portal_v2.voucher_review where mst=? and id=?",
            Boolean.class,s.payload().toString(),s.day(),s.kind(),s.title(),actor.mst(),s.id())))throw conflict();
        return db.queryForMap("select id,state,version,header_id from portal_v2.voucher_review where mst=? and id=?",actor.mst(),s.id());
    }
    @GetMapping("/api/portal/voucher-reviews")
    public Object queue(@RequestAttribute("user") Map<String,Object> user){
        var a=PortalActor.from(user);
        return db.queryForList("""
            select v.id,v.day,v.kind,v.title,v.state,v.version,v.header_id,v.payload::text as body,v.history::text as history,
                   v.signing_required,v.signed_by,v.approved_by,exists(select from portal_v2.voucher_signer s where s.mst=v.mst and s.uid=m.uid)
                   and v.approved_by<>m.uid and v.author<>m.uid as may_sign,v.author=m.uid as mine, m.reviewer and v.author<>m.uid as may_review
            from portal_v2.voucher_review v join purchase.member m using(mst)
            where m.mst=? and m.uid=? and (m.reviewer or v.author=m.uid) and extract(year from v.day)=?
            order by v.day desc,v.id
            """,a.mst(),a.owner(),Integer.parseInt(user.get("financialYear").toString()));
    }
    private void requireManager(PortalActor a){
        if(!Boolean.TRUE.equals(db.queryForObject("select exists(select from portal_v2.unit_access where mst=? and user_id=? and role='manager')",
            Boolean.class,a.mst(),a.owner()))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        // A unit carried over from the older system joins the voucher workflow the first time its manager sets it up.
        db.update("insert into purchase.unit(mst,name) select tax_code,k_name from public.k_orgs where tax_code=? on conflict do nothing",a.mst());
    }
    public record Assignment(String username,boolean reviewer,boolean signer){}
    @Transactional
    @PutMapping("/api/portal/voucher-reviews/assignment")
    public void assign(@RequestAttribute("user") Map<String,Object> user,@RequestBody Assignment input){
        var a=PortalActor.from(user); requireManager(a);
        int count=db.update("""
            insert into purchase.member(uid,mst,reviewer)
            select u.u_id,p.mst,? from purchase.unit p cross join public.k_users u
            where p.mst=? and u.username=?
              -- Users of the unit itself count as well as people granted access to it.
              and (exists(select from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=p.mst) or exists(select from portal_v2.unit_access g where g.mst=p.mst and g.user_id=u.u_id))
            on conflict(uid,mst) do update set reviewer=excluded.reviewer
            """,input.reviewer(),a.mst(),input.username());
        if(count==0)throw bad("Chọn người đã được cấp quyền vào sổ doanh nghiệp.");
        if(input.signer()){
            if(!input.reviewer() || db.update("""
                  insert into portal_v2.voucher_signer(mst,uid)
                  select c.mst,u.u_id from commerce.unit c join commerce.workspace w on c.workspace=w.id
                  cross join public.k_users u where c.mst=? and w.plan='Pro' and u.username=? on conflict do nothing
                  """,a.mst(),input.username())==0 && !Boolean.TRUE.equals(db.queryForObject("""
                  select exists(select from portal_v2.voucher_signer s join public.k_users u on s.uid=u.u_id
                    where s.mst=? and u.username=?)
                  """,Boolean.class,a.mst(),input.username()))) throw bad("Phân công người ký cho sổ Pro.");
        } else db.update("delete from portal_v2.voucher_signer s using public.k_users u where u.u_id=s.uid and s.mst=? and u.username=?",a.mst(),input.username());
    }
    public record BookPeriod(LocalDate month,boolean open){}
    @Transactional
    @PutMapping("/api/portal/voucher-reviews/period")
    public void period(@RequestAttribute("user") Map<String,Object> user,@RequestBody BookPeriod input){
        var a=PortalActor.from(user); requireManager(a);
        if(input.month()==null || input.month().getDayOfMonth()!=1)throw bad("Chọn tháng kế toán.");
        int count=db.update("""
            insert into purchase.period(mst,month,is_open) select p.mst,?::date,? from purchase.unit p
            join public.tbldmnamtaichinh y on y.mst=p.mst where p.mst=? and y.namtc=?
            on conflict(mst,month) do update set is_open=excluded.is_open
            """,input.month(),input.open(),a.mst(),input.month().getYear());
        if(count==0)throw bad("Chưa mở sổ hoặc năm tài chính.");
        // Spec P12: closing the work period also locks the books for that month; reopening a locked month needs the reason on the lock screen.
        if(!input.open()){
            if(db.update("insert into portal_v2.period_lock(mst,month,locked_by) values(?,?,?) on conflict do nothing",a.mst(),input.month(),a.owner())==1)
                db.update("insert into portal_v2.period_log(mst,month,action,reason,actor) values(?,?,'lock','',?)",a.mst(),input.month(),a.owner());
        } else if(!db.queryForList("select 1 from portal_v2.period_lock where mst=? and month=?",a.mst(),input.month()).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Kỳ này đã khóa sổ. Mở khóa ở màn Khóa sổ theo kỳ, kèm lý do.");
    }
    public record Decision(String action,int version,String reason){}
    @PostMapping("/api/portal/voucher-reviews/{id}")
    @Transactional
    public Object decide(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody Decision d){
        var a=PortalActor.from(user);
        var rows=db.queryForList("select author,day,state,version,header_id,signing_required,approved_by,signed_by from portal_v2.voucher_review where mst=? and id=? for update",a.mst(),id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var r=rows.get(0);var day=((java.sql.Date)r.get("day")).toLocalDate();
        if(!Objects.equals(String.valueOf(day.getYear()),Objects.toString(user.get("financialYear"),""))) throw bad("Chọn đúng năm làm việc.");
        if(!access(a,day) || a.owner().equals(r.get("author")))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String state=(String)r.get("state"),next;
        String header=(String)r.get("header_id");
        if("post".equals(d.action()) && "posted".equals(state))return Map.of("state",state,"header_id",header);
        if(!Objects.equals(d.version(),r.get("version")))throw conflict();
        if("approve".equals(d.action()) && "pending".equals(state))next="approved";
        else if("sign".equals(d.action()) && "approved".equals(state) && Boolean.TRUE.equals(r.get("signing_required")) && r.get("signed_by")==null){
            if(a.owner().equals(r.get("approved_by")) || !Boolean.TRUE.equals(db.queryForObject(
                "select exists(select from portal_v2.voucher_signer where mst=? and uid=?)",Boolean.class,a.mst(),a.owner())))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Cần người ký độc lập.");
            next="approved";
        }
        else if("return".equals(d.action()) && "pending".equals(state) && d.reason()!=null && !d.reason().isBlank() && d.reason().length()<=500)next="returned";
        else if("post".equals(d.action()) && "approved".equals(state)){
            if(Boolean.TRUE.equals(r.get("signing_required")) && r.get("signed_by")==null) throw bad("Chứng từ cần chữ ký cấp hai.");
            try { header=db.queryForObject("select portal_v2.post_voucher(v,?) from portal_v2.voucher_review v where mst=? and id=?",String.class,a.owner(),a.mst(),id); }
            catch (org.springframework.dao.DataAccessException error) {
                if (error.getMostSpecificCause() instanceof java.sql.SQLException cause && cause.getSQLState()!=null) {
                    if ("23505".equals(cause.getSQLState())) throw new ResponseStatusException(HttpStatus.CONFLICT,"Hóa đơn hoặc mã chứng từ đã có trong sổ.");
                    if ("P0002".equals(cause.getSQLState()) || "P0003".equals(cause.getSQLState())) throw bad("Kiểm tra mã, tài khoản, kho và nhóm trên thẻ tài sản.");
                    if (cause.getSQLState().startsWith("22")) throw bad("Kiểm tra tài khoản, ngày, kho, số tiền và thông tin hóa đơn.");
                }
                throw error;
            }
            next="posted";
        }else throw bad("Kiểm tra trạng thái, thao tác và lý do trả lại.");
        db.update("""
            update portal_v2.voucher_review set state=?,version=version+1,header_id=?,
            approved_by=case when ?='approve' then ? else approved_by end,signed_by=case when ?='sign' then ? else signed_by end,
            history=history||jsonb_build_object('action',?::text,'actor',?::text,'reason',?::text,'at',now()) where mst=? and id=?
            """,next,header,d.action(),a.owner(),d.action(),a.owner(),d.action(),a.owner(),d.reason(),a.mst(),id);
        return Map.of("state",next,"version",d.version()+1);
    }
    public boolean usesReview(Map<String,Object> user) {
        var actor=PortalActor.from(user);
        return Boolean.TRUE.equals(db.queryForObject("""
            select exists(select from commerce.unit where mst=?) or exists(select from purchase.unit where mst=?)
            """,Boolean.class,actor.mst(),actor.mst()));
    }
    @Transactional
    public Map<String,Object> legacy(Map<String,Object> user,ObjectNode raw){
        var head=raw.path("nhatKyChung").path("chungTu");
        UUID id;
        String request=raw.path("requestId").asText("");
        if(request.isBlank())request=head.path("hdr_id").asText("");
        try{id=request.isBlank()?UUID.nameUUIDFromBytes((user.get("uid")+"|"+raw).getBytes(java.nio.charset.StandardCharsets.UTF_8)):UUID.fromString(request);}
        catch(IllegalArgumentException ex){throw bad("Lập chứng từ điều chỉnh cho chứng từ đã ghi sổ.");}
        if(!head.path("hdr_id").asText("").isBlank() && !id.toString().equals(head.path("hdr_id").asText()))
            throw bad("Chứng từ đã ghi sổ. Lập chứng từ điều chỉnh để giữ lịch sử.");
        ObjectNode payload=json.createObjectNode();
        payload.set("header",raw.path("nhatKyChung").path("thongTinKhachHang"));payload.put("currency","VND");payload.put("partner",head.path("khachHang").asText(""));
        ArrayNode entries=payload.putArray("entries");
        for(var l:raw.path("hachToanData")){
            if(!l.isObject())throw bad("Dòng hạch toán không hợp lệ.");
            var entry=((ObjectNode)l).deepCopy();entry.set("debit",l.path("tkNo"));entry.set("credit",l.path("tkCo"));entry.set("amount",l.path("soTien"));entries.add(entry);
        }
        Map.of("stockIn","nhapVatTuData","stockOut","xuatVatTuData","invoiceIn","hoaDonMuaVaoData","invoiceOut","hoaDonBanRaData")
            .forEach((k,v)->{if(raw.has(v))payload.set(k,raw.get(v));});
        String title=head.path("noiDung").asText("").trim();
        if(title.isEmpty())title=raw.path("loaiChungTu").asText();
        var result=submit(user,new Submission(id,raw.path("loaiChungTu").asText(""),date(head.path("ngay").asText()),title,payload));
        return Map.of("errorCode","000","data",Map.of("hdr_id",id,"state",result.get("state")));
    }
}
