package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.service.commerce.ExportService;
import org.klkt.klktaccouting.web.export.BookArchive;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * QA-UAT-79-04 regression: C130 /export error responses must return 403 application/json
 * even when the client sends Accept: application/zip (never 401/406).
 */
class BookExportErrorsTests {

    private MockMvc mvcFor(ExportService exportService) {
        return MockMvcBuilders
                .standaloneSetup(new BookExport(exportService, mock(BookArchive.class), new ObjectMapper()))
                .setControllerAdvice(new CommerceErrors())
                .build();
    }

    @Test
    void exportAtArchiveMilestoneReturns403JsonWhenAcceptIsApplicationZip_TB413() throws Exception {
        ExportService exportService = mock(ExportService.class);
        when(exportService.authorize(any())).thenThrow(new SQLException("Đã hết thời gian truy cập sổ.", "TB413"));

        mvcFor(exportService)
                .perform(get("/api/commerce/workspaces/{wid}/units/{mst}/export", UUID.randomUUID(), "0101234567")
                        .accept("application/zip")
                        .requestAttr("user", Map.of("uid", "owner-1")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("Đã hết thời gian truy cập sổ."));
    }

    @Test
    void exportAtArchiveMilestoneReturns403JsonWhenAcceptIsApplicationZip_V0403() throws Exception {
        ExportService exportService = mock(ExportService.class);
        when(exportService.authorize(any())).thenThrow(new SQLException("Đã hết thời hạn xuất dữ liệu dùng thử.", "V0403"));

        mvcFor(exportService)
                .perform(get("/api/commerce/workspaces/{wid}/units/{mst}/export", UUID.randomUUID(), "0101234567")
                        .accept("application/zip")
                        .requestAttr("user", Map.of("uid", "owner-1")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("Đã hết thời hạn xuất dữ liệu dùng thử."));
    }

    @Test
    void exportCommerceProblemReturns403JsonWithCodeWhenAcceptIsApplicationZip() throws Exception {
        ExportService exportService = mock(ExportService.class);
        when(exportService.authorize(any())).thenThrow(
                new CommerceProblem(CommerceProblem.Reason.FORBIDDEN, "trial_archived", "Không gian dùng thử đã lưu trữ."));

        mvcFor(exportService)
                .perform(get("/api/commerce/workspaces/{wid}/units/{mst}/export", UUID.randomUUID(), "0101234567")
                        .accept("application/zip")
                        .requestAttr("user", Map.of("uid", "owner-1")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("trial_archived"))
                .andExpect(jsonPath("$.message").value("Không gian dùng thử đã lưu trữ."));
    }
}
