package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import org.klkt.klktaccouting.repository.portal.CatalogAccessRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@Transactional(rollbackFor = SQLException.class)
public class CatalogGuard {
    public static final java.util.Set<String> CHART_TABLES=java.util.Set.of("tbldmtaikhoan","tbldmtaikhoan_chitiet");
    public static final String CHART_REFUSED="Chỉ quản trị đơn vị được sửa hệ thống tài khoản và số dư đầu kỳ. Nhờ quản trị đơn vị thực hiện.";

    private final CatalogAccessRepository repository;

    public CatalogGuard(CatalogAccessRepository repository) {
        this.repository = repository;
    }

    public JsonNode mayEditChart(JsonNode scope) {
        if (!scope.hasNonNull("mst")) return BooleanNode.FALSE;
        try {
            return repository.chart(scope).required(0).required("allowed");
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot check chart access",error);
        }
    }

    public JsonNode assetCodeTaken(JsonNode params) {
        return assetCode(params, "taken");
    }

    /** True when the exact key {sohieutk, ma_kho, ma_nhom, code} is that of an asset no longer in use. */
    public JsonNode assetKeyRetired(JsonNode params) {
        return assetCode(params, "retired");
    }

    private JsonNode assetCode(JsonNode params, String answer) {
        String code = params.path("code").asText("");
        if (params.path("mst").asText("").isBlank() || code.isBlank() || "null".equals(code)) return BooleanNode.FALSE;
        try {
            return repository.asset(params).required(0).required(answer);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot check asset code",error);
        }
    }
}
