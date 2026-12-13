package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.NoticeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.TreeSet;

@Service
@Transactional(rollbackFor = SQLException.class)
public class NoticeService {
    private final NoticeRepository notices;
    private final ObjectMapper mapper;

    public NoticeService(NoticeRepository notices, ObjectMapper mapper) {
        this.notices = notices;
        this.mapper = mapper;
    }

    private ObjectNode groups() {
        return mapper.createObjectNode().put("service","Gói dịch vụ và đơn hàng").put("books","Mở sổ")
                .put("access","Quyền truy cập").put("vouchers","Chứng từ chờ duyệt");
    }

    public JsonNode list(JsonNode scope) throws SQLException {
        var rows = notices.list(scope);
        var result = mapper.createObjectNode();
        var items = result.putArray("items");
        int unread = 0;
        for (var row : rows) {
            if (!row.hasNonNull("category")) continue;
            var item = items.addObject().put("group",row.get("category").asText());
            item.set("title",row.get("title"));
            item.set("at",row.get("at"));
            item.set("link",row.get("link"));
            item.set("unread",row.get("unread"));
            if (row.get("unread").asBoolean()) unread++;
        }
        result.put("unread",unread);
        result.set("muted",rows.required(0).required("muted"));
        result.set("groups",groups());
        return result;
    }

    public JsonNode read(JsonNode scope) throws SQLException {
        return notices.read(scope).required(0);
    }

    public JsonNode mute(JsonNode scope, JsonNode input) throws SQLException {
        var allowed = groups();
        var muted = new TreeSet<String>();
        for (var value : input.path("groups")) {
            if (!allowed.has(value.asText())) return mapper.createObjectNode().put("error","group");
            muted.add(value.asText());
        }
        ObjectNode params = scope.deepCopy();
        params.set("groups",mapper.valueToTree(muted));
        return notices.mute(params).required(0);
    }
}
