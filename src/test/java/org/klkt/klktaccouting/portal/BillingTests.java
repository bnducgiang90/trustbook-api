package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.service.commerce.BillingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.sql.SQLException;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
@Transactional
class BillingTests {
    @Autowired BillingService service;
    @Autowired org.klkt.klktaccouting.service.commerce.OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    @Test void distinguishesOwnerMemberAndOutsider() throws Exception {
        var params=mapper.createObjectNode().put("uid","lab-owner").put("name"," Lab ");
        String id=service.create(params).required("id").asText();
        params.put("wid",id);
        assertEquals("Lab",service.spaces(params).at("/0/name").asText());
        var result=service.billing(params);
        assertEquals(1,result.at("/usage/seats").asInt());
        assertTrue(result.required("readUntil").isNull());
        assertTrue(result.required("profile").isNull());
        assertEquals(0,service.mark(params).required("unread").asInt());
        assertTrue(service.billing(params).required("readUntil").isTextual());
        jdbc.update("insert into commerce.membership values(?,'lab-reader','member')",UUID.fromString(id));
        var limited=service.billing(params.put("uid","lab-reader"));
        assertEquals(4,limited.size());
        assertFalse(limited.required("trial").asBoolean());
        assertTrue(limited.required("orders").isEmpty());
        assertFalse(limited.has("mails"));
        assertEquals("TB404",assertThrows(SQLException.class,()->service.billing(params.put("uid","outside"))).getSQLState());
    }

    @Test void ordersAreIdempotentAndPreserveWholeDong() throws Exception {
        jdbc.update("""
                insert into commerce.offer(plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,
                    bank_name,bank_account,beneficiary,enabled,effective_from)
                values('Basic','lab-order',499000,'Lab',1000,2,3,'v1','Sample','Lab','LAB001','Lab',true,now()-interval '1 day')
                """);
        var scope=mapper.createObjectNode().put("uid","lab-owner").put("name","Lab");
        scope.set("wid",service.create(scope).get("id"));
        var input=mapper.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("consent",true)
                .put("buyer","Lab").put("buyerKind","person").put("address","Lab").put("email","lab@example.test")
                .put("plan","Basic").put("version","lab-order").put("termsVersion","v1").put("months",12)
                .put("total",5928120).put("phone","0900000000");
        var first=orders.place(scope,input);
        assertEquals(first,orders.place(scope,input));
        assertEquals(538920,first.get("tax").longValue());
        assertEquals(1,service.pending(scope).size());
        assertEquals("Lab",service.billing(scope).at("/profile/buyer_name").asText());
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class,()->orders.place(scope,input.put("total",1)));
    }

    @Test void catalogAndUnmanagedStatus() throws Exception {
        var params=mapper.createObjectNode().put("uid","lab-owner").put("mst","9900000001");
        assertFalse(service.status(params).required("managed").asBoolean());
        assertTrue(service.pending(params).isEmpty());
        jdbc.update("""
                insert into commerce.offer(plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,
                    bank_name,bank_account,beneficiary,enabled,effective_from)
                values('Mini','lab-v1',100,'Lab',0,1,1,'lab-terms','Lab only','Lab','LAB001','Lab',true,now()-interval '1 day')
                """);
        var catalog=service.catalog(params);
        assertFalse(catalog.isEmpty());
        params.set("version",catalog.get(0).required("terms_version"));
        assertEquals(params.get("version"),service.terms(params).required("terms_version"));
    }
}
