package org.klkt.klktaccouting.portal;

import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.sql.SQLException;
import java.time.YearMonth;
import java.util.*;

@RestController
@RequestMapping("/api/portal/access")
public class PortalUnits {
    private final IDatabaseExecutor database;
    private final UnitAccessChanges changes;
    public PortalUnits(IDatabaseExecutor database, UnitAccessChanges changes) { this.database=database; this.changes=changes; }

    @GetMapping("/units")
    public List<Map<String,Object>> units(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        var values=new LinkedHashMap<String,Object>();
        values.put("uid",user.get("uid")); values.put("home",user.getOrDefault("home_mst",user.get("tax_code")));
        return database.executeQuery("""
                select k.tax_code as mst,k.k_name as name,coalesce(a.role,'accountant') as role,coalesce(a.may_create_unit,false) as create_unit,
                  (select string_agg(y.namtc::text,',' order by y.namtc desc) from public.tbldmnamtaichinh y where y.mst=k.tax_code) as years, coalesce(c.mode,p.mode) mode,
                  exists(select from portal_v2.unit_access m where m.mst=k.tax_code and m.role='manager') as has_manager,
                  -- Vouchers of the unit go through preparer and reviewer once the unit is in the workflow.
                  exists(select from commerce.unit w where w.mst=k.tax_code) or exists(select from purchase.unit w where w.mst=k.tax_code) as uses_review
                from public.k_orgs k left join portal_v2.unit_profile p on p.mst=k.tax_code left join commerce.unit c on c.mst=k.tax_code
                left join portal_v2.unit_access a on a.mst=k.tax_code and a.user_id=?
                where (k.tax_code=? or a.user_id is not null) and k.tax_code not like 'TBUSR-%'
                order by k.k_name,k.tax_code
                """,values);
    }

    @GetMapping("/workload")
    public List<Map<String,Object>> workload(@RequestAttribute("user") Map<String,Object> user,
                                             @RequestParam YearMonth month) throws SQLException {
        var params = PortalActor.from(user).parameters();
        params.put("mst", user.getOrDefault("home_mst", user.get("tax_code")));
        params.put("first", month.atDay(1));
        params.put("last", month.atEndOfMonth());
        String query = """
                with input(home,uid,start_date,end_date) as (values (?::text,?::text,?::date,?::date)),
                permitted as (
                  select distinct k.tax_code mst,k.k_name name,i.uid,i.start_date,i.end_date
                  from public.k_orgs k cross join input i
                  where (k.tax_code=i.home or exists(select 1 from portal_v2.unit_access a where a.mst=k.tax_code and a.user_id=i.uid))
                    and exists(select 1 from public.tbldmnamtaichinh y where y.mst=k.tax_code and y.namtc=extract(year from i.start_date))
                )
                select p.mst,p.name,
                  (select count(*) from portal_v2.work_item w where w.mst=p.mst and w.owner_id=p.uid
                     and w.category='vouchers' and w.work_date between p.start_date and p.end_date
                     and coalesce(nullif(w.details->>'year',''),extract(year from p.start_date)::int::text)=extract(year from p.start_date)::int::text) drafts,
                  (with scope as (select p.mst,p.start_date,p.end_date) select count(*) from (%s) invoices) unlisted,
                  (with scope as (select p.mst,p.start_date,p.end_date) select count(*) from (%s) accounts where status='Chênh lệch') differences
                from permitted p order by p.name,p.mst
                """.formatted(PortalView.UNLISTED.query, PortalView.RECONCILIATION.query);
        return database.executeQuery(query, params);
    }

    @GetMapping("/people")
    public List<Map<String,Object>> people(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return database.executeQuery("""
                with scope(mst,uid) as (values(?::text,?::text))
                select u.username,u.fullname,u.email,coalesce(a.role,'accountant') as role,
                  coalesce(k.tax_code=s.mst,false) as home,
                  -- Spec P7: managers cannot change their own access or that of the subscription owner.
                  u.u_id=s.uid as self,
                  exists(select from commerce.unit c join commerce.membership o on o.workspace=c.workspace and o.role='owner'
                    where c.mst=s.mst and o.user_id=u.u_id) as owner,
                  -- Voucher workflow: null when not assigned, false for a preparer, true for a reviewer who posts.
                  m.reviewer as reviewer,
                  exists(select from portal_v2.voucher_signer g where g.mst=s.mst and g.uid=u.u_id) as signer
                from scope s cross join public.k_users u left join public.k_orgs k on k.u_id=u.org_u_id
                left join portal_v2.unit_access a on a.user_id=u.u_id and a.mst=s.mst
                left join purchase.member m on m.mst=s.mst and m.uid=u.u_id
                where (k.tax_code=s.mst or a.user_id is not null)
                and (u.u_id=s.uid or exists(select 1 from portal_v2.unit_access x where x.mst=s.mst and x.user_id=s.uid and x.role='manager'))
                order by u.username
                """,PortalActor.from(user).parameters());
    }

