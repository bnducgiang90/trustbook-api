package org.klkt.klktaccouting.service.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.catalog.CateRepository;
import org.klkt.klktaccouting.service.portal.CatalogGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = SQLException.class)
public class CateService {
    private final CateRepository repository;
    private final CatalogGuard guard;
    private final ObjectMapper mapper;

    public JsonNode accounts(JsonNode params) throws SQLException {
        var result = mapper.createObjectNode();
        result.set("mst",params.required("mst"));
        return result.set("items",repository.accounts(params));
    }

    public JsonNode details(JsonNode params) throws SQLException {
        return repository.details(params);
    }

    private ObjectNode scoped(JsonNode user,JsonNode input) {
        ObjectNode params = input.deepCopy();
        return params.set("user",user);
    }

    public JsonNode read(JsonNode user,JsonNode input,JsonNode operation) throws SQLException {
        var params = scoped(user,input);
        var rows = switch (operation.asText()) {
            case "list" -> repository.list(params);
            case "search" -> repository.search(params);
            case "balance" -> repository.balance(params);
            default -> throw new IllegalArgumentException("Unknown catalog read");
        };
        var result = mapper.createObjectNode().put("error_code","000").put("error_message","");
        if ("balance".equals(operation.asText())) {
            if (!rows.isEmpty()) result.set("data",rows.get(0));
        } else {
            var data = result.putObject("data");
            if (rows.isEmpty()) data.put("total",0);
            else data.set("total",rows.get(0).get("total"));
            data.set("items",rows);
        }
        return result;
    }

    public JsonNode write(JsonNode user,JsonNode input,JsonNode operation) throws SQLException {
        var params = scoped(user,input);
        String table = input.path("table_code").asText("");
        String action = operation.asText();
        var scope = mapper.createObjectNode();
        scope.set("mst",user.get("tax_code"));
        scope.set("uid",user.get("uid"));
        if (("opening".equals(action) || (!"update".equals(action) && CatalogGuard.CHART_TABLES.contains(table)))
                && !guard.mayEditChart(scope).asBoolean()) {
            return mapper.createObjectNode().put("errorCode","403").put("errorMessage",CatalogGuard.CHART_REFUSED)
                    .put("message",CatalogGuard.CHART_REFUSED);
        }
        if ("upsert".equals(action) && "tbldmtaisan".equals(table)) {
            scope.set("code",input.get("ma_taisan"));
            scope.set("id",input.get("id"));
            if (guard.assetCodeTaken(scope).asBoolean()) return mapper.createObjectNode().put("errorCode","409")
                    .put("errorMessage","Mã tài sản đã có trong sổ của đơn vị. Chọn mã khác.");
        }
        switch (action) {
            case "upsert" -> repository.upsert(params);
            case "status" -> repository.status(params);
            case "opening" -> repository.opening(params);
            case "update" -> repository.update(params);
            default -> throw new IllegalArgumentException("Unknown catalog write");
        }
        // The old controller looked up hdr_id/update_type on a map containing only out_data.
        return mapper.createObjectNode().put("errorCode","000").put("errorMessage","").putNull("data");
    }
}
