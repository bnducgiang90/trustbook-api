package org.klkt.klktaccouting.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.klkt.klktaccouting.exception.CodedStatusException;
import org.klkt.klktaccouting.portal.ScratchDatabaseTest;
import org.klkt.klktaccouting.repository.catalog.CateRepository;
import org.klkt.klktaccouting.repository.portal.BookAccessRepository;
import org.klkt.klktaccouting.repository.portal.PortalActionRepository;
import org.klkt.klktaccouting.security.SubscriptionAccess;
import org.klkt.klktaccouting.service.catalog.CateService;
import org.klkt.klktaccouting.service.portal.BookAccessService;
import org.klkt.klktaccouting.service.portal.CatalogGuard;
import org.klkt.klktaccouting.service.portal.PortalActionService;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerSearchTests {
    private final ObjectMapper mapper = new ObjectMapper();
    private final CateRepository repository = mock(CateRepository.class);
    private final CateService service = new CateService(repository, mock(CatalogGuard.class), mapper);
    private final JsonNode user = mapper.createObjectNode().put("tax_code", "001");
    private final TextNode search = TextNode.valueOf("search");

    @ParameterizedTest
    @ValueSource(strings = {"tbldmnhacungcap", "tbldmkhachhang"})
    void serverScopeAndBoundedPagination(String table) throws Exception {
        var input = mapper.createObjectNode().put("table_code", table).put("mst", "002")
                .put("page", "bad").put("pageSize", " ").put("size", 501);
        input.putObject("user").put("tax_code", "002");
        var original = input.deepCopy();
        var rows = mapper.createArrayNode();
        rows.addObject().put("total", 12);
        when(repository.partnerSearch(any())).thenReturn(rows);
        var result = service.read(user, input, search);
        assertEquals("000", result.path("error_code").asText());
        assertEquals(12, result.at("/data/total").asInt());
        assertEquals(rows, result.at("/data/items"));
        assertEquals(original, input);
        var params = ArgumentCaptor.forClass(JsonNode.class);
        verify(repository).partnerSearch(params.capture());
        var sent = params.getValue();
        assertEquals(user, sent.get("user"));
        assertFalse(sent.has("mst"));
        assertEquals(1, sent.get("page").intValue());
        assertEquals(500, sent.get("pageSize").intValue());
    }

    @Test void invalidSizeDefaultsAndOtherCatalogsKeepTheirOriginalPayload() throws Exception {
        var input = mapper.createObjectNode().put("table_code", "tbldmkhachhang")
                .put("page", " 2 ").put("pageSize", "invalid").put("size", 5);
        when(repository.partnerSearch(any())).thenReturn(mapper.createArrayNode());
        assertEquals(0, service.read(user, input, search).at("/data/total").intValue());
        verify(repository).partnerSearch(input.deepCopy().put("page", 2).put("pageSize", 10).set("user", user));
        when(repository.search(any())).thenReturn(mapper.createArrayNode());
        input.put("table_code", "tbldmtaisan").put("mst", "legacy");
        var openingState = mapper.createArrayNode();
        openingState.addObject().put("editable", true);
        when(repository.assetOpeningState(any())).thenReturn(openingState);
        service.read(user, input, search);
        verify(repository).search(input.deepCopy().set("user", user));
    }

    @Test void discoveryUsesConfiguredWindowWithoutChangingContext() throws Exception {
        var actions = mock(PortalActionRepository.class);
        assertThrows(IllegalArgumentException.class, () -> new PortalActionService(actions, mapper, -1));
        var context = mapper.createObjectNode().put("home", "001").put("exportDays", 30);
        new PortalActionService(actions, mapper, 0).units(context);
        verify(actions).units(context.deepCopy().put("exportDays", 0));
        assertEquals(30, context.get("exportDays").intValue());
    }

    @Test void archivedOverridesExpiryAndReadOnlyForBothOperations() throws Exception {
        var books = mock(BookAccessRepository.class);
        var access = new SubscriptionAccess(new BookAccessService(books, 7));
        var rows = mapper.createArrayNode();
        var flags = rows.addObject().put("archived", true).put("expired", true).put("read_only", true);
        when(books.book(any())).thenReturn(rows);
        for (boolean write : new boolean[]{false, true}) {
            var denied = assertThrows(CodedStatusException.class, () -> access.check("001", write));
            assertEquals(403, denied.getStatusCode().value());
            assertEquals("book_access_archived", denied.code());
            assertEquals("Đã hết thời gian truy cập sổ.", denied.getReason());
            verify(books).book(mapper.createObjectNode().put("mst", "001").put("write", write).put("exportDays", 7));
        }
        flags.put("archived", false);
        access.check("001", false);
        assertEquals("book_subscription_expired", assertThrows(CodedStatusException.class,
                () -> access.check("001", true)).code());
        flags.put("expired", false);
        access.check("001", false);
        assertEquals("book_read_only", assertThrows(CodedStatusException.class,
                () -> access.check("001", true)).code());
        flags.put("read_only", false);
        access.check("001", true);
    }

    @Test void legacyDenialHasFallbackCode() throws Exception {
        var books = mock(BookAccessService.class);
        when(books.book(any())).thenReturn(mapper.createObjectNode().put("error", "denied"));
        assertEquals("book_access_denied", assertThrows(CodedStatusException.class,
                () -> new SubscriptionAccess(books).check("001", false)).code());
    }
}

