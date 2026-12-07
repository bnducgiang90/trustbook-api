package org.klkt.klktaccouting.commerce;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.util.Map;

/**
 * BA spec G12: who may use the operations console, and an append-only log of every operator action.
 * Operators are rows in commerce.operator; can_approve marks the second person for money-related steps.
 */
@Component
public class OpsAccess {
    private final JdbcTemplate db;
    public OpsAccess(DataSource source){db=new JdbcTemplate(source);}

    public static String uid(Map<String,Object> user){
        if(user==null || user.get("uid")==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return user.get("uid").toString();
    }
    public Map<String,Object> operator(String uid){
        var rows=db.queryForList("select user_id,name,can_approve from commerce.operator where user_id=?",uid);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Tài khoản không có quyền vận hành.");
        return rows.get(0);
    }
    public void approver(String uid){
        if(!Boolean.TRUE.equals(operator(uid).get("can_approve")))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Thao tác này cần người có quyền duyệt.");
    }
    public void log(String actor,String action,String ref,String detailJson){
        db.update("insert into commerce.ops_log(actor,action,ref,detail) values(?,?,?,?::jsonb)",actor,action,ref,detailJson==null?"{}":detailJson);
    }
}
