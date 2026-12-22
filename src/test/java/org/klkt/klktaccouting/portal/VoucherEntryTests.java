package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.voucher.VoucherErrors;
import org.klkt.klktaccouting.repository.catalog.CateRepository;
import org.klkt.klktaccouting.repository.portal.PortalReadRepository;
import org.klkt.klktaccouting.repository.portal.VoucherRepository;
import org.klkt.klktaccouting.repository.portal.VoucherSettingRepository;
import org.klkt.klktaccouting.service.catalog.CateService;
import org.klkt.klktaccouting.service.portal.PortalReadService;
import org.klkt.klktaccouting.service.portal.VoucherService;
import org.klkt.klktaccouting.service.portal.VoucherSettingService;
import org.mockito.ArgumentCaptor;

import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** FEAT-VOUCHER-ENTRY-01 rules that live in Java: what is forwarded, refused and answered. */
class VoucherEntryTests {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final ObjectNode user = json.createObjectNode().put("tax_code", "001").put("uid", "u");

    private ObjectNode context() {
        return json.createObjectNode().put("mst", "001").put("uid", "u").put("year", "2026");
    }

    @Test void employeesGoToTheirOwnProceduresForTheSessionUnit() throws Exception {
        var repository = mock(CateRepository.class);
        var catalog = new CateService(repository, null, json);
        var upsert = json.getNodeFactory().textNode("upsert");
        var input = json.createObjectNode().put("table_code", "tbldmcanbo_141").put("mst", "spoofed").put("ma", "NV1")
                .put("ten", "An").put("is_new", true);
        for (var outcome : new String[][]{{"ok", "000"}, {"duplicate", "409"}, {"missing", "400"}}) {
            var rows = json.createArrayNode();
            rows.addObject().put("outcome", outcome[0]);
            when(repository.employeeSave(any())).thenReturn(rows);
            assertEquals(outcome[1], catalog.write(user, input, upsert).path("errorCode").asText(), outcome[0]);
        }
        var sent = ArgumentCaptor.forClass(JsonNode.class);
        verify(repository, atLeastOnce()).employeeSave(sent.capture());
        assertEquals("001", sent.getValue().path("user").path("tax_code").asText());
        assertFalse(sent.getValue().has("mst"));
        assertEquals("400", catalog.write(user, input, json.getNodeFactory().textNode("status")).path("errorCode").asText());
        assertEquals("400", catalog.write(user, input.deepCopy().put("is_new", "yes"), upsert).path("errorCode").asText());
        verify(repository, never()).upsert(any());
        verify(repository, never()).status(any());
    }

    @Test void bankAccountsAreActiveUnlessSaidOtherwise() throws Exception {
        var repository = mock(CateRepository.class);
        when(repository.partnerSave(any()))
                .thenReturn(json.createArrayNode().add(json.createObjectNode().put("outcome", "ok").put("id", "C1")));
        var catalog = new CateService(repository, null, json);
        var input = json.createObjectNode().put("table_code", "tbldmkhachhang").put("mst_kh_ncc", "0123456789");
        var banks = input.putArray("bank_accounts");
        banks.addObject().put("code", "001");
        banks.addObject().put("code", "002").put("active", false);
        var upsert = json.getNodeFactory().textNode("upsert");
        assertEquals("000", catalog.write(user, input, upsert).path("errorCode").asText());
        var sent = ArgumentCaptor.forClass(JsonNode.class);
        verify(repository).syncPartnerProfile(sent.capture());
        assertTrue(sent.getValue().path("bank_accounts").get(0).path("active").asBoolean());
        assertFalse(sent.getValue().path("bank_accounts").get(1).path("active").asBoolean());
        ((ObjectNode) banks.get(0)).put("active", "no");
        assertEquals("400", catalog.write(user, input, upsert).path("errorCode").asText());
    }

    @Test void settingsTakeOnlyTheFourFieldsFromTheClient() throws Exception {
        var repository = mock(VoucherSettingRepository.class);
        var rows = json.createArrayNode();
        rows.addObject().put("version", 1);
        when(repository.save(any())).thenReturn(rows);
        var service = new VoucherSettingService(repository);
        var input = json.createObjectNode().put("numbering", "on_create").put("overstock", "warn")
                .put("pending_invoice", false).put("version", 0).put("mst", "spoofed").put("uid", "spoofed");
        service.save(context(), input);
        var sent = ArgumentCaptor.forClass(JsonNode.class);
        verify(repository).save(sent.capture());
        assertEquals("001", sent.getValue().path("mst").asText());
        assertEquals("u", sent.getValue().path("uid").asText());
        for (String field : new String[]{"numbering", "overstock", "pending_invoice", "version"}) {
            var broken = input.deepCopy();
            broken.remove(field);
            assertThrows(IllegalArgumentException.class, () -> service.save(context(), broken), field);
        }
        assertThrows(IllegalArgumentException.class, () -> service.save(context(), input.deepCopy().put("version", "1")));
    }

