package org.klkt.klktaccouting.commerce;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.time.ZonedDateTime;
import static org.junit.jupiter.api.Assertions.*;

class CommerceRulesTests {
    @Test void calendarKeepsAnchorAfterFebruaryAndLeapDay(){
        var start=ZonedDateTime.of(2027,1,31,10,0,0,0,CommerceService.ZONE);
        var feb=CommerceService.periodEnd(start,31,1);
        assertEquals(28,feb.getDayOfMonth());
        assertEquals(start.plusMonths(2),CommerceService.periodEnd(feb,31,1));
        assertEquals(29,CommerceService.periodEnd(start.withYear(2028),31,1).getDayOfMonth());
    }
    @Test void quotesLockWholeDongAndRejectRemovedCycle(){
        assertEquals(new CommerceService.Quote(149700,0,2844300),CommerceService.quote(499000,6,0));
        assertEquals(new CommerceService.Quote(598800,538920,5928120),CommerceService.quote(499000,12,1000));
        assertThrows(ResponseStatusException.class,()->CommerceService.quote(499000,3,0));
    }
    @Test void transferCodeMustBeSeparatedOnBothSides(){
        assertTrue(CommerceService.CODE.matcher("TT: tb001234 / chi nhánh").find());
        for(String memo:new String[]{"TB001234X","ZTB001234","TB0012347","đTB001234","TB001234Đ"})
            assertFalse(CommerceService.CODE.matcher(memo).find(),memo);
    }
}
