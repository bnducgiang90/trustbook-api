package org.klkt.klktaccouting.portal;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PortalTests {
    @Autowired PortalController portal;
    @Autowired IDatabaseExecutor database;

    @Test void documentTotalMatchesAnIndependentDatabaseQuery() throws Exception {
        var expected=database.executeQuery("""
                select k.tax_code, count(h.id) as documents from public.k_orgs k
                left join public.tblchungtu_hdr h on h.mst=k.tax_code and h.ngay_ct>=date '2026-01-01' and h.ngay_ct<date '2027-01-01'
                group by k.tax_code order by count(h.id) desc,k.tax_code limit 1
                """,Map.of());
        org.junit.jupiter.api.Assumptions.assumeFalse(expected.isEmpty());
        var fixture=expected.get(0);
        var actual=portal.read(Map.of("tax_code",fixture.get("tax_code")), "documents",
                LocalDate.of(2026,1,1),LocalDate.of(2026,12,31),"","",1,5);
        assertEquals(((Number)fixture.get("documents")).longValue(),actual.total());
        assertEquals(Math.min(5,actual.total()),actual.rows().size());
    }

    @Test void everyViewRunsAgainstPostgresAndScopesAnEmptyTenant() throws Exception {
        var user = Map.<String,Object>of("tax_code", "test-empty-portal", "financialYear", 2025);
        for (PortalView view : PortalView.values()) {
            if (view == PortalView.PAYMENT_METHODS) continue; // shared list, not scoped to a unit
            var result = portal.read(user, view.name(), null, null, "", "", 1, 10);
            assertEquals(2025, result.from().getYear());
            assertEquals(view == PortalView.DASHBOARD ? 1 : 0, result.total(), view.name());
            if (view == PortalView.DASHBOARD) {
                assertTrue(result.rows().get(0).values().stream().allMatch(v -> v==null || ((Number)v).longValue() == 0));
            } else {
                assertTrue(result.rows().isEmpty());
            }
        }
    }

    @Test void missingScopeAndUnknownViewsAreRejected() {
        assertThrows(ResponseStatusException.class, () -> portal.read(Map.of(), "units", null, null, "", "", 1, 20));
        assertThrows(ResponseStatusException.class, () -> portal.read(Map.of("tax_code","test"), "missing", null, null, "", "", 1, 20));
    }
}
