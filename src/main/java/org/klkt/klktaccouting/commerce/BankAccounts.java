package org.klkt.klktaccouting.commerce;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.util.*;

/**
 * Receiving bank account (spec R2.6). One operator proposes a new account, a second operator with can_approve
 * publishes it; the old account is retired. Orders copy the active account when they are placed.
 */
@RestController
@RequestMapping("/api/commerce/ops/bank-accounts")
public class BankAccounts {
    private final JdbcTemplate db;
    private final OpsAccess ops;
    private final ObjectMapper json;

    public BankAccounts(DataSource source, OpsAccess ops, ObjectMapper json) {
        db = new JdbcTemplate(source);
        this.ops = ops;
        this.json = json;
    }

    public record Proposal(String bin, String bankName, String accountNo, String holder, String note) {}
    public record Decision(boolean approve, String note) {}

    /** The account orders are paid to, or null when none was approved yet. */
    public static Map<String, Object> active(JdbcTemplate db) {
        var rows = db.queryForList("select id,bin,bank_name,account_no,holder from commerce.bank_account where state='active'");
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
    private static final String COLUMNS = """
        select b.id,b.bin,b.bank_name,b.account_no,b.holder,b.state,b.note,b.proposed_by,b.decided_by,b.decided_at,b.decision_note,b.created_at,
               coalesce(p.name,b.proposed_by) as proposed_name,coalesce(d.name,b.decided_by) as decided_name
        from commerce.bank_account b left join commerce.staff p on p.user_id=b.proposed_by left join commerce.staff d on d.user_id=b.decided_by
        """;

    @GetMapping
    public Object overview(@RequestAttribute("user") Map<String, Object> user) {
        ops.require(user, "admin", "ops_approver");
        var active = db.queryForList(COLUMNS + " where b.state='active'");
        var proposed = db.queryForList(COLUMNS + " where b.state='proposed'");
        var out = new LinkedHashMap<String, Object>();
        out.put("active", active.isEmpty() ? null : active.get(0));
        out.put("proposed", proposed.isEmpty() ? null : proposed.get(0));
        out.put("history", db.queryForList(COLUMNS + " order by b.created_at desc limit 30"));
        return out;
    }

    static Map<String, String> validate(Proposal in) {
        if (in == null) throw CommerceService.bad("Thiếu thông tin tài khoản.");
        String bin = Objects.toString(in.bin(), "").strip();
        String account = Objects.toString(in.accountNo(), "").replaceAll("[\\s.-]", "");
        if (!bin.matches("[0-9]{6}")) throw CommerceService.bad("Mã BIN ngân hàng gồm 6 chữ số theo danh sách NAPAS.");
        if (!account.matches("[0-9A-Za-z]{4,19}")) throw CommerceService.bad("Số tài khoản gồm 4 đến 19 chữ hoặc số.");
        String holder = CommerceService.field(in.holder(), 120);
        String bank = CommerceService.field(in.bankName(), 120);
        String note = Objects.toString(in.note(), "").strip();
        if (note.length() < 5 || note.length() > 500) throw CommerceService.bad("Ghi lý do đổi tài khoản, từ 5 đến 500 ký tự.");
        return Map.of("bin", bin, "account", account, "holder", holder, "bank", bank, "note", note);
    }

    @Transactional
    @PostMapping
    public Object propose(@RequestAttribute("user") Map<String, Object> user, @RequestBody Proposal in) {
        String uid = OpsAccess.uid(user);
        ops.require(uid, "admin");
        var v = validate(in);
        db.queryForList("select id from commerce.bank_account where state in ('active','proposed') for update");
        if (!db.queryForList("select 1 from commerce.bank_account where state='proposed'").isEmpty())
            throw CommerceService.conflict("Đang có một đề xuất tài khoản chờ duyệt.");
        UUID id = UUID.randomUUID();
        db.update("insert into commerce.bank_account(id,bin,bank_name,account_no,holder,note,proposed_by) values(?,?,?,?,?,?,?)",
            id, v.get("bin"), v.get("bank"), v.get("account"), v.get("holder"), v.get("note"), uid);
        ops.log(uid, "bank.propose", id.toString(), write(Map.of("bank", v.get("bank"), "account", v.get("account"), "note", v.get("note"))));
        return Map.of("id", id, "state", "proposed");
    }

    @Transactional
    @PostMapping("/{id}/decide")
    public Object decide(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID id, @RequestBody Decision in) {
        String uid = OpsAccess.uid(user);
        ops.require(uid, "admin", "ops_approver");
        if (in == null) throw CommerceService.bad("Thiếu quyết định.");
        String note = Objects.toString(in.note(), "").strip();
        if (note.length() > 500) throw CommerceService.bad("Ghi chú tối đa 500 ký tự.");
        if (!in.approve() && note.length() < 5) throw CommerceService.bad("Ghi lý do từ chối, ít nhất 5 ký tự.");
        db.queryForList("select id from commerce.bank_account where state in ('active','proposed') for update");
        var rows = db.queryForList("select proposed_by,state from commerce.bank_account where id=?", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (!"proposed".equals(rows.get(0).get("state"))) throw CommerceService.conflict("Đề xuất này không còn chờ duyệt.");
        if (uid.equals(rows.get(0).get("proposed_by"))) throw CommerceService.conflict("Người duyệt phải khác người đề xuất.");
        if (in.approve()) {
            db.update("update commerce.bank_account set state='retired' where state='active'");
            db.update("update commerce.bank_account set state='active',decided_by=?,decided_at=now(),decision_note=? where id=?", uid, note, id);
        } else {
            db.update("update commerce.bank_account set state='rejected',decided_by=?,decided_at=now(),decision_note=? where id=?", uid, note, id);
        }
        ops.log(uid, in.approve() ? "bank.publish" : "bank.reject", id.toString(), write(Map.of("note", note)));
        return Map.of("id", id, "state", in.approve() ? "active" : "rejected");
    }
}
