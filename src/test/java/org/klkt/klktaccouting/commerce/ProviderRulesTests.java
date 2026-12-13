package org.klkt.klktaccouting.commerce;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.ProviderRepository;
import org.klkt.klktaccouting.service.commerce.ProviderService;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProviderRulesTests {
    private final ObjectMapper mapper=new ObjectMapper();
    private final ProviderRepository db=mock(ProviderRepository.class);
    private final ProviderService service=new ProviderService(db,mapper);

    @Test void refusesInsecureLinksBeforeIssuing() throws Exception {
        var scope=mapper.createObjectNode();
        var rows=mapper.createArrayNode();
        rows.addObject().put("state","pending");
        when(db.lock(scope)).thenReturn(rows);
        var input=mapper.createObjectNode().put("state","issued").put("reference","sample")
                .put("issuedAt","2026-12-10T05:00:00Z").put("lookupUrl","http://example.test");
        assertThrows(CommerceProblem.class,()->service.confirm(scope,input));
        verify(db,never()).issue(any());
    }

    @Test void repeatedConfirmationHasNoSideEffects() throws Exception {
        var scope=mapper.createObjectNode();
        var rows=mapper.createArrayNode();
        rows.addObject().put("state","issued").put("reference","sample");
        when(db.lock(scope)).thenReturn(rows);
        var input=mapper.createObjectNode().put("state","issued").put("reference","sample");
        assertTrue(service.confirm(scope,input).isNull());
        assertThrows(CommerceProblem.class,()->service.confirm(scope,input.put("reference","different")));
        verify(db,never()).issue(any());
    }
}
