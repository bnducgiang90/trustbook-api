package org.klkt.klktaccouting.commerce;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import javax.sql.DataSource;
import java.util.*;

@Component
public class SubscriptionAccess implements HandlerInterceptor {
    private final JdbcTemplate db;
    private final int exportDays;
    public SubscriptionAccess(DataSource source,@Value("${TRUSTBOOK_EXPORT_DAYS:30}") int exportDays){
        this.db=new JdbcTemplate(source); this.exportDays=exportDays;
        if(exportDays<0)throw new IllegalArgumentException("TRUSTBOOK_EXPORT_DAYS must be non-negative");
    }
    public void check(String mst,boolean write){
        var state=db.queryForList("""
            select w.ends<=now() as expired,w.ends+(? * interval '1 day')<=now() as archived,u.read_only
            from commerce.unit u join commerce.workspace w on w.id=u.workspace where u.mst=?
            """,exportDays,mst);
        if(!state.isEmpty() && Boolean.TRUE.equals(state.get(0).get(write?"expired":"archived")))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,write?"Gói đã hết hạn.":"Đã hết thời gian truy cập sổ.");
        // G02: a unit left outside the kept list after a downgrade can be read and exported, not written.
        if(write && !state.isEmpty() && Boolean.TRUE.equals(state.get(0).get("read_only")))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Đơn vị đang ở chế độ chỉ đọc vì vượt hạn mức của gói hiện tại.");
    }
    @Override public boolean preHandle(HttpServletRequest req,HttpServletResponse res,Object handler){
        if(!(req.getAttribute("user") instanceof Map<?,?> user))return true;
        String path=req.getServletPath(),method=req.getMethod();
        if(path.equals("/api/portal/access/units") && method.equals("GET"))return true;
        // Spec P13: the customer bell is about the person, not one unit.
        if(path.equals("/api/portal/notices") || path.startsWith("/api/portal/notices/"))return true;
        Object mst=user.get("tax_code");
        if(req.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?,?> params && params.containsKey("mst"))mst=params.get("mst");
        if(path.startsWith("/api/purchases/") && mst!=null && !Objects.equals(mst,user.get("tax_code")) &&
            Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from commerce.unit where mst=?) and
                    not exists(select 1 from portal_v2.unit_access where mst=? and user_id=?)
                """,Boolean.class,mst,mst,user.get("uid")))){
            org.klkt.klktaccouting.portal.AccessAudit.record("deny",user.get("uid"),user.get("home_mst"),mst,method,path,"purchase_unit_access");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        boolean read=Set.of("GET","HEAD","OPTIONS").contains(method) || (method.equals("POST") &&
            (Set.of("/api/dm/search","/api/dm/get-list","/api/dm/taikhoan-chitiet/get-balance","/api/core/get-list-data").contains(path) || path.startsWith("/api/cate/search/")));
        if(mst!=null){
            try{check(mst.toString(),!read);}
            catch(ResponseStatusException denied){
                // G19: subscription refusals (expired, archived, read-only unit) are access decisions too.
                org.klkt.klktaccouting.portal.AccessAudit.record("deny",user.get("uid"),user.get("home_mst"),mst,method,path,denied.getReason());
                throw denied;
            }
        }
        return true;
    }
}
