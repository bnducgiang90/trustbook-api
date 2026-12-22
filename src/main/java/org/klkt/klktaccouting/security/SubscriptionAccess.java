package org.klkt.klktaccouting.security;

import org.klkt.klktaccouting.exception.CodedStatusException;
import org.klkt.klktaccouting.service.portal.BookAccessService;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.sql.SQLException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.*;

@Component
public class SubscriptionAccess implements HandlerInterceptor {
    private final BookAccessService access;

    public SubscriptionAccess(BookAccessService access) {
        this.access = access;
    }

    public void check(String mst, boolean write) {
        try {
            var result = access.book(JsonNodeFactory.instance.objectNode().put("mst",mst).put("write",write));
            if (result.has("error")) {
                throw new CodedStatusException(HttpStatus.FORBIDDEN,
                        result.path("code").asText("book_access_denied"), result.get("error").asText());
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Subscription lookup failed", e);
        }
    }

    @Override public boolean preHandle(HttpServletRequest req,HttpServletResponse res,Object handler) throws SQLException {
        if(!(req.getAttribute("user") instanceof Map<?,?> user))return true;
        String path=req.getServletPath(),method=req.getMethod();
        if(path.equals("/api/portal/access/units") && method.equals("GET"))return true;
        // Spec P13: the customer bell is about the person, not one unit.
        if(path.equals("/api/portal/notices") || path.startsWith("/api/portal/notices/"))return true;
        Object mst=user.get("tax_code");
        if(req.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?,?> params && params.containsKey("mst"))mst=params.get("mst");
        if(path.startsWith("/api/purchases/") && mst!=null && !Objects.equals(mst,user.get("tax_code")) &&
            access.purchase(JsonNodeFactory.instance.objectNode().put("mst",mst.toString())
                    .put("uid",Objects.toString(user.get("uid"),null))).booleanValue()) {
            AccessAudit.record("deny",user.get("uid"),user.get("home_mst"),mst,method,path,"purchase_unit_access");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        boolean read=Set.of("GET","HEAD","OPTIONS").contains(method) || (method.equals("POST") &&
            (Set.of("/api/dm/search","/api/dm/get-list","/api/dm/taikhoan-chitiet/get-balance","/api/core/get-list-data","/api/portal/partner-merges/preview").contains(path) || path.startsWith("/api/cate/search/")));
        if(mst!=null){
            try{check(mst.toString(),!read);}
            catch(ResponseStatusException denied){
                // G19: subscription refusals (expired, archived, read-only unit) are access decisions too.
                AccessAudit.record("deny",user.get("uid"),user.get("home_mst"),mst,method,path,denied.getReason());
                throw denied;
            }
        }
        return true;
    }
}
