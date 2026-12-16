package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.VoucherSettingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@Transactional(rollbackFor = Exception.class)
public class VoucherSettingService {
    private final VoucherSettingRepository repository;

    public VoucherSettingService(VoucherSettingRepository repository) {
        this.repository = repository;
    }

    private ObjectNode scope(JsonNode context) throws SQLException {
        if (!context.path("mst").isTextual() || context.get("mst").asText().isBlank() || !context.hasNonNull("uid")) {
            throw new SQLException("Yêu cầu không hợp lệ.", "V0403");
        }
        return context.deepCopy();
    }

    public JsonNode get(JsonNode context) throws SQLException {
        return repository.get(scope(context)).required(0);
    }

    public JsonNode save(JsonNode context, JsonNode input) throws SQLException {
        var params = scope(context);
        if (!input.path("numbering").isTextual() || !input.path("overstock").isTextual()
                || !input.path("pending_invoice").isBoolean() || !input.path("version").canConvertToInt()
                || !input.path("version").isIntegralNumber()) {
            throw new IllegalArgumentException("Thiết lập chứng từ không hợp lệ.");
        }
        // Only the four settings are taken from the client; the unit and user come from the session.
        for (String field : new String[]{"numbering", "overstock", "pending_invoice", "version"}) {
            params.set(field, input.get(field));
        }
        return repository.save(params).required(0);
    }
}
