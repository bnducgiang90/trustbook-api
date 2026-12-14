package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.klkt.klktaccouting.controller.purchase.PurchaseController;
import org.klkt.klktaccouting.controller.voucher.VoucherErrors;
import org.klkt.klktaccouting.controller.voucher.VoucherReview;
import org.klkt.klktaccouting.service.portal.VoucherService;
import org.klkt.klktaccouting.service.purchase.PurchaseService;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class VoucherNumberingTests {
    @ParameterizedTest
    @CsvSource({"TBLCK,409,Không được đánh lại số.", "22023,400,Thông tin cấp số không hợp lệ."})
    void postgresMessagesReachBothHttpHandlers(String state, int statusCode, String message) throws Exception {
        var mapper = new ObjectMapper();
        var vouchers = mock(VoucherService.class);
        var purchases = mock(PurchaseService.class);
        var failure = new PSQLException(new ServerErrorMessage("SERROR\0C" + state + "\0M" + message + "\0\0"));
        when(vouchers.queue(any())).thenThrow(failure);
        when(purchases.assignments(any())).thenThrow(failure);
        var mvc = MockMvcBuilders.standaloneSetup(new VoucherReview(vouchers, mapper),
                new PurchaseController(purchases, mapper)).setControllerAdvice(new VoucherErrors()).build();
        for (String route : new String[]{"/api/portal/voucher-reviews", "/api/purchases"}) {
            mvc.perform(get(route).requestAttr("user", Map.of("uid", "reviewer")))
                    .andExpect(status().is(statusCode)).andExpect(jsonPath("$.message").value(message));
        }
    }

    @Test void migrationDeclaresAllApprovedKindsAndProtectsRegistry() throws Exception {
        Path db = Path.of("src/main/resources/db");
        String sql = Files.readString(db.resolve("portal-voucher-numbering-v1.sql"));
        for (String pair : new String[]{"phieuthutienmat PT", "phieuchitienmat PC", "banhangthutiensau BH",
                "phieunhapvattucongcu PN", "purchase.receipt PN", "phieuxuatvattucongcu PX", "chungtunganhang NH",
                "tangtaisan TS+", "giamtaisan TS-", "khauhaotaisan KH", "chungtughiso GS",
                "chungtuluuchuyennoibo LC", "purchase.pay UNC"}) {
            String[] parts = pair.split(" ");
            assertTrue(sql.contains("WHEN '" + parts[0] + "' THEN '" + parts[1] + "'"), pair);
        }
        String grants = Files.readString(db.resolve("grants.sql"));
        String tx = grants.substring(grants.indexOf("BEGIN;"), grants.indexOf("COMMIT;"));
        assertTrue(tx.contains("REVOKE UPDATE, DELETE ON portal_v2.voucher_number_registry"));
        assertTrue(tx.contains("REVOKE DELETE ON portal_v2.voucher_counter"));
    }
}
