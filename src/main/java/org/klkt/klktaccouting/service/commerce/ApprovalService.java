package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.commerce.ApprovalRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=SQLException.class)
public class ApprovalService {
    private final ApprovalRepository repository;
    private final StaffService staff;
    private final ObjectMapper mapper;

    public JsonNode banks(JsonNode scope) throws SQLException {
        var result=mapper.createObjectNode();
        result.set("active",repository.active(scope).get(0));
        result.set("proposed",repository.pending(scope).get(0));
        return result.set("history",repository.banks(scope));
    }

    public JsonNode plans(JsonNode scope) throws SQLException {
        var result=mapper.createObjectNode();
        result.set("published",repository.current(scope).get(0));
        result.set("proposed",repository.proposed(scope).get(0));
        return result.set("history",repository.versions(scope));
    }

    public JsonNode published(JsonNode scope) throws SQLException {
        return repository.published(scope).path(0);
    }

    private void audit(JsonNode params,String action,JsonNode ref) {
        var event=mapper.createObjectNode().put("action",action).put("ref",ref.asText());
        event.set("uid",params.required("uid"));
        var detail=event.putObject("detail");
        detail.set("note",params.required("note"));
        if ("bank.propose".equals(action)) {
            detail.set("bank",params.required("bank"));
            detail.set("account",params.required("account"));
        }
        staff.log(event);
    }

    public JsonNode proposeBank(JsonNode scope,JsonNode input) throws SQLException {
        if (!repository.lockbank(scope).isEmpty()) throw new SQLException("Đang có một đề xuất tài khoản chờ duyệt.","TB409");
        ObjectNode params=input.deepCopy();
        params.set("uid",scope.required("uid"));
        var result=repository.newbank(params.put("id",UUID.randomUUID().toString())).get(0);
        audit(params,"bank.propose",result.required("id"));
        return result;
    }

    public JsonNode proposePlan(JsonNode params) throws SQLException {
        if (!repository.lockplan(params).isEmpty()) {
            throw new SQLException("Đang có một đề xuất chờ duyệt. Duyệt, từ chối hoặc rút đề xuất đó trước.","TB409");
        }
        if (published(params).path("content").equals(params.required("content"))) {
            throw new SQLException("Nội dung giống bản đang hiển thị.","TB400");
        }
        var result=repository.newplan(params).get(0);
        audit(params,"plan_copy.propose",result.required("version"));
        return result;
    }

    private ObjectNode decision(JsonNode scope,JsonNode input,boolean bank) throws SQLException {
        if (!input.isObject()) throw new SQLException("Thiếu quyết định.","TB400");
        String value=input.path("note").asText("");
        String note=bank ? value.strip() : value.trim();
        if (note.length()>500) throw new SQLException("Ghi chú tối đa 500 ký tự.","TB400");
        ObjectNode params=scope.deepCopy();
        return params.put("approve",input.path("approve").asBoolean()).put("note",note);
    }

    private void reason(JsonNode params) throws SQLException {
        if (params.required("note").asText().length()<5) throw new SQLException("Ghi lý do từ chối, ít nhất 5 ký tự.","TB400");
    }

    private boolean own(JsonNode row,JsonNode params,String message) throws SQLException {
        if (row.isMissingNode()) throw new SQLException("Missing proposal","TB404");
        if (!"proposed".equals(row.required("state").asText())) throw new SQLException(message,"TB409");
        return params.required("uid").equals(row.required("proposed_by"));
    }

    public JsonNode decideBank(JsonNode scope,JsonNode input) throws SQLException {
        var params=decision(scope,input,true);
        boolean approve=params.required("approve").asBoolean();
        if (!approve) reason(params);
        if (own(repository.lockbank(params).path(0),params,"Đề xuất này không còn chờ duyệt.")) {
            throw new SQLException("Người duyệt phải khác người đề xuất.","TB409");
        }
        var result=repository.decidebank(params).get(0);
        audit(params,approve ? "bank.publish" : "bank.reject",result.required("id"));
        return result;
    }

    public JsonNode decidePlan(JsonNode scope,JsonNode input) throws SQLException {
        var params=decision(scope,input,false);
        boolean approve=params.required("approve").asBoolean();
        boolean own=own(repository.lockplan(params).path(0),params,"Phiên bản này không còn chờ duyệt.");
        if (approve && own) throw new SQLException("Người duyệt phải khác người đề xuất.","TB409");
        if (!own && !params.required("approver").asBoolean()) {
            throw new SQLException("Vai trò của bạn không làm được thao tác này.","TB431");
        }
        if (!approve && !own) reason(params);
        var result=repository.decideplan(params.put("own",own)).get(0);
        audit(params,approve ? "plan_copy.publish" : own ? "plan_copy.withdraw" : "plan_copy.reject",result.required("version"));
        return result;
    }
}