    @Test void listFiltersOutsideTheContractAreRefused() throws Exception {
        var repository = mock(PortalReadRepository.class);
        var service = new PortalReadService(repository, json);
        var scope = json.createObjectNode().put("tax_code", "001").put("uid", "u").put("financialYear", "2026");
        for (String[] filter : new String[][]{{"kind", "x"}, {"approval", "done"}, {"posting", "x"}, {"invoice", "x"}}) {
            var query = json.createObjectNode().put("view", "voucher_list").put("page", 1).put("size", 25).put(filter[0], filter[1]);
            assertEquals("filter", service.read(scope, query).path("error").asText(), filter[0]);
        }
        verifyNoInteractions(repository);
    }

    @Test void stockReportsNeedTheSessionUser() throws Exception {
        var repository = mock(PortalReadRepository.class);
        var service = new PortalReadService(repository, json);
        var scope = json.createObjectNode().put("tax_code", "001").put("financialYear", "2026");
        for (String view : new String[]{"dashboard", "warehouses", "items", "stock", "inventory"}) {
            var query = json.createObjectNode().put("view", view).put("page", 1).put("size", 25);
            assertEquals("scope", service.read(scope, query).path("error").asText(), view);
        }
        verifyNoInteractions(repository);
    }

    @Test void databaseErrorsKeepTheMessageAndGetACode() throws Exception {
        var advice = new VoucherErrors();
        for (String[] expected : new String[][]{{"V0400", "400", "validation_failed"}, {"22023", "400", "validation_failed"},
                {"V0403", "403", "not_allowed"}, {"V0404", "404", "not_found"}, {"V0409", "409", "version_conflict"},
                {"TBLCK", "409", "period_locked"}}) {
            var response = advice.database(new SQLException("x", expected[0]));
            assertEquals(Integer.parseInt(expected[1]), response.getStatusCode().value(), expected[0]);
            assertEquals(expected[2], response.getBody().path("code").asText(), expected[0]);
            assertTrue(response.getBody().path("errors").isArray());
            assertTrue(response.getBody().path("message").isTextual());
        }
        // Any other state is not a voucher rule: a general 500, never a rethrow that surfaced as 401 (BUG-09).
        var fault = advice.database(new SQLException("connection refused by host", "08006"));
        assertEquals(500, fault.getStatusCode().value());
        assertFalse(fault.getBody().toString().contains("refused"));
    }

    @Test void transferIsAllowedButACashPaymentStillCreditsCash() throws Exception {
        var repository = mock(VoucherRepository.class);
        var rows = json.createArrayNode();
        rows.addObject().put("state", "pending");
        when(repository.submit(any())).thenReturn(rows);
        var service = new VoucherService(json, repository);
        var input = json.createObjectNode().put("kind", "phieuchitienmat").put("title", "Pay")
                .put("id", UUID.randomUUID().toString()).put("day", "2026-01-02").put("version", 3);
        var payload = input.putObject("payload");
        payload.putObject("header").put("hinhThucTT", "CK");
        var line = payload.putArray("entries").addObject().put("debit", "331").put("credit", "1111").put("amount", 1);
        service.submit(context(), input);
        var sent = ArgumentCaptor.forClass(JsonNode.class);
        verify(repository).submit(sent.capture());
        assertEquals(3, sent.getValue().path("version").asInt());
        line.put("credit", "1121");
        assertThrows(IllegalArgumentException.class, () -> service.submit(context(), input));
    }

    @Test void invoiceFillInRefusesAnyOtherField() throws Exception {
        var repository = mock(VoucherRepository.class);
        var rows = json.createArrayNode();
        rows.addObject().put("state", "posted");
        when(repository.invoice(any())).thenReturn(rows);
        var service = new VoucherService(json, repository);
        var input = json.createObjectNode().put("version", 4).put("line", 1).put("soHoaDon", "125").put("ngayHoaDon", "2026-12-16");
        service.invoice(context().put("id", "x"), input);
        for (String field : new String[]{"tienThue", "day", "mst", "uid"}) {
            assertThrows(IllegalArgumentException.class, () -> service.invoice(context(), input.deepCopy().put(field, "1")), field);
        }
        assertThrows(IllegalArgumentException.class, () -> service.invoice(context(), input.deepCopy().put("line", 0)));
        assertThrows(IllegalArgumentException.class, () -> service.invoice(context(), input.deepCopy().put("version", "4")));
        verify(repository, times(1)).invoice(any());
    }
}
