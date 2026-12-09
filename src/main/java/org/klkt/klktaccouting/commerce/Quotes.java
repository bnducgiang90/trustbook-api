package org.klkt.klktaccouting.commerce;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * BA spec G02: plan change and add-on through a quote.
 * One operator prepares, a second operator with approval rights sends it, the buyer accepts it in Billing,
 * which creates an order of kind change or addon at the quoted price. Activation happens at the effective date.
 */
@RestController
@RequestMapping("/api/commerce")
public class Quotes {
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final Set<String> PLANS=Set.of("Mini","Basic","Pro","Partner");
    private final JdbcTemplate db;
    private final OpsAccess ops;
    private final ObjectMapper json;
    private final CommerceService commerce;
    public Quotes(DataSource source,OpsAccess ops,ObjectMapper json,CommerceService commerce){
        db=new JdbcTemplate(source);this.ops=ops;this.json=json;this.commerce=commerce;
    }

    public record Line(String label,Long amount,Integer taxBps){}
    public record Draft(UUID workspace,UUID requestId,String kind,String toPlan,Integer months,Integer units,Integer seats,
                        Instant effectiveAt,Integer validDays,List<Line> lines){}
    public record Accept(boolean consent,List<String> keepUnits){}

    private String write(Object value){
        try{return json.writeValueAsString(value);}catch(JsonProcessingException e){throw new IllegalStateException(e);}
    }
    private String event(String actor,String state,String note){
        return write(List.of(Map.of("at",Instant.now().toString(),"actor",actor,"state",state,"note",note==null?"":note)));
    }

