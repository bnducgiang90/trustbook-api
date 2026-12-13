package org.klkt.klktaccouting.commerce;

import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.exception.CommerceProblem;
import java.time.ZonedDateTime;
import static org.junit.jupiter.api.Assertions.*;

class CommerceRulesTests {
    @Test void calendarKeepsAnchorAfterFebruaryAndLeapDay(){
        var start=ZonedDateTime.of(2027,1,31,10,0,0,0,org.klkt.klktaccouting.core.time.SubscriptionCalendar.ZONE);
        var feb=org.klkt.klktaccouting.core.time.SubscriptionCalendar.periodEnd(start,31,1);
        assertEquals(28,feb.getDayOfMonth());
        assertEquals(start.plusMonths(2),org.klkt.klktaccouting.core.time.SubscriptionCalendar.periodEnd(feb,31,1));
        assertEquals(29,org.klkt.klktaccouting.core.time.SubscriptionCalendar.periodEnd(start.withYear(2028),31,1).getDayOfMonth());
    }
    @Test void quotesLockWholeDongAndRejectRemovedCycle(){
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        var orders=new org.klkt.klktaccouting.service.commerce.OrderService(null,null,mapper,72);
        var input=mapper.createObjectNode().put("monthly",499000).put("months",6).put("tax_bps",0);
        var six=orders.quote(input);
        assertEquals(149700,six.required("discount").longValue());
        assertEquals(0,six.required("tax").longValue());
        assertEquals(2844300,six.required("total").longValue());
        var twelve=orders.quote(input.put("months",12).put("tax_bps",1000));
        assertEquals(598800,twelve.required("discount").longValue());
        assertEquals(538920,twelve.required("tax").longValue());
        assertEquals(5928120,twelve.required("total").longValue());
        assertThrows(CommerceProblem.class,()->orders.quote(input.put("months",3)));
    }
    @Test void transferCodeMustBeSeparatedOnBothSides(){
        assertTrue(org.klkt.klktaccouting.service.commerce.SettlementService.CODE.matcher("TT: tb001234 / chi nhánh").find());
        for(String memo:new String[]{"TB001234X","ZTB001234","TB0012347","đTB001234","TB001234Đ"})
            assertFalse(org.klkt.klktaccouting.service.commerce.SettlementService.CODE.matcher(memo).find(),memo);
    }
}
