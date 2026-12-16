package org.klkt.klktaccouting.service.voucher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.voucher.CoreRepository;
import org.klkt.klktaccouting.service.portal.VoucherService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.Locale;
import java.util.Set;

@Service
@Transactional(rollbackFor = Exception.class)
public class CoreService {
    private static final Set<String> PARTNER_TABLES =
            Set.of("tbldmkhachhang", "tbldmnhacungcap", "tblkhachhang_nhacungcap");
    private final CoreRepository repository;
    private final VoucherService vouchers;
    private final ObjectMapper mapper;

    public CoreService(CoreRepository repository, VoucherService vouchers, ObjectMapper mapper) {
        this.repository = repository;
        this.vouchers = vouchers;
        this.mapper = mapper;
    }

    public JsonNode list(JsonNode user, JsonNode input) throws SQLException {
        ObjectNode params = input.deepCopy();
        params.set("user",user);
        // Partner choices come from the common catalogue; every other list is still the database procedure's.
        return PARTNER_TABLES.contains(input.path("table_code").asText().toLowerCase(Locale.ROOT))
                ? repository.partnerOptions(params) : repository.list(params);
    }

    public JsonNode upsert(JsonNode user, JsonNode input) throws SQLException {
        var scope = mapper.createObjectNode();
        scope.set("mst",user.path("tax_code"));
        scope.set("uid",user.path("uid"));
        scope.set("year",user.path("financialYear"));
        if (vouchers.enabled(scope).asBoolean()) return vouchers.legacy(scope,input);
        ObjectNode params = input.deepCopy();
        params.remove("requestId");
        params.set("user",user);
        var response = mapper.createObjectNode().put("errorCode","000");
        response.putObject("data").set("hdr_id",repository.upsert(params));
        return response;
    }
}