    @Transactional
    @PostMapping("/ops/quotes")
    public Object prepare(@RequestAttribute("user") Map<String,Object> user,@RequestBody Draft in){
        String uid=OpsAccess.uid(user);
        ops.require(uid, "sales");
        if(in==null || in.workspace()==null)throw CommerceService.bad("Chọn không gian làm việc.");
        String kind=Objects.toString(in.kind(),"change");
        if(!Set.of("change","addon").contains(kind))throw CommerceService.bad("Loại báo giá không hợp lệ.");
        if(!PLANS.contains(Objects.toString(in.toPlan(),"")))throw CommerceService.bad("Gói không hợp lệ.");
        int months=in.months()==null?0:in.months();
        if(!Set.of(0,1,6,12).contains(months))throw CommerceService.bad("Chu kỳ không hợp lệ.");
        if(in.effectiveAt()==null || in.effectiveAt().isBefore(Instant.now().minus(5,ChronoUnit.MINUTES)))
            throw CommerceService.bad("Ngày hiệu lực phải từ bây giờ trở đi.");
        int validDays=in.validDays()==null?7:in.validDays();
        if(validDays<1 || validDays>30)throw CommerceService.bad("Hạn báo giá từ 1 đến 30 ngày.");
        if(in.lines()==null || in.lines().isEmpty() || in.lines().size()>20)throw CommerceService.bad("Báo giá cần từ 1 đến 20 dòng.");
        var space=db.queryForList("select plan,ends,unit_limit,seat_limit from commerce.workspace where id=? for update",in.workspace());
        if(space.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var w=space.get(0);
        if(w.get("plan")==null || w.get("ends")==null || !((Timestamp)w.get("ends")).toInstant().isAfter(Instant.now()))
            throw CommerceService.conflict("Không gian chưa có gói đang hiệu lực. Dùng đơn mua mới.");
        if(in.requestId()!=null && db.queryForList("select 1 from commerce.service_request where id=? and workspace=?",in.requestId(),in.workspace()).isEmpty())
            throw CommerceService.bad("Yêu cầu không thuộc không gian này.");
        var offer=db.queryForList("""
            select units,seats from commerce.offer where enabled and plan=? and effective_from<=now() and (effective_to is null or effective_to>now())
            """,in.toPlan());
        if(offer.isEmpty())throw CommerceService.conflict("Gói đích chưa có bảng giá đang hiệu lực.");
        int units=in.units()!=null?in.units():(int)CommerceService.number(offer.get(0),"units");
        int seats=in.seats()!=null?in.seats():(int)CommerceService.number(offer.get(0),"seats");
        if(units<1 || seats<1 || units>10000 || seats>10000)throw CommerceService.bad("Hạn mức không hợp lệ.");
        long amount=0,tax=0;
        var lines=new ArrayList<Map<String,Object>>();
        for(Line line:in.lines()){
            String label=CommerceService.field(line.label(),200);
            long value=line.amount()==null?0:line.amount();
            int bps=line.taxBps()==null?0:line.taxBps();
            if(label.isEmpty() || Math.abs(value)>10_000_000_000L || bps<0 || bps>10000)throw CommerceService.bad("Dòng báo giá không hợp lệ.");
            long lineTax=Math.round(value*(double)bps/10000);
            amount+=value;tax+=lineTax;
            lines.add(Map.of("label",label,"amount",value,"taxBps",bps,"tax",lineTax));
        }
        long total=amount+tax;
        if(total<=0)throw CommerceService.bad("Tổng báo giá phải lớn hơn 0.");
        UUID id=UUID.randomUUID();
        db.update("""
            insert into commerce.quote(id,workspace,request_id,kind,from_plan,to_plan,months,units,seats,effective_at,lines,tax,total,valid_until,prepared_by,history)
            values(?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,now()+(? * interval '1 day'),?,?::jsonb)
            """,id,in.workspace(),in.requestId(),kind,w.get("plan"),in.toPlan(),months,units,seats,Timestamp.from(in.effectiveAt()),
            write(lines),tax,total,validDays,uid,event(uid,"draft","Lập báo giá"));
        ops.log(uid,"quote.prepare",id.toString(),write(Map.of("workspace",in.workspace().toString(),"total",total)));
        return Map.of("id",id,"tax",tax,"total",total);
    }

    @Transactional
    @PostMapping("/ops/quotes/{id}/approve")
    public Object approve(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id){
        String uid=OpsAccess.uid(user);
        ops.require(uid, "sales_approver");
        var rows=db.queryForList("select workspace,prepared_by,state from commerce.quote where id=? for update",id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var q=rows.get(0);
        if(!"draft".equals(q.get("state")))throw CommerceService.conflict("Chỉ duyệt được báo giá nháp.");
        if(uid.equals(q.get("prepared_by")))throw CommerceService.conflict("Người duyệt phải khác người lập báo giá.");
        db.update("update commerce.quote set state='sent',approved_by=?,history=history||?::jsonb where id=?",uid,event(uid,"sent","Duyệt và gửi khách"),id);
        db.update("""
            insert into commerce.notice(workspace,event_key,title) values(?,?,'Có báo giá đổi gói mới, xem trong Gói dịch vụ')
            on conflict do nothing
            """,q.get("workspace"),"quote-"+id);
        ops.log(uid,"quote.approve",id.toString(),null);
        return Map.of("state","sent");
    }

    @Transactional
    @PostMapping("/ops/quotes/{id}/withdraw")
    public Object withdraw(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id){
        String uid=OpsAccess.uid(user);
        ops.require(uid, "sales");
        if(db.update("update commerce.quote set state='withdrawn',history=history||?::jsonb where id=? and state in ('draft','sent')",
            event(uid,"withdrawn","Rút báo giá"),id)!=1)throw CommerceService.conflict("Báo giá đã được chấp thuận hoặc đã đóng.");
        ops.log(uid,"quote.withdraw",id.toString(),null);
        return Map.of("state","withdrawn");
    }

    @GetMapping("/ops/quotes")
    public Object list(@RequestAttribute("user") Map<String,Object> user){
        ops.require(user, "sales", "admin");
        db.update("update commerce.quote set state='expired' where state='sent' and valid_until<=now()");
        return db.queryForList("""
            select q.id,q.workspace,w.name as workspace_name,q.kind,q.from_plan,q.to_plan,q.months,q.units,q.seats,q.effective_at,
                   q.lines::text as lines,q.tax,q.total,q.valid_until,q.state,q.prepared_by,q.approved_by,q.order_id,q.created_at
            from commerce.quote q join commerce.workspace w on w.id=q.workspace order by q.created_at desc limit 200
            """);
    }

    @Transactional
    @PostMapping("/workspaces/{wid}/quotes/{id}/accept")
    public Object accept(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable UUID id,@RequestBody Accept in){
        String uid=OpsAccess.uid(user);
        if(db.queryForList("select 1 from commerce.membership where workspace=? and user_id=? and role in ('owner','billing') for share",wid,uid).isEmpty())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        db.queryForMap("select id from commerce.workspace where id=? for update",wid);
        var rows=db.queryForList("select * from commerce.quote where id=? and workspace=? for update",id,wid);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var q=rows.get(0);
        if(!"sent".equals(q.get("state")))throw CommerceService.conflict("Báo giá không còn chờ chấp thuận.");
        // An expired quote is refused here; its state is set to expired when quotes are read (billing and operations list),
        // because a write in this transaction would be rolled back together with the refusal.
        if(!((Timestamp)q.get("valid_until")).toInstant().isAfter(Instant.now()))
            throw CommerceService.conflict("Báo giá đã hết hạn. Gửi yêu cầu để nhận báo giá mới.");
        if(in==null || !in.consent())throw CommerceService.bad("Cần chấp thuận báo giá và hợp đồng.");
        int limit=(int)CommerceService.number(q,"units");
        var current=db.queryForList("select mst from commerce.unit where workspace=?",String.class,wid);
        List<String> keep=null;
        if(current.size()>limit){
            keep=in.keepUnits()==null?List.of():in.keepUnits().stream().distinct().toList();
            if(keep.isEmpty() || keep.size()>limit || !current.containsAll(keep))
                throw CommerceService.bad("Chọn tối đa "+limit+" đơn vị tiếp tục hoạt động. Các đơn vị còn lại chuyển sang chỉ đọc và vẫn xuất được dữ liệu.");
        }
        db.update("update commerce.orders set state='expired' where workspace=? and state='pending' and allocated=0 and expires<=now()",wid);
        if(!db.queryForList("select 1 from commerce.orders where workspace=? and (state in ('pending','confirming') or (state='paid' and period_start is null))",wid).isEmpty())
            throw CommerceService.conflict("Không gian đã có đơn chờ thanh toán hoặc chờ hiệu lực.");
        var offers=db.queryForList("""
            select * from commerce.offer where enabled and plan=? and effective_from<=now() and (effective_to is null or effective_to>now())
            """,q.get("to_plan"));
        if(offers.isEmpty())throw CommerceService.conflict("Gói đích chưa có bảng giá đang hiệu lực.");
        var o=offers.get(0);
        var buyer=db.queryForList("select buyer_name,buyer_tax,address,email,buyer_kind,phone from commerce.orders where workspace=? order by accepted_at desc limit 1",wid);
        if(buyer.isEmpty())throw CommerceService.conflict("Chưa có thông tin bên mua từ đơn trước.");
        var b=buyer.get(0);
        UUID order=UUID.randomUUID();
        for(int attempt=0;attempt<20;attempt++){
            String code="TB"+String.format(Locale.ROOT,"%06d",RANDOM.nextInt(1000000));
            int placed=db.update("""
                insert into commerce.orders(id,workspace,created_by,buyer_name,buyer_tax,address,email,plan,months,
                  offer_version,terms_version,terms,monthly,discount,tax_label,tax,total,units,seats,bank_name,bank_account,beneficiary,
                  transfer_code,kind,effective_at,quote_id)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,0,?,?,?,?,?,?,?,?,?,?,?,?) on conflict(transfer_code) do nothing
                """,order,wid,uid,b.get("buyer_name"),b.get("buyer_tax"),b.get("address"),b.get("email"),q.get("to_plan"),q.get("months"),
                o.get("version"),o.get("terms_version"),o.get("terms"),o.get("monthly"),o.get("tax_label"),q.get("tax"),q.get("total"),
                q.get("units"),q.get("seats"),o.get("bank_name"),o.get("bank_account"),o.get("beneficiary"),code,q.get("kind"),q.get("effective_at"),id);
            if(placed==1){
                db.update("update commerce.orders set buyer_kind=?,phone=? where id=?",b.get("buyer_kind"),b.get("phone"),order);
                commerce.stamp(order);
                db.update("update commerce.quote set state='accepted',order_id=?,keep_units=?::jsonb,history=history||?::jsonb where id=?",
                    order,keep==null?null:write(keep),event(uid,"accepted","Khách chấp thuận"),id);
                db.update("insert into commerce.notice(workspace,event_key,title,order_id) values(?,?,'Đơn hàng đã tạo',?) on conflict do nothing",
                    wid,"order-"+order,order);
                return db.queryForMap("select * from commerce.orders where id=?",order);
            }
        }
        throw CommerceService.conflict("Chưa cấp được mã chuyển khoản. Vui lòng thử lại.");
    }
}
