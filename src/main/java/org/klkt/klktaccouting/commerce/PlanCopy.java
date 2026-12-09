package org.klkt.klktaccouting.commerce;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Plan descriptions and the comparison table of the public pricing pages (PO 2026-12-07).
 * The published version is public. An operator proposes a new version; a second operator with can_approve publishes it,
 * and the proposer may withdraw it. Every step goes to commerce.ops_log. Prices and limits stay in commerce.offer.
 */
@RestController
@RequestMapping("/api/commerce")
public class PlanCopy {
    private final JdbcTemplate db;
    private final OpsAccess ops;
    private final ObjectMapper json;

    public PlanCopy(DataSource source, OpsAccess ops, ObjectMapper json) {
        db = new JdbcTemplate(source);
        this.ops = ops;
        this.json = json;
    }

    public record Proposal(JsonNode content, String note) {}
    public record Decision(boolean approve, String note) {}

    private JsonNode parse(Object value) {
        try {
            return json.readTree(String.valueOf(value));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
    private Map<String, Object> row(Map<String, Object> r) {
        var out = new LinkedHashMap<String, Object>(r);
        if (out.get("content") != null) out.put("content", parse(out.get("content")));
        return out;
    }

    @GetMapping("/plan-copy")
    public Object published() {
        var rows = db.queryForList("select version,content::text as content,decided_at from commerce.plan_copy where state='published'");
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chưa có mô tả gói đã duyệt.");
        return row(rows.get(0));
    }

    @GetMapping("/ops/plan-copy")
    public Object overview(@RequestAttribute("user") Map<String, Object> user) {
        ops.require(user, "admin", "sales");
        var current = db.queryForList("""
            select p.version,p.content::text as content,p.note,p.proposed_by,p.decided_by,p.decided_at,d.name as decided_name
            from commerce.plan_copy p left join commerce.staff d on d.user_id=p.decided_by where p.state='published'
            """);
        var proposed = db.queryForList("""
            select p.version,p.content::text as content,p.note,p.proposed_by,p.created_at,o.name as proposed_name
            from commerce.plan_copy p left join commerce.staff o on o.user_id=p.proposed_by where p.state='proposed'
            """);
        var history = db.queryForList("""
            select p.version,p.state,p.note,p.decision_note,p.proposed_by,p.decided_by,p.created_at,p.decided_at,o.name as proposed_name,d.name as decided_name
            from commerce.plan_copy p left join commerce.staff o on o.user_id=p.proposed_by left join commerce.staff d on d.user_id=p.decided_by
            order by p.version desc limit 20
            """);
        var out = new LinkedHashMap<String, Object>();
        out.put("published", current.isEmpty() ? null : row(current.get(0)));
        out.put("proposed", proposed.isEmpty() ? null : row(proposed.get(0)));
        out.put("history", history);
        return out;
    }

    @Transactional
    @PostMapping("/ops/plan-copy")
    public Object propose(@RequestAttribute("user") Map<String, Object> user, @RequestBody Proposal in) {
        String uid = OpsAccess.uid(user);
        ops.require(uid, "admin", "sales");
        if (in == null) throw CommerceService.bad("Thiếu nội dung.");
        String note = in.note() == null ? "" : in.note().trim();
        if (note.length() < 5 || note.length() > 500) throw CommerceService.bad("Ghi lý do thay đổi, từ 5 đến 500 ký tự.");
        var content = PlanCopyRules.validate(in.content(), json);
        // Serialise proposals: lock the published row so two operators cannot open proposals at the same time.
        db.queryForList("select version from commerce.plan_copy where state in ('published','proposed') for update");
        if (!db.queryForList("select 1 from commerce.plan_copy where state='proposed'").isEmpty())
            throw CommerceService.conflict("Đang có một đề xuất chờ duyệt. Duyệt, từ chối hoặc rút đề xuất đó trước.");
        var published = db.queryForList("select content::text as content from commerce.plan_copy where state='published'");
        if (!published.isEmpty() && parse(published.get(0).get("content")).equals(content))
            throw CommerceService.bad("Nội dung giống bản đang hiển thị.");
        Integer version = db.queryForObject("select coalesce(max(version),0)+1 from commerce.plan_copy", Integer.class);
        db.update("insert into commerce.plan_copy(version,content,note,proposed_by) values(?,?::jsonb,?,?)", version, write(content), note, uid);
        ops.log(uid, "plan_copy.propose", String.valueOf(version), write(Map.of("note", note)));
        return Map.of("version", version, "state", "proposed");
    }

    @Transactional
    @PostMapping("/ops/plan-copy/{version}/decide")
    public Object decide(@RequestAttribute("user") Map<String, Object> user, @PathVariable int version, @RequestBody Decision in) {
        String uid = OpsAccess.uid(user);
        ops.require(uid, "admin", "sales");
        if (in == null) throw CommerceService.bad("Thiếu quyết định.");
        String note = in.note() == null ? "" : in.note().trim();
        if (note.length() > 500) throw CommerceService.bad("Ghi chú tối đa 500 ký tự.");
        db.queryForList("select version from commerce.plan_copy where state in ('published','proposed') for update");
        var rows = db.queryForList("select proposed_by,state from commerce.plan_copy where version=?", version);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (!"proposed".equals(rows.get(0).get("state"))) throw CommerceService.conflict("Phiên bản này không còn chờ duyệt.");
        boolean own = uid.equals(rows.get(0).get("proposed_by"));
        if (in.approve()) {
            if (own) throw CommerceService.conflict("Người duyệt phải khác người đề xuất.");
            ops.require(uid, "admin", "sales_approver");
            db.update("update commerce.plan_copy set state='superseded' where state='published'");
            db.update("update commerce.plan_copy set state='published',decided_by=?,decided_at=now(),decision_note=? where version=?",
                uid, note, version);
            ops.log(uid, "plan_copy.publish", String.valueOf(version), write(Map.of("note", note)));
            return Map.of("version", version, "state", "published");
        }
        // Rejecting needs approval rights; withdrawing your own proposal does not.
        if (!own) {
            ops.require(uid, "admin", "sales_approver");
            if (note.length() < 5) throw CommerceService.bad("Ghi lý do từ chối, ít nhất 5 ký tự.");
        }
        db.update("update commerce.plan_copy set state='rejected',decided_by=?,decided_at=now(),decision_note=? where version=?",
            own ? null : uid, own ? "Người đề xuất đã rút." : note, version);
        ops.log(uid, own ? "plan_copy.withdraw" : "plan_copy.reject", String.valueOf(version), write(Map.of("note", note)));
        return Map.of("version", version, "state", "rejected");
    }
}
