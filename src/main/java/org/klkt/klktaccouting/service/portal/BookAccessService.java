package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.BookAccessRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@Transactional(rollbackFor = Exception.class)
public class BookAccessService {
    private final BookAccessRepository repository;
    private final int exportDays;

    public BookAccessService(BookAccessRepository repository, @Value("${TRUSTBOOK_EXPORT_DAYS:30}") int exportDays) {
        if (exportDays < 0) throw new IllegalArgumentException("TRUSTBOOK_EXPORT_DAYS must be non-negative");
        this.repository = repository;
        this.exportDays = exportDays;
    }

    public JsonNode unit(JsonNode context) throws SQLException {
        return repository.unit(context);
    }

    public JsonNode year(JsonNode context) throws SQLException {
        return repository.year(context);
    }

    public JsonNode purchase(JsonNode context) throws SQLException {
        return repository.purchase(context).required(0).required("denied");
    }

    public JsonNode book(JsonNode context) throws SQLException {
        ObjectNode params = context.deepCopy();
        var state = repository.book(params.put("exportDays",exportDays));
        ObjectNode result = params.objectNode();
        if (state.isEmpty()) return result;
        var unit = state.get(0);
        boolean write = context.required("write").booleanValue();
        if (unit.path("archived").asBoolean()) {
            return result.put("code", "book_access_archived").put("error", "Đã hết thời gian truy cập sổ.");
        }
        if (write && unit.path("expired").asBoolean()) {
            return result.put("code", "book_subscription_expired").put("error", "Gói đã hết hạn.");
        }
        if (write && unit.path("read_only").asBoolean()) {
            return result.put("code", "book_read_only").put("error", "Đơn vị đang ở chế độ chỉ đọc vì vượt hạn mức của gói hiện tại.");
        }
        return result;
    }
}
