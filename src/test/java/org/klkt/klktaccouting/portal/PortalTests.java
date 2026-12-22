package org.klkt.klktaccouting.portal;

import java.util.Map;
import org.klkt.klktaccouting.controller.portal.PortalController;
import org.klkt.klktaccouting.service.portal.PortalView;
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
                LocalDate.of(2026,1,1),LocalDate.of(2026,12,31),"","",1,5,"","","","","","");
        assertEquals(((Number)fixture.get("documents")).longValue(),actual.required("total").longValue());
        assertEquals(Math.min(5,actual.required("total").longValue()),actual.required("rows").size());
    }

    @Test void everyViewRunsAgainstPostgresAndScopesAnEmptyTenant() throws Exception {
        var user = Map.<String,Object>of("tax_code", "test-empty-portal", "financialYear", 2025, "uid", "nobody");
        for (PortalView view : PortalView.values()) {
            // shared lists and catalogs are not scoped to a unit; menu counts always list every kind
            if (java.util.EnumSet.of(PortalView.PAYMENT_METHODS, PortalView.VOUCHER_KINDS, PortalView.TAXABLE_GOODS,
                    PortalView.VOUCHER_COUNTS).contains(view)) continue;
            var result = portal.read(user, view.name(), null, null, "", "", 1, 10,"","","","","","");
            assertEquals(2025, LocalDate.parse(result.required("from").asText()).getYear());
            assertEquals(view == PortalView.DASHBOARD ? 1 : 0, result.required("total").longValue(), view.name());
            if (view == PortalView.DASHBOARD) {
                result.required("rows").get(0).forEach(v -> assertTrue(v.isNull() || (v.isNumber() && v.longValue()==0)));
            } else {
                assertTrue(result.required("rows").isEmpty());
            }
        }
    }

    @Test void missingScopeAndUnknownViewsAreRejected() {
        assertThrows(ResponseStatusException.class, () -> portal.read(Map.of(), "units", null, null, "", "", 1, 20,"","","","","",""));
        assertThrows(ResponseStatusException.class, () -> portal.read(Map.of("tax_code","test"), "missing", null, null, "", "", 1, 20,"","","","","",""));
    }
}
