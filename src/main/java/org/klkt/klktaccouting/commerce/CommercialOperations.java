package org.klkt.klktaccouting.commerce;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/commerce")
public class CommercialOperations {
    private final JdbcTemplate db;
    private final String invoiceKey;
    public CommercialOperations(DataSource source,@Value("${TRUSTBOOK_INVOICE_KEY:}") String invoiceKey) {
        db=new JdbcTemplate(source);this.invoiceKey=invoiceKey;
    }
    public record Request(String kind,String email,String plan,String description,UUID orderId){}
    @PostMapping("/consultation")
    public Object consult(@RequestBody Request in){
        return create(null,null,"consult",in);
    }
    @Transactional
    @PostMapping("/workspaces/{wid}/requests")
    public Object request(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@RequestBody Request in){
        String uid=user.get("uid").toString();
        if(db.queryForList("select 1 from commerce.membership where workspace=? and user_id=? and role in ('owner','billing')",wid,uid).isEmpty())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if(in.kind()==null || !Set.of("change","reconcile","refund","handover","invoice","retention").contains(in.kind()))throw CommerceService.bad("Loại yêu cầu không hợp lệ.");
        if("retention".equals(in.kind()) && db.queryForList("""
            select 1 from commerce.workspace w join commerce.membership m on m.workspace=w.id where w.id=?
              and m.user_id=? and m.role='owner' and w.ends<=now() for update of w
            """,wid,uid).isEmpty())throw CommerceService.bad("Chủ không gian có thể yêu cầu xử lý dữ liệu sau khi hết hạn.");
        if("invoice".equals(in.kind()) && (in.orderId()==null || db.queryForList("""
            select 1 from commerce.orders o join commerce.invoice_request i on i.order_id=o.id
            where o.workspace=? and o.id=? and i.state='issued'
            """,wid,in.orderId()).isEmpty()))throw CommerceService.bad("Chọn hóa đơn đã phát hành trong không gian này.");
        return create(wid,uid,in.kind(),in);
    }
    public record CaseUpdate(String state,String note){}
    @Transactional
    @PostMapping("/workspaces/{wid}/requests/{id}")
    public Object updateCase(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable UUID id,@RequestBody CaseUpdate in) {
        String actor=user.get("uid").toString(), note=CommerceService.field(in.note(),1000);
        if(db.queryForList("select 1 from commerce.membership where workspace=? and user_id=? and role in ('owner','billing') for share",wid,actor).isEmpty())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String before=switch(Objects.toString(in.state(),"")) {
            case "working" -> "open";
            case "resolved" -> "working";
            case "open" -> "resolved";
            default -> throw CommerceService.bad("Trạng thái không hợp lệ.");
        };
        int count=db.update("""
            update commerce.service_request set state=?,handler=?,history=history||jsonb_build_object(
                'at',now(),'actor',?::text,'state',?::text,'note',?::text)
            where workspace=? and id=? and state=? and (kind<>'retention' or ?<>'resolved')
            """,in.state(),actor,actor,in.state(),note,wid,id,before,in.state());
        if(count!=1) throw CommerceService.conflict("Tải lại yêu cầu và kiểm tra tiến độ hiện tại.");
        return Map.of("state",in.state());
    }
    private Object create(UUID wid,String uid,String kind,Request in){
        UUID id=UUID.randomUUID();
        if(in.plan()!=null && !Set.of("Mini","Basic","Pro","Partner").contains(in.plan()))throw CommerceService.bad("Gói không hợp lệ.");
        db.update("insert into commerce.service_request(id,workspace,kind,email,plan,description,applicant,order_id) values(?,?,?,?,?,?,?,?)",
            id,wid,kind,Registration.email(in.email()),in.plan(),CommerceService.field(in.description(),1500),uid,"invoice".equals(kind)?in.orderId():null);
        return Map.of("id",id);
    }
    private void authorize(String key){
        if(invoiceKey.length()<32 || !MessageDigest.isEqual(invoiceKey.getBytes(StandardCharsets.UTF_8),key.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    @GetMapping("/invoice-feed")
    public Object invoices(@RequestHeader(value="X-Invoice-Key",defaultValue="") String key){
        authorize(key);
        return db.queryForList("""
            select o.id,o.buyer_name,o.buyer_tax,o.address,o.email,o.plan,o.months,o.monthly,o.discount,o.tax_label,o.tax,o.total,
                   o.paid_at,min(r.source_at) as first_source_at,max(r.source_at) as last_source_at
            from commerce.invoice_request i join commerce.orders o on o.id=i.order_id
            left join commerce.receipt r on r.order_id=o.id and r.state='allocated'
            where i.state in ('pending','error') group by o.id order by o.paid_at limit 100
            """);
    }
    public record Amendment(UUID caseId,String reference,Instant issuedAt,String lookupUrl,String buyer,String address){}
    @Transactional
    @PutMapping(value="/invoice-feed/{id}",params="action=replace")
    public void replace(@RequestHeader(value="X-Invoice-Key",defaultValue="") String key,@PathVariable UUID id,@RequestBody Amendment in){
        authorize(key);
        if(in.issuedAt()==null || in.caseId()==null)throw CommerceService.bad("Thiếu ngày phát hành hoặc yêu cầu điều chỉnh.");
        String ref=CommerceService.field(in.reference(),150),url=lookup(in.lookupUrl());
        String buyer=CommerceService.field(in.buyer(),150),address=CommerceService.field(in.address(),350);
        var cases=db.queryForList("""
            select r.state,i.reference,i.issued_at from commerce.service_request r join commerce.invoice_request i on r.order_id=i.order_id
            where r.id=? and r.order_id=? and r.kind='invoice' and i.state='issued' for update of r,i
            """,in.caseId(),id);
        if(cases.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var original=cases.get(0);
        var existing=db.queryForList("select reference,buyer_name,address,lookup_url,issued_at from commerce.invoice_amendment where case_id=?",in.caseId());
        if(!existing.isEmpty()){
            var prior=existing.get(0);
            if(ref.equals(prior.get("reference")) && buyer.equals(prior.get("buyer_name")) && address.equals(prior.get("address"))
                && url.equals(prior.get("lookup_url")) && ((Timestamp)prior.get("issued_at")).toInstant().equals(in.issuedAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS)))return;
            throw CommerceService.conflict("Yêu cầu đã có chứng từ thay thế.");
        }
        if("resolved".equals(original.get("state")) || ref.equals(original.get("reference")) || in.issuedAt().isBefore(((Timestamp)original.get("issued_at")).toInstant()))
            throw CommerceService.conflict("Kiểm tra ngày, ký hiệu và trạng thái yêu cầu.");
        db.update("insert into commerce.invoice_amendment(case_id,order_id,reference,issued_at,lookup_url,buyer_name,address) values(?,?,?,?,?,?,?)",
            in.caseId(),id,ref,Timestamp.from(in.issuedAt()),url,buyer,address);
        db.update("""
            update commerce.service_request set state='resolved',handler='invoice-provider',history=history||jsonb_build_object(
              'at',now(),'actor','invoice-provider','state','resolved','note',?::text) where id=?
            """,ref,in.caseId());
    }
    private String lookup(String value){
        String url=CommerceService.field(value,1500);
        try{
            URI uri=URI.create(url);
            if("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null)return url;
        }catch(IllegalArgumentException ignored){}
        throw CommerceService.bad("Liên kết tra cứu không hợp lệ.");
    }
    public record InvoiceUpdate(String state,String reference,Instant issuedAt,String lookupUrl){}
    @Transactional
    @PutMapping("/invoice-feed/{id}")
    public void confirm(@RequestHeader(value="X-Invoice-Key",defaultValue="") String key,@PathVariable UUID id,@RequestBody InvoiceUpdate in) {
        authorize(key);
        var rows=db.queryForList("select * from commerce.invoice_request where order_id=? for update",id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var current=rows.get(0);
        // Spec P1: an invoice recorded by staff is final for the provider feed.
        if(current.get("issued_by")!=null)throw CommerceService.conflict("Hóa đơn đã được nhân viên ghi nhận thủ công.");
        if("issued".equals(current.get("state"))){
            if(!"issued".equals(in.state()) || !Objects.equals(current.get("reference"),in.reference()))throw CommerceService.conflict("Hóa đơn đã phát hành.");
            return;
        }
        if("error".equals(in.state())){db.update("update commerce.invoice_request set state='error' where order_id=?",id);return;}
        if(!"issued".equals(in.state()) || in.issuedAt()==null)throw CommerceService.bad("Trạng thái hoặc ngày phát hành không hợp lệ.");
        String ref=CommerceService.field(in.reference(),150),url=lookup(in.lookupUrl());
        db.update("update commerce.invoice_request set state='issued',reference=?,issued_at=?,lookup_url=? where order_id=?",ref,Timestamp.from(in.issuedAt()),url,id);
        // G10: invoice issued event.
        db.update("""
            insert into commerce.notice(workspace,event_key,title,order_id)
            select workspace,'invoice-'||id,'Hóa đơn dịch vụ đã phát hành',id from commerce.orders where id=?
            on conflict do nothing
            """,id);
    }
}
