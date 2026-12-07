package org.klkt.klktaccouting.commerce;

import org.klkt.klktaccouting.commerce.mail.MailOutbox;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.sql.DataSource;
import java.util.*;

@RestController
@RequestMapping("/api/commerce")
public class CommerceInvites {
    private final JdbcTemplate db;
    private final MailOutbox outbox;
    public CommerceInvites(DataSource source,MailOutbox outbox){db=new JdbcTemplate(source);this.outbox=outbox;}
    public record Invite(String email,String role,String mst) {}
    @Transactional
    @PostMapping("/workspaces/{wid}/invitations")
    public Object invite(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@RequestBody Invite in) {
        String issuer=user.get("uid").toString(),email=Registration.email(in.email());
        if(in.role()==null || !Set.of("billing","viewer","member").contains(in.role())) throw CommerceService.bad("Vai trò không hợp lệ.");
        var limit=db.queryForList("""
            select w.seat_limit from commerce.workspace w join commerce.membership m on m.workspace=w.id
            where w.id=? and m.user_id=? and m.role='owner' and w.ends>now() for update of w
            """,wid,issuer);
        if(limit.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String mst=null;
        if("member".equals(in.role())){
            mst=in.mst();
            if(db.queryForList("""
                select 1 from commerce.unit u join portal_v2.unit_access a on a.mst=u.mst
                where u.mst=? and u.workspace=? and a.user_id=? and a.role='manager'
                """,mst,wid,issuer).isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if(db.queryForList("""
            select 1 from commerce.membership m join public.k_users u on m.user_id=u.u_id
            where m.workspace=? and lower(u.email)=?
            """,wid,email).size()>0)throw CommerceService.conflict("Người dùng đã là thành viên.");
        var prior=db.queryForList("select id,role,mst from commerce.invitation where workspace=? and email=? and accepted_at is null and expires>now()",wid,email);
        if(!prior.isEmpty()){
            var p=prior.get(0);
            if(Objects.equals(p.get("mst"),mst) && in.role().equals(p.get("role")))return Map.of("id",p.get("id"));
            throw CommerceService.conflict("Đã có lời mời khác cho email này.");
        }
        long used=db.queryForObject("""
            select (select count(*) from commerce.membership where workspace=?)
                 + (select count(*) from commerce.invitation where workspace=? and accepted_at is null and expires>now())
            """,Long.class,wid,wid);
        if(used>=CommerceService.number(limit.get(0),"seat_limit"))throw CommerceService.conflict("Đã đạt hạn mức người dùng.");
        UUID id=UUID.randomUUID();
        db.update("insert into commerce.invitation(id,workspace,email,role,mst,issuer) values(?,?,?,?,?,?)",id,wid,email,in.role(),mst,issuer);
        // E16: the invited person gets the link by mail as well.
        boolean mailed=outbox.enqueue("invite-"+id,"E16",email,Map.of("invitation",id.toString()),4,wid,null);
        return Map.of("id",id,"mailed",mailed);
    }
    @Transactional
    @PostMapping("/invitations/{id}/accept")
    public Object accept(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) {
        String uid=user.get("uid").toString();
        var rows=db.queryForList("""
            select i.* from commerce.invitation i join commerce.workspace w on w.id=i.workspace
            join public.k_users u on lower(u.email)=i.email and u.u_id=?
            join commerce.membership m on m.workspace=w.id and m.user_id=i.issuer and m.role='owner'
            where i.id=? and w.ends>now() and (i.expires>now() or i.accepted_by=?) for update of w,i
            """,uid,id,uid);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var i=rows.get(0);Object wid=i.get("workspace"),mst=i.get("mst");
        if(i.get("accepted_by")!=null){
            if(!uid.equals(i.get("accepted_by")))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            return Map.of("workspace",wid);
        }
        if(mst!=null){
            if(db.queryForList("select 1 from portal_v2.unit_access where mst=? and user_id=? and role='manager' for share",mst,i.get("issuer")).isEmpty())
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            db.update("insert into portal_v2.unit_access(mst,user_id,role) values(?,?,'accountant') on conflict do nothing",mst,uid);
        }
        db.update("insert into commerce.membership(workspace,user_id,role) values(?,?,?) on conflict do nothing",wid,uid,i.get("role"));
        db.update("update commerce.invitation set accepted_at=now(),accepted_by=? where id=?",uid,id);
        return Map.of("workspace",wid);
    }
}
