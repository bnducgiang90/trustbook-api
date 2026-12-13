package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.service.commerce.StaffService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
@Transactional
class StaffDataTests {
    @Autowired StaffService staff;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    @Test void rolesAndNotificationsAreTransactional() throws Exception {
        String target=jdbc.queryForObject("select u_id from public.k_users order by id limit 1",String.class);
        String email="role-lab@example.test";
        jdbc.update("update public.k_users set email=? where u_id=?",email,target);
        var params=mapper.createObjectNode().put("uid","lab-admin").put("email",email);
        params.putArray("roles").add("legal");
        assertEquals(target,staff.save(params).path("userId").asText());
        staff.save(params);
        assertEquals("legal",staff.identity(mapper.createObjectNode().put("uid",target)).at("/roles/0").asText());
        assertTrue(staff.list(params).path("staff").isArray());
        assertTrue(staff.remove(params.put("target",target)).required("removed").asBoolean());
        assertEquals(2,jdbc.queryForObject("select count(*) from commerce.mail_outbox where recipient=? and template='I03'",Integer.class,email));
        assertEquals(3,jdbc.queryForObject("select count(*) from commerce.ops_log where ref=? and actor='lab-admin'",Integer.class,target));
    }

    @Test void cannotDemoteOnlyAdmin() {
        String uid=jdbc.queryForObject("select u_id from public.k_users order by id limit 1",String.class);
        jdbc.update("update public.k_users set email='last-admin@example.test' where u_id=?",uid);
        jdbc.update("insert into commerce.staff(user_id,name,roles) values(?,'Admin',array['admin'])",uid);
        var params=mapper.createObjectNode().put("uid",uid).put("email","last-admin@example.test");
        params.putArray("roles").add("legal");
        assertEquals("TB409",assertThrows(SQLException.class,()->staff.save(params)).getSQLState());
    }

    @Test void loadsCustomerChildren() throws Exception {
        UUID wid=UUID.randomUUID();
        jdbc.update("insert into commerce.workspace(id,name) values(?,'Lab lookup')",wid);
        var rows=staff.customers(mapper.createObjectNode().put("pattern","%lab lookup%"));
        assertEquals(wid.toString(),rows.at("/0/id").asText());
        for(String key : new String[]{"orders","units","requests"}) assertTrue(rows.get(0).required(key).isArray());
    }
}
