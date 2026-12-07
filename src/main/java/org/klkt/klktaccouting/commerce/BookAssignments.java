package org.klkt.klktaccouting.commerce;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.sql.DataSource;
import java.time.YearMonth;
import java.util.*;

@RestController
@RequestMapping("/api/commerce/workspaces/{wid}/units/{mst}")
public class BookAssignments {
    private final JdbcTemplate db;
    public BookAssignments(DataSource source){db=new JdbcTemplate(source);}
    public record Assignment(String email,boolean reviewer,YearMonth month){}
    public record Period(YearMonth month,boolean locked){}
    private Map<String,Object> managed(UUID wid,String mst,Map<String,Object> user,YearMonth month){
        if(month==null)throw CommerceService.bad("Chọn kỳ kế toán.");
        var rows=db.queryForList("""
            select u.name,u.mode,u.opened from commerce.unit u join commerce.workspace w on w.id=u.workspace
            join portal_v2.unit_access a on a.mst=u.mst join public.tbldmnamtaichinh y on y.mst=u.mst
            where w.id=? and u.mst=? and a.user_id=? and a.role='manager' and w.ends>now() and y.namtc=? and y.trang_thai=1
            for share of w,u,a,y
            """,wid,mst,user.get("uid"),month.getYear());
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if(month.atEndOfMonth().isBefore(((java.sql.Date)rows.get(0).get("opened")).toLocalDate()))throw CommerceService.bad("Kỳ trước ngày mở sổ.");
        return rows.get(0);
    }
    @Transactional
    @PutMapping("/assignment")
    public void assign(@PathVariable UUID wid,@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,@RequestBody Assignment in){
        var unit=managed(wid,mst,user,in.month());
        if("household".equals(unit.get("mode")))throw CommerceService.bad("Hộ sử dụng sổ thu chi.");
        var target=db.queryForList("""
            select u.u_id from public.k_users u join portal_v2.unit_access a on a.user_id=u.u_id
            where lower(u.email)=? and a.mst=? for share of a
            """,Registration.email(in.email()),mst);
        if(target.size()!=1)throw CommerceService.bad("Chọn thành viên được phân công tại đơn vị.");
        db.update("insert into purchase.unit(mst,name) values(?,?) on conflict do nothing",mst,unit.get("name"));
        db.update("insert into purchase.period(mst,month) values(?,?) on conflict do nothing",mst,in.month().atDay(1));
        db.update("insert into purchase.member(uid,mst,reviewer) values(?,?,?) on conflict(uid,mst) do update set reviewer=excluded.reviewer",
            target.get(0).get("u_id"),mst,in.reviewer());
    }
    @Transactional
    @PutMapping("/period")
    public void period(@PathVariable UUID wid,@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,@RequestBody Period in){
        var unit=managed(wid,mst,user,in.month());
        if("household".equals(unit.get("mode")))
            db.update("insert into commerce.cash_period(mst,month,locked) values(?,?,?) on conflict(mst,month) do update set locked=excluded.locked",mst,in.month().atDay(1),in.locked());
        else if(db.update("update purchase.period set is_open=? where mst=? and month=?",!in.locked(),mst,in.month().atDay(1))==0)
            throw CommerceService.bad("Chưa phân công người xử lý trong kỳ.");
    }
}
