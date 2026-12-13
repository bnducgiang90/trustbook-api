package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.commerce.StaffRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=SQLException.class)
public class StaffService {
    private final StaffRepository repository;
    private final MailDataService mail;
    private final ObjectMapper mapper;

    /** Names of the roles as staff read them, also used in mail I03. */
    private static final com.fasterxml.jackson.databind.node.ObjectNode ROLE_NAMES = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    static {
        ROLE_NAMES.put("admin", "Quản trị hệ thống");
        ROLE_NAMES.put("ops", "Vận hành thanh toán");
        ROLE_NAMES.put("ops_approver", "Duyệt thanh toán");
        ROLE_NAMES.put("sales", "Kinh doanh");
        ROLE_NAMES.put("sales_approver", "Duyệt báo giá");
        ROLE_NAMES.put("legal", "Pháp chế");
        ROLE_NAMES.put("finance", "Kế toán nội bộ");
    }

    public JsonNode identity(JsonNode params) {
        try {
            return repository.identity(params).path(0);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot load staff membership",error);
        }
    }

    public JsonNode verified(JsonNode params) {
        try {
            return repository.verified(params).get(0).required("valid");
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot verify staff session",error);
        }
    }

    public JsonNode log(JsonNode params) {
        try {
            return repository.log(params).get(0);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot write staff audit",error);
        }
    }

    public JsonNode list(JsonNode params) throws SQLException {
        var result = mapper.createObjectNode();
        result.set("staff",repository.list(params));
        return result.set("roles",ROLE_NAMES.deepCopy());
    }

    public JsonNode customers(JsonNode params) throws SQLException {
        var spaces = repository.customers(params);
        for (var space : spaces) {
            var row = (ObjectNode)space;
            row.set("orders",repository.orders(space));
            row.set("units",repository.units(space));
            row.set("requests",repository.requests(space));
        }
        return spaces;
    }

    private JsonNode message(String template, String target, String address, int priority, JsonNode data) {
        var payload=mapper.createObjectNode().put("key",template+":"+target+":"+UUID.randomUUID())
                .put("recipient",address.strip().toLowerCase(Locale.ROOT)).put("priority",priority).put("template",template);
        return mail.enqueue(payload.set("data",data));
    }

    public JsonNode issue(JsonNode params) throws SQLException {
        repository.issue(params);
        var uid=params.required("uid").asText();
        var address=params.required("email").asText();
        var account=params.required("account").asText();
        var masked=params.required("masked").asText();
        message("E22","staff:"+uid,address,1,mapper.createObjectNode()
                .put("code",params.required("code").asText()).put("action","vào khu nội bộ TrustBook"));
        if (!address.equalsIgnoreCase(account)) {
            var audit=mapper.createObjectNode().put("uid",uid).put("action","staff.code.elsewhere").put("ref",uid);
            audit.putObject("detail").put("to",address);
            log(audit);
            if (!account.isEmpty()) message("I04",uid,account,1,mapper.createObjectNode()
                    .put("to",masked).put("time",params.required("time").asText()));
        }
        return mapper.createObjectNode().put("sentTo",masked);
    }

    // Commit a rejected attempt before the HTTP layer reports the error.
    public JsonNode attempt(JsonNode params) throws SQLException {
        var row=repository.attempt(params).path(0);
        String result;
        if (row.isMissingNode() || row.path("attempts").asInt()>5) {
            repository.clear(params);
            result="expired";
        } else if (!MessageDigest.isEqual(row.required("digest").asText().getBytes(StandardCharsets.UTF_8),
                params.required("digest").asText().getBytes(StandardCharsets.UTF_8))) {
            result="wrong";
        } else {
            repository.clear(params);
            result="ok";
        }
        return mapper.getNodeFactory().textNode(result);
    }

    public JsonNode enter(JsonNode params) throws SQLException {
        return repository.enter(params).get(0);
    }

    public JsonNode names(JsonNode roles) {
        var labels=new StringJoiner(", ");
        for (var role:roles) labels.add(ROLE_NAMES.path(role.asText()).asText(role.asText()));
        return mapper.getNodeFactory().textNode(labels.toString());
    }

    public JsonNode save(JsonNode input) throws SQLException {
        var people=repository.people(input);
        if (people.isEmpty()) throw new SQLException("Chưa có tài khoản dùng email này. Người đó cần tạo tài khoản TrustBook trước.","TB400");
        if (people.size()>1) throw new SQLException("Email này thuộc nhiều tài khoản. Nhờ hỗ trợ kỹ thuật xử lý trước.","TB409");
        ObjectNode params=input.deepCopy();
        params.set("target",people.get(0).required("u_id"));
        params.set("name",people.get(0).required("name"));
        var prior=repository.prior(params).path(0);
        var roles=params.required("roles");
        if (params.get("uid").equals(params.get("target")) && !asSet(roles).contains("admin")
                && repository.others(params).get(0).path("total").asLong()==0) {
            throw new SQLException("Bạn là quản trị hệ thống cuối cùng. Thêm một quản trị khác trước khi bỏ vai trò này.","TB409");
        }
        var result=repository.save(params).get(0);
        changes(params,prior,prior.isMissingNode() ? "staff.add" : "staff.change");
        return result;
    }

    private Set<String> asSet(JsonNode roles) {
        var result=new TreeSet<String>();
        roles.forEach(role -> result.add(role.asText()));
        return result;
    }

    private void changes(ObjectNode params, JsonNode prior,String action) throws SQLException {
        String target=params.required("target").asText();
        var old=prior.hasNonNull("roles") ? prior.get("roles") : mapper.createArrayNode();
        var roles=params.required("roles");
        var audit=mapper.createObjectNode().put("action",action).put("ref",target);
        audit.set("uid",params.required("uid"));
        var detail=audit.putObject("detail");
        detail.set("from",old);
        if (!"staff.remove".equals(action)) {
            detail.set("email",params.get("email"));
            detail.set("to",roles);
        }
        log(audit);
        String email=params.path("email").asText("");
        if (!email.isBlank() && (roles.isEmpty() || !asSet(old).equals(asSet(roles)))) {
            var data=mapper.createObjectNode().put("removed",roles.isEmpty())
                    .put("actor",repository.actor(params).path(0).path("name").asText("Quản trị hệ thống"));
            data.set("before",names(old));
            data.set("after",names(roles));
            message("I03",target,email,3,data);
        }
    }

    public JsonNode remove(JsonNode input) throws SQLException {
        ObjectNode params=input.deepCopy();
        var prior=repository.prior(params).path(0);
        if (prior.isMissingNode()) throw new SQLException("Unknown employee","TB404");
        params.set("email",prior.get("email"));
        params.putArray("roles");
        var result=repository.remove(params).get(0);
        changes(params,prior,"staff.remove");
        return result;
    }
}
