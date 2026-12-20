package org.klkt.klktaccouting.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.klkt.klktaccouting.service.commerce.TrialService;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * QA-07 (DT04): Enforces strict server-side isolation when X-Portal-Sample is supplied.
 * - Rejects mixing X-Portal-Sample with X-Portal-Unit (400 sample_unit_conflict).
 * - Validates token/sampleId against active sample_session via TrialService (403 sample_invalid).
 * - Blocks ALL mutating HTTP methods (403 sample_read_only) so real ledgers are never written.
 * - Short-circuits GET reads with synthetic sample_workspace.dataset (isSample=true, zero real MST data).
 */
@Component
public class SampleContextInterceptor implements HandlerInterceptor {
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private final TrialService trialService;
    private final ObjectMapper mapper;

    public SampleContextInterceptor(TrialService trialService, ObjectMapper mapper) {
        this.trialService = trialService;
        this.mapper = mapper;
    }

    @Override
    @SuppressWarnings("unchecked")
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws SQLException, IOException {
        String sampleHeader = request.getHeader("X-Portal-Sample");
        if (sampleHeader == null || sampleHeader.isBlank()) return true;

        var user = (Map<String, Object>) request.getAttribute("user");
        if (user == null || user.get("uid") == null) {
            writeJson(response, 401, mapper.createObjectNode()
                    .put("code", "unauthorized").put("message", "Yêu cầu đăng nhập."));
            return false;
        }

        String unitHeader = request.getHeader("X-Portal-Unit");
        if (unitHeader != null && !unitHeader.isBlank()) {
            writeJson(response, 400, mapper.createObjectNode()
                    .put("code", "sample_unit_conflict")
                    .put("message", "Không được gửi đồng thời ngữ cảnh dữ liệu mẫu và mã số thuế đơn vị thật."));
            return false;
        }

        ObjectNode query = mapper.createObjectNode()
                .put("token", sampleHeader.strip())
                .put("uid", Objects.toString(user.get("uid"), ""));
        JsonNode resolvedRows = trialService.resolveSample(query);
        if (!resolvedRows.isArray() || resolvedRows.isEmpty()) {
            writeJson(response, 403, mapper.createObjectNode()
                    .put("code", "sample_invalid")
                    .put("message", "Phiên dữ liệu mẫu không hợp lệ hoặc đã hết hạn."));
            return false;
        }

        if (!SAFE_METHODS.contains(request.getMethod().toUpperCase())) {
            writeJson(response, 403, mapper.createObjectNode()
                    .put("code", "sample_read_only")
                    .put("isSample", true)
                    .put("message", "Không gian dữ liệu mẫu chỉ hỗ trợ xem và mô phỏng, không được ghi vào sổ thật."));
            return false;
        }

        JsonNode sample = resolvedRows.get(0);
        JsonNode dataset = sample.path("dataset");
        ArrayNode units = extractUnits(dataset);
        String primaryMst = !units.isEmpty() ? units.get(0).path("mst").asText("SAMPLE-01") : "SAMPLE-01";

        ObjectNode body = mapper.createObjectNode()
                .put("isSample", true)
                .put("sampleId", sample.path("sampleId").asText(""))
                .put("code", sample.path("code").asText(""))
                .put("plan", sample.path("plan").asText(""))
                .put("label", dataset.path("label").asText(""))
                .put("mst", primaryMst)
                .put("total", 0)
                .put("page", 1)
                .put("size", 30);
        body.set("units", units);
        body.set("dataset", dataset);
        body.putArray("rows");
        body.putArray("items");
        body.putArray("groups");
        body.putObject("summary")
                .put("documents", 0)
                .put("vouchers", 0)
                .put("isSample", true);
        writeJson(response, 200, body);
        return false;
    }

    private ArrayNode extractUnits(JsonNode dataset) {
        ArrayNode out = mapper.createArrayNode();
        if (dataset.path("units").isArray()) {
            dataset.get("units").forEach(out::add);
        } else if (dataset.path("clients").isArray()) {
            dataset.get("clients").forEach(out::add);
        }
        return out;
    }

    private void writeJson(HttpServletResponse response, int status, JsonNode payload) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(mapper.writeValueAsString(payload));
    }
}