@ScratchDatabaseTest
@Transactional
class PartnerSearchDatabaseTests {
    @Autowired JdbcTemplate jdbc;
    @Autowired CateService service;
    @Autowired CateRepository repository;
    @Autowired ObjectMapper mapper;

    @ParameterizedTest
    @ValueSource(strings = {"tbldmnhacungcap", "tbldmkhachhang"})
    void literalSearchLegacyFiltersAndTenantIsolation(String table) throws Exception {
        // Both old table codes read the common catalogue and differ only by role.
        String role = "tbldmkhachhang".equals(table) ? "khach_hang" : "nha_cungcap";
        jdbc.update("insert into public.tblkhachhang_nhacungcap(id,mst,mst_kh_ncc,ten_congty,trang_thai," + role
                + ",updated_by) values " +
                "('B102','9900099901','00992','Công ty ABC',0,true,'test'),('B101','9900099901','00991',?,1,true,'test')," +
                "('B103','9900099902','00993','Công ty ABC',1,true,'test')", "Công ty %_\\");
        var user = mapper.createObjectNode().put("tax_code", "9900099901");
        var input = mapper.createObjectNode().put("table_code", table).put("mst", "9900099902")
                .put("keyword", "Công ty").put("size", 1);
        var search = TextNode.valueOf("search");
        var first = service.read(user, input, search).path("data");
        assertEquals(2, first.get("total").intValue());
        assertEquals("B101", first.at("/items/0/id").asText());
        assertEquals("B102", service.read(user, input.put("page", 2), search).at("/data/items/0/id").asText());
        assertTrue(repository.partnerSearch(input).isEmpty());
        input.set("user", user);
        input.put("size", "bad").put("page", "bad").put("trang_thai", "bad");
        assertEquals(2, repository.partnerSearch(input).size());
        for (String literal : new String[]{"%", "_", "\\", "00991", "Công ty %_\\"}) {
            var rows = repository.partnerSearch(input.put("keyword", literal));
            assertEquals(1, rows.size());
            assertEquals("B101", rows.get(0).get("id").asText());
        }
        input.put("keyword", "").put("search", "ABC");
        assertEquals(1, repository.partnerSearch(input).size());
        input.remove("search");
        input.put("mst_kh_ncc", "Công").put("ten_congty", "Công");
        assertEquals(2, repository.partnerSearch(input).size());
        input.put("trang_thai", " 0 ");
        assertEquals("B102", repository.partnerSearch(input).get(0).get("id").asText());
        input.putNull("trang_thai").put("mst_kh_ncc", "00991").put("ten_congty", "ABC");
        assertTrue(repository.partnerSearch(input).isEmpty());
        input.remove("mst_kh_ncc");
        assertEquals(1, repository.partnerSearch(input).size());
    }
}
