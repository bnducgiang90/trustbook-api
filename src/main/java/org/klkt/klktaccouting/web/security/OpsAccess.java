package org.klkt.klktaccouting.web.security;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.klkt.klktaccouting.service.commerce.StaffService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;


import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Spec P4: who may use the staff area, with which roles, and an append-only log of every staff action.
 * Staff are rows in commerce.staff. ops_approver includes ops, sales_approver includes sales.
 * R4.4: every call also needs a pass from an email code, valid for 12 hours (cookie or X-Staff-Pass header).
 */
@Component
public class OpsAccess {
    public static final List<String> ROLES=List.of("admin","ops","ops_approver","sales","sales_approver","legal","finance");
    public static final String PASS_COOKIE="TrustBookStaff";
    public static final String PASS_HEADER="X-Staff-Pass";
    private final StaffService service;
    private final ObjectMapper mapper;
    private final int passHours;
    public OpsAccess(StaffService service,ObjectMapper mapper,@Value("${trustbook.staff.pass-hours:12}") int passHours){
        this.service=service;this.mapper=mapper;this.passHours=passHours;
    }
    public int passHours(){return passHours;}

    public static String uid(Map<String,Object> user){
        if(user==null || user.get("uid")==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return user.get("uid").toString();
    }
    /** The roles a person really has, with the roles each approver role includes. */
    public static Set<String> effective(Collection<String> roles){
        var out=new TreeSet<String>(roles);
        if(out.contains("ops_approver"))out.add("ops");
        if(out.contains("sales_approver"))out.add("sales");
        return out;
    }
    /** The staff row without the pass check: used to tell the staff area whether a code is needed. */
    public JsonNode lookup(String uid){
        var identity=service.identity(mapper.createObjectNode().put("uid",uid));
        if(identity.isMissingNode()) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Tài khoản không có quyền vào khu nội bộ.");
        var row=mapper.createObjectNode();
        row.put("user_id",uid);
        row.put("name",identity.path("name").asText(null));
        var roles=new ArrayList<String>();
        identity.path("roles").forEach(role -> roles.add(role.asText()));
        row.set("roles",mapper.valueToTree(effective(roles)));
        return row;
    }
    /** Any staff member with a valid pass. */
    public JsonNode operator(String uid){
        var row=lookup(uid);
        if(!verified(uid))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"staff_code");
        return row;
    }
    /** A staff member holding at least one of the roles. */
    public JsonNode require(String uid,String... any){
        var row=operator(uid);
        var mine=row.required("roles");
        for(String role:any)if(contains(mine,role))return row;
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Vai trò của bạn không làm được thao tác này.");
    }
    public String require(Map<String,Object> user,String... any){
        String uid=uid(user);
        require(uid,any);
        return uid;
    }
    public static boolean contains(JsonNode roles,String role) {
        for (var item:roles) if (role.equals(item.asText())) return true;
        return false;
    }
    public boolean has(String uid,String role){
        try { return contains(lookup(uid).required("roles"),role); }
        catch (ResponseStatusException denied) { return false; }
    }

    // R4.4: the pass from the email code.
    public static String digest(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    static String presented(HttpServletRequest request){
        if(request==null)return null;
        String header=request.getHeader(PASS_HEADER);
        if(header!=null && !header.isBlank())return header.strip();
        if(request.getCookies()!=null)for(Cookie c:request.getCookies())if(PASS_COOKIE.equals(c.getName()))return c.getValue();
        return null;
    }
    private static HttpServletRequest current(){
        var attributes=RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes s?s.getRequest():null;
    }
    public boolean verified(String uid){
        if(passHours<=0)return true;
        String pass=presented(current());
        if(pass==null || pass.length()<20 || pass.length()>200)return false;
        return service.verified(mapper.createObjectNode().put("uid",uid).put("digest",digest(pass))).asBoolean();
    }
}
