package org.klkt.klktaccouting.commerce;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/commerce/cash/{mst}")
public class HouseholdCash {
    private final JdbcTemplate db;
    public HouseholdCash(DataSource source) { db = new JdbcTemplate(source); }
    public record Entry(UUID id, LocalDate day, String direction, long amount, String memo,UUID dueId) {}
    private Map<String,Object> access(String mst,Map<String,Object> user,boolean write) {
        var rows=db.queryForList("""
            select u.opened,w.ends,a.role from commerce.unit u join commerce.workspace w on w.id=u.workspace
            join portal_v2.unit_access a on a.mst=u.mst and a.user_id=?
            where u.mst=? and u.mode='household'
            """+(write?" for share of w,u,a":""),user.get("uid"),mst);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var row=rows.get(0);
        if(write && (!"manager".equals(row.get("role")) || !((Timestamp)row.get("ends")).toInstant().isAfter(Instant.now())))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return row;
    }
    @GetMapping
    public Object list(@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,@RequestParam YearMonth month){
        access(mst,user,false);
        var rows=db.queryForList("""
            select id,day,direction,amount,memo,created_at,actor from commerce.cash_entry
            where mst=? and day>=? and day<? order by day desc,created_at desc
            """,mst,month.atDay(1),month.plusMonths(1).atDay(1));
        return rows;
    }
    @Transactional
    @PostMapping
    public void record(@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,@RequestBody Entry e){
        var row=access(mst,user,true);
        if(e.id()==null || e.day()==null || e.direction()==null || !Set.of("receipt","expense").contains(e.direction())
            || e.amount()<=0 || e.amount()>1000000000000L || e.day().isBefore(((java.sql.Date)row.get("opened")).toLocalDate()))
            throw CommerceService.bad("Kiểm tra ngày mở sổ, loại phiếu và số tiền.");
        String memo=CommerceService.field(e.memo(),150);
        openPeriod(mst,e.day());
        if(e.dueId()!=null) {
            var dues=db.queryForList("select day,amount,direction from commerce.household_due where mst=? and id=? for update",mst,e.dueId());
            if(dues.isEmpty() || !e.direction().equals(dues.get(0).get("direction")) ||
                e.day().isBefore(((java.sql.Date)dues.get(0).get("day")).toLocalDate())) throw CommerceService.bad("Kiểm tra khoản công nợ và ngày thu chi.");
            long applied=db.queryForObject("select coalesce(sum(amount),0) from commerce.cash_entry where mst=? and due_id=? and id<>?",Long.class,mst,e.dueId(),e.id());
            if(applied+e.amount()>((Number)dues.get(0).get("amount")).longValue())throw CommerceService.conflict("Số thanh toán vượt số còn lại.");
        }
        var uid=user.get("uid").toString();
        if(db.update("insert into commerce.cash_entry(mst,id,day,direction,amount,memo,actor,due_id) values(?,?,?,?,?,?,?,?) on conflict do nothing",
            mst,e.id(),e.day(),e.direction(),e.amount(),memo,uid,e.dueId())==0 && db.queryForList("""
            select 1 from commerce.cash_entry where mst=? and id=? and day=? and direction=? and amount=? and memo=? and actor=? and due_id is not distinct from ?::uuid
            """,mst,e.id(),e.day(),e.direction(),e.amount(),memo,uid,e.dueId()).isEmpty()) throw CommerceService.conflict("Mã phiếu đã dùng.");
    }
    private void openPeriod(String mst,LocalDate day) {
        if(db.queryForList("select 1 from public.tbldmnamtaichinh where mst=? and namtc=? and trang_thai=1 for share",mst,day.getYear()).isEmpty())
            throw CommerceService.bad("Năm tài chính chưa mở.");
        var month=day.withDayOfMonth(1);
        db.update("insert into commerce.cash_period(mst,month) values(?,?) on conflict do nothing",mst,month);
        if(Boolean.TRUE.equals(db.queryForObject("select locked from commerce.cash_period where mst=? and month=? for share",Boolean.class,mst,month)))
            throw CommerceService.conflict("Kỳ thu chi đã khóa.");
    }
    public record Due(UUID id,LocalDate day,String direction,long amount,String partner){}
    @GetMapping("/dues")
    public Object dues(@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,@RequestParam YearMonth month){
        access(mst,user,false);
        return db.queryForList("""
            select d.id,d.day,d.direction,d.partner,d.amount,d.amount-coalesce(sum(c.amount),0) remaining
            from commerce.household_due d left join commerce.cash_entry c on c.mst=d.mst and c.due_id=d.id and c.day<?
            where d.mst=? and d.day<? group by d.mst,d.id order by d.day,d.partner
            """,month.plusMonths(1).atDay(1),mst,month.plusMonths(1).atDay(1));
    }
    @Transactional @PostMapping("/dues")
    public void due(@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,@RequestBody Due d){
        var unit=access(mst,user,true);
        if(d.id()==null || d.day()==null || d.day().isBefore(((java.sql.Date)unit.get("opened")).toLocalDate())
          || !Set.of("receipt","expense").contains(Objects.toString(d.direction(),"")) || d.amount()<=0 || d.amount()>1000000000000L)
            throw CommerceService.bad("Kiểm tra ngày, loại công nợ và giá trị.");
        openPeriod(mst,d.day());
        String partner=CommerceService.field(d.partner(),150),uid=user.get("uid").toString();
        if(db.update("insert into commerce.household_due(mst,id,day,direction,amount,partner,actor) values(?,?,?,?,?,?,?) on conflict do nothing",
          mst,d.id(),d.day(),d.direction(),d.amount(),partner,uid)==0 && db.queryForList("""
          select 1 from commerce.household_due where mst=? and id=? and day=? and direction=? and amount=? and partner=? and actor=?
          """,mst,d.id(),d.day(),d.direction(),d.amount(),partner,uid).isEmpty()) throw CommerceService.conflict("Mã công nợ đã dùng.");
    }
}
