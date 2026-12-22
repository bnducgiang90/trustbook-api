package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.catalog.CateController;
import org.klkt.klktaccouting.repository.catalog.CateRepository;
import org.klkt.klktaccouting.repository.portal.VoucherRepository;
import org.klkt.klktaccouting.service.catalog.CateService;
import org.klkt.klktaccouting.service.portal.VoucherService;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.TransactionStatus;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class VoucherDataTests {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final CateRepository repo = mock(CateRepository.class);
    private final CateService catalog = new CateService(repo,null,json);
    private final ObjectNode user = json.createObjectNode().put("tax_code","001").put("uid","u").put("mst","001");
    private final JsonNode upsert = json.getNodeFactory().textNode("upsert");
    private final ObjectNode partner = json.createObjectNode().put("table_code","tbldmkhachhang").put("mst","spoof");
    private final VoucherRepository vouchers = mock(VoucherRepository.class);
    private final VoucherService service = new VoucherService(json,vouchers);
    private final ObjectNode input = json.createObjectNode().put("kind","phieuthutienmat").put("title","Test")
            .put("id",UUID.randomUUID().toString()).put("day","2026-01-02");
    private final ObjectNode payload = input.putObject("payload");
    private final ObjectNode header = payload.putObject("header");

    VoucherDataTests() throws SQLException {
        payload.putArray("entries").addObject().put("debit","111").put("credit","331").put("amount",1);
        when(vouchers.submit(any())).thenReturn(json.createArrayNode().add(true));
    }

    private JsonNode saved(String id) {
        return json.createArrayNode().add(json.createObjectNode().put("outcome","ok").put("id",id));
    }

    @Test void catalogValidatesBeforeUpsert() throws Exception {
        for (String field : new String[]{"tai_khoan","ngan_hang","email","bank_accounts"}) {
            assertEquals("400",catalog.write(user,partner.deepCopy().put(field,"x".repeat(101)),upsert).path("errorCode").asText());
        }
        var banks = partner.putArray("bank_accounts");
        var row = banks.addObject().put("code","1".repeat(51));
        assertEquals("400",catalog.write(user,partner,upsert).path("errorCode").asText());
        row.put("code","1").put("name","x".repeat(151));
        assertEquals("400",catalog.write(user,partner,upsert).path("errorCode").asText());
        row.put("name","a");
        for (int i=0;i<50;i++) banks.add(row);
        assertEquals("400",catalog.write(user,partner,upsert).path("errorCode").asText());
        verifyNoInteractions(repo);
    }

    @Test void profileUsesSessionAndNormalizesAliases() throws Exception {
        partner.put("email"," sales@example.org ").put("table_code","tbldmnhacungcap");
        partner.putArray("bank_accounts").addObject().put("account_number","001").put("bank_name","B");
        when(repo.partnerSave(any())).thenReturn(saved("02"));
        for (int i=0;i<2;i++) assertEquals("000",catalog.write(user,partner,upsert).path("errorCode").asText());
        verify(repo,times(2)).syncPartnerProfile(argThat(p -> p.path("mst").asText().equals("001")
                && p.path("id").asText().equals("02") && p.path("email").asText().equals("sales@example.org")
                && p.at("/bank_accounts/0/code").asText().equals("001") && p.at("/bank_accounts/0/name").asText().equals("B")));
    }

    @Test void missingIdRollsBackLegacyWrite() throws Exception {
        partner.put("email","test@example.org");
        when(repo.partnerSave(any())).thenReturn(saved(""));
        assertEquals("400",catalog.write(user,partner,upsert).path("errorCode").asText());
        var status = mock(TransactionStatus.class);
        try (var aspect = mockStatic(TransactionAspectSupport.class)) {
            aspect.when(TransactionAspectSupport::currentTransactionStatus).thenReturn(status);
            assertEquals("400",catalog.write(user,partner,upsert).path("errorCode").asText());
            verify(status).setRollbackOnly();
        }
        verify(repo,never()).syncPartnerProfile(any());
    }

    @Test void validationAndDatabaseErrorsHaveBothMessages() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new CateController(catalog,json)).build();
        for (String state : new String[]{"","V0400","22023"}) {
            if (!state.isEmpty()) doThrow(new SQLException("invalid",state)).when(repo).partnerSave(any());
            mvc.perform(post("/api/dm/upsert").requestAttr("user",Map.of("tax_code","001"))
                    .contentType("application/json").content(partner.put("email",state.isEmpty()?"bad":"a@b.co").toString()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("400"))
                    .andExpect(jsonPath("$.message").isNotEmpty()).andExpect(jsonPath("$.errorMessage").isNotEmpty());
        }
    }

    private void reject() {
        assertThrows(IllegalArgumentException.class,() -> service.submit(user,input));
    }

    @Test void headerLimitsAndCash() throws Exception {
        // Cash vouchers may be paid by transfer (SPEC B); account 111 is still required.
        header.put("hinhThucTT","CK"); service.submit(user,input);
        header.put("hinhThucTT","Tiền mặt").put("email","a@b"); reject();
        header.put("email","a@b.co").put("soTaiKhoan","0".repeat(51)); reject();
        header.put("soTaiKhoan","0".repeat(50)).put("nganHang","A".repeat(151)); reject();
        header.put("nganHang","A".repeat(150));
        service.submit(user,input);
    }

    @Test void stockScalePrecisionAndOptionalFields() throws Exception {
        var line = payload.putArray("stockOut").addObject();
        for (String value : new String[]{"","0","-1","0.000000001","1234567890123456789","bad"}) {
            line.put("soLuong",value); reject();
        }
        line.put("soLuong","0.000000010").putNull("donGiaVon").put("thanhTienBan","");
        service.submit(user,input);
        for (String key : new String[]{"donGiaVon","donGiaBan","thanhTien","thanhTienBan"}) {
            for (String value : new String[]{"-1","0.000000001","1234567890123456789","bad"}) {
                line.put(key,value); reject();
            }
            line.remove(key);
        }
        for (String link : new String[]{"0","2","1.0","99999999999"}) {
            line.put("dongHachToan",link); reject();
        }
        line.put("dongHachToan",1).put("thanhTien","1.01"); reject();
        payload.put("currency","USD").put("rate",25000);
        service.submit(user,input);
        line.put("thanhTien","1.001"); reject();
        payload.remove("stockOut");
        var incoming = payload.putArray("stockIn").addObject().put("soLuong",1);
        reject();
        incoming.put("donGiaBan",0);
        service.submit(user,input);
    }

    private String sql(String name) throws Exception {
        return Files.readString(Path.of("src/main/resources/db",name+".sql")).replace("\r","");
    }

    @Test void migrationOrderGrantsAndGuards() throws Exception {
        assertTrue(Files.readString(Path.of("deploy/render/apply-migrations.py"))
                .contains("'product-v5', 'portal-voucher-data-v1', 'portal-partner-v1', 'portal-voucher-entry-v1', 'portal-voucher-numbering-v1'"));
        String grants = sql("grants");
        String block = grants.substring(grants.indexOf("BEGIN;"),grants.indexOf("COMMIT;"));
        for (String name : new String[]{"account_detail_source","upsert_partner_bank_account","partner_profile_sync_v1"}) {
            assertTrue(block.contains("portal_v2."+name+"("));
        }
        String work = sql("portal-work-v1");
        assertTrue(work.indexOf("into v_id") < work.indexOf("if found then"));
        assertTrue(work.indexOf("if found then") < work.indexOf("upsert_partner_bank_account"));
        String review = sql("portal-review-v1");
        assertTrue(review.contains("w.sohieutk = matched.sohieutk"));
        assertTrue(review.contains("v_tk IS NULL OR i.sohieutk = v_tk"));
        assertTrue(review.contains("NOT v_has_year_items"));
        // Posting takes the same guards from the shared item match (BUG-03): account, year fallback, locked warehouse.
        assertTrue(sql("portal-voucher-numbering-v1").contains("portal_v2.stock_item_match(v.mst"));
        String match = sql("portal-ba1712-c2-v1");
        assertTrue(match.contains("w.sohieutk = x.sohieutk"));
        assertTrue(match.contains("p_account IS NULL OR x.sohieutk = p_account"));
        assertTrue(match.contains("NOT p_strict_year AND NOT EXISTS"));
    }

    @Test void rollbackMatchesFiveDefinitionsFrom46236f57() throws Exception {
        String script = sql("rollback/portal-voucher-data-v1-rollback");
        String definitions = script.substring(script.indexOf("BEGIN;\n\n")+8,script.lastIndexOf("\n\nCOMMIT;"));
        assertEquals("dfc1dc6170dcb2ed97fa63e9037803d7c5e8aca5fa3a79f69d05fba065d8d4ec",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(definitions.getBytes(UTF_8))));
    }
}