    // Months of a year with their state in the voucher workflow; a month without a row is not opened yet.
    @GetMapping("/periods")
    public List<Map<String,Object>> periods(@RequestAttribute("user") Map<String,Object> user,@RequestParam int year) throws SQLException {
        if(year<1900 || year>2200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var p=PortalActor.from(user).parameters();p.put("year",year);
        return database.executeQuery("""
                with scope(mst,uid,year) as (values(?::text,?::text,?::int))
                select to_char(p.month,'YYYY-MM') as month,p.is_open from scope s join purchase.period p on p.mst=s.mst
                where extract(year from p.month)=s.year order by p.month
                """,p);
    }

    static final String SELF_REFUSED="Bạn không thể tự thu hồi quyền của mình. Nhờ một quản trị khác, hoặc dùng Chuyển quyền quản trị.";
    static final String OWNER_REFUSED="Người này là chủ gói dịch vụ của đơn vị. Không thể thu hồi hoặc hạ quyền của chủ gói.";

    /**
     * Spec P7: checks before a manager changes the access of someone else. Returns the target user id.
     * Refuses changing oneself, and revoking or demoting the owner of the subscription the unit belongs to.
     */
    private String checkTarget(Map<String,Object> user,String username,boolean demote) throws SQLException {
        var p=new LinkedHashMap<String,Object>();
        p.put("username",Objects.toString(username,"").strip());
        var target=database.executeQuery("select u_id from public.k_users where username=?",p);
        if(target.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy người dùng này.");
        String targetId=String.valueOf(target.get(0).get("u_id"));
        if(targetId.equals(String.valueOf(user.get("uid")))) throw new ResponseStatusException(HttpStatus.CONFLICT,SELF_REFUSED);
        var scope=PortalActor.from(user).parameters();
        var manager=database.executeQuery("""
                with s(mst,uid) as (values(?::text,?::text))
                select 1 from s join portal_v2.unit_access a on a.mst=s.mst and a.user_id=s.uid and a.role='manager'
                """,scope);
        if(manager.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Chỉ quản trị đơn vị được cấp hoặc thu hồi quyền.");
        if(demote){
            var q=new LinkedHashMap<String,Object>();
            q.put("mst",PortalActor.from(user).mst());q.put("target",targetId);
            var owner=database.executeQuery("""
                    select 1 from commerce.unit c join commerce.membership m on m.workspace=c.workspace and m.role='owner'
                    where c.mst=? and m.user_id=?
                    """,q);
            if(!owner.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT,OWNER_REFUSED);
        }
        return targetId;
    }

    public record Grant(String username,String role) {}
    public record Profile(String mode) {}
    @PutMapping("/profile")
    public void setProfile(@RequestAttribute("user") Map<String,Object> user,@RequestBody Profile profile) throws SQLException {
        if(!Set.of("household","sme","enterprise","agency").contains(Objects.toString(profile.mode(),"")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var p=PortalActor.from(user).parameters();p.put("mode",profile.mode());
        int updated=database.executeNonQuery("""
                with s(mst,uid,mode) as (values(?::text,?::text,?::text))
                insert into portal_v2.unit_profile(mst,mode)
                select s.mst,s.mode from s join portal_v2.unit_access a on a.mst=s.mst and a.user_id=s.uid and a.role='manager'
                where not exists(select from commerce.unit c where c.mst=s.mst and c.mode<>s.mode)
                on conflict(mst) do update set mode=excluded.mode
                """,p);
        if(updated==0) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    @PutMapping("/people")
    public void grant(@RequestAttribute("user") Map<String,Object> user,@RequestBody Grant grant) throws SQLException {
        var p=PortalActor.from(user).parameters();
        if (grant.username()==null || !List.of("accountant","manager").contains(Objects.toString(grant.role(),""))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String targetId=checkTarget(user,grant.username(),!"manager".equals(grant.role()));
        String before=changes.roleOf(PortalActor.from(user).mst(),targetId);
        p.put("username",grant.username().strip());p.put("role",grant.role());
        int count=database.executeNonQuery("""
                with s(mst,uid,username,role) as (values(?::text,?::text,?::text,?::text))
                insert into portal_v2.unit_access(mst,user_id,role)
                select s.mst,u.u_id,s.role from s join public.k_users u on u.username=s.username and u.u_id<>s.uid
                join portal_v2.unit_access a on a.mst=s.mst and a.user_id=s.uid and a.role='manager'
                on conflict(mst,user_id) do update set role=excluded.role
                """,p);
        if(count!=1) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        // R7.5, R7.6: history line and mail to the person, only when something changed.
        if(!grant.role().equals(before))
            changes.record(PortalActor.from(user).mst(),String.valueOf(user.get("uid")),targetId,before==null?"grant":"change",before,grant.role());
    }
    @DeleteMapping("/people")
    public void revoke(@RequestAttribute("user") Map<String,Object> user,@RequestParam String username) throws SQLException {
        String targetId=checkTarget(user,username,true);
        String before=changes.roleOf(PortalActor.from(user).mst(),targetId);
        var p=PortalActor.from(user).parameters();p.put("username",username);
        // Someone who loses access to the unit also loses their voucher assignment there;
        // a user of the unit itself keeps it, since they stay an accountant of their own unit.
        var rows=database.executeQuery("""
                with s(mst,uid,username) as (values(?::text,?::text,?::text)),
                gone as (delete from portal_v2.unit_access g using s,public.k_users u,portal_v2.unit_access a
                  where a.mst=s.mst and a.user_id=s.uid and a.role='manager' and u.username=s.username and u.u_id<>s.uid
                  and g.mst=s.mst and g.user_id=u.u_id returning g.mst,g.user_id),
                lost as (select g.* from gone g where not exists(select from public.k_users u join public.k_orgs k on k.u_id=u.org_u_id
                  where u.u_id=g.user_id and k.tax_code=g.mst)),
                member as (delete from purchase.member m using lost l where m.mst=l.mst and m.uid=l.user_id),
                signer as (delete from portal_v2.voucher_signer v using lost l where v.mst=l.mst and v.uid=l.user_id)
                select count(*)::int as count from gone
                """,p);
        if(rows.isEmpty() || ((Number)rows.get(0).get("count")).intValue()!=1) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        changes.record(PortalActor.from(user).mst(),String.valueOf(user.get("uid")),targetId,"revoke",before,null);
    }

    public record NewUnit(String mst,String name,String email,int year) {}
    @PostMapping("/units")
    public void create(@RequestAttribute("user") Map<String,Object> user,@RequestBody NewUnit input) throws SQLException {
        if (input.mst()==null || !input.mst().matches("[0-9]{10}(-?[0-9]{3})?") || input.name()==null || input.name().isBlank() || input.name().length()>150
            || input.email()==null || !input.email().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") || input.year()<1900 || input.year()>2200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var p=PortalActor.from(user).parameters();p.put("new_mst",input.mst());p.put("name",input.name());p.put("email",input.email());p.put("year",input.year());
        var result=database.executeQuery("""
                with s(mst,uid,new_mst,name,email,year) as (values(?::text,?::text,?::text,?::text,?::text,?::int)),
                org as (insert into public.k_orgs(tax_code,k_name,email)
                  select s.new_mst,s.name,s.email from s join portal_v2.unit_access a on a.mst=s.mst and a.user_id=s.uid
                  where a.role='manager' and a.may_create_unit and not exists(select 1 from public.k_orgs k where k.tax_code=s.new_mst)
                  on conflict do nothing returning tax_code),
                grant_access as (insert into portal_v2.unit_access(mst,user_id,role)
                  select tax_code,uid,'manager' from org,s),
                init_year as (insert into public.tbldmnamtaichinh(mst,namtc,ten_namtc,trang_thai)
                  select tax_code,year,'Năm '||year,1 from org,s)
                select tax_code from org
                """,p);
        if(result.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT,"Đơn vị đã tồn tại hoặc chưa có quyền tạo.");
        // Spec P6: a new unit starts with the standard chart of accounts, currencies and a warehouse.
        var seed=new LinkedHashMap<String,Object>();
        seed.put("mst",input.mst());
        database.executeNonQuery("insert into portal_v2.unit_profile(mst,mode) values(?,'sme') on conflict(mst) do nothing",seed);
        seed.put("template",org.klkt.klktaccouting.commerce.BookEnrollment.CATALOG_TEMPLATE);
        seed.put("check",org.klkt.klktaccouting.commerce.BookEnrollment.CATALOG_TEMPLATE);
        database.executeQuery("""
                select public.sp_seed_unit_catalog(?,?,'portal-create') as added
                where exists(select from public.dm_template where code=? and state='published')
                """,seed);
    }
}
