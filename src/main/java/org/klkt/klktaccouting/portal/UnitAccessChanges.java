package org.klkt.klktaccouting.portal;

import org.klkt.klktaccouting.commerce.RateLimit;
import org.klkt.klktaccouting.commerce.mail.MailOutbox;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Spec P7 part 2: transfer of the manager role with a mailed code, leaving a unit, the access history (R7.5)
 * and the mails to the person whose access changed (R7.6).
 */
@RestController
@RequestMapping("/api/portal/access")
public class UnitAccessChanges {
    static final Map<String, String> ROLES = Map.of("manager", "quản trị đơn vị", "accountant", "kế toán");
    static final String LAST_MANAGER = "Bạn là quản trị cuối cùng của đơn vị. Chuyển quyền quản trị cho người khác trước khi rời.";
    static final String OWNER_STAYS = "Bạn là chủ gói dịch vụ của đơn vị nên không rời được. Đổi chủ gói ở mục Gói dịch vụ trước.";
    static final String HOME_STAYS = "Đây là đơn vị gốc của tài khoản, không rời được.";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final MailOutbox outbox;
    private final RateLimit limits;
    private final String pepper;

    public UnitAccessChanges(DataSource source, PlatformTransactionManager transactions, MailOutbox outbox, RateLimit limits,
                             @Value("${app.jwt.secret}") String pepper) {
        this.db = new JdbcTemplate(source);
        this.tx = new TransactionTemplate(transactions);
        this.outbox = outbox;
        this.limits = limits;
        this.pepper = pepper;
    }

    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }

    /** The explicit role of a user in a unit, or null. A user of the unit's own organization counts as accountant. */
    String roleOf(String mst, String uid) {
        var rows = db.queryForList("select role from portal_v2.unit_access where mst=? and user_id=?", String.class, mst, uid);
        if (!rows.isEmpty()) return rows.get(0);
        return home(mst, uid) ? "accountant" : null;
    }
    boolean home(String mst, String uid) {
        return !db.queryForList("""
            select 1 from public.k_users u join public.k_orgs k on k.u_id=u.org_u_id where u.u_id=? and k.tax_code=?
            """, uid, mst).isEmpty();
    }
    boolean owner(String mst, String uid) {
        return !db.queryForList("""
            select 1 from commerce.unit c join commerce.membership m on m.workspace=c.workspace and m.role='owner'
            where c.mst=? and m.user_id=?
            """, mst, uid).isEmpty();
    }
    private void requireManager(String mst, String uid) {
        if (!"manager".equals(db.queryForList("select role from portal_v2.unit_access where mst=? and user_id=?", String.class, mst, uid)
            .stream().findFirst().orElse(null)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Chỉ quản trị đơn vị làm được việc này.");
    }
    private Map<String, Object> person(String uid) {
        var rows = db.queryForList("select u_id,username,email,coalesce(nullif(fullname,''),email,username) as name from public.k_users where u_id=?", uid);
        return rows.isEmpty() ? null : rows.get(0);
    }
    private String userByName(String username) {
        var rows = db.queryForList("select u_id from public.k_users where username=?", String.class, Objects.toString(username, "").strip());
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng này.");
        return rows.get(0);
    }

    /**
     * Writes the history line and tells the person concerned. A grant to someone new sends E20, any other change E21.
     * The actor is not mailed about their own change.
     */
    void record(String mst, String actor, String target, String action, String oldRole, String newRole) {
        db.update("insert into portal_v2.access_log(mst,actor,target,action,old_role,new_role) values(?,?,?,?,?,?)",
            mst, actor, target, action, oldRole, newRole);
        if (actor.equals(target)) return;
        var who = person(target);
        var by = person(actor);
        if (who == null || who.get("email") == null || who.get("email").toString().isBlank()) return;
        var data = new HashMap<String, Object>();
        data.put("mst", mst);
        data.put("actor", by == null ? "Quản trị đơn vị" : by.get("name"));
        data.put("at", Instant.now().toString());
        String template;
        if ("grant".equals(action) && oldRole == null) {
            template = "E20";
            data.put("role", newRole);
        } else {
            template = "E21";
            data.put("change", change(action, oldRole, newRole));
            data.put("hasAccess", newRole != null || home(mst, target));
        }
        outbox.enqueue(template + ":" + mst + ":" + target + ":" + UUID.randomUUID(), template, who.get("email").toString(), data, 3, null, null);
    }

    static String change(String action, String oldRole, String newRole) {
        String from = ROLES.getOrDefault(Objects.toString(oldRole, ""), "chưa có quyền");
        String to = ROLES.getOrDefault(Objects.toString(newRole, ""), "");
        return switch (action) {
            case "revoke" -> "Thu hồi quyền " + from;
            case "transfer" -> "Được chuyển quyền quản trị đơn vị";
            default -> "Đổi từ " + from + " sang " + to;
        };
    }

    // ---- History (R7.5) ----

    @GetMapping("/history")
    public List<Map<String, Object>> history(@RequestAttribute("user") Map<String, Object> user) {
        var actor = PortalActor.from(user);
        requireManager(actor.mst(), actor.owner());
        return db.queryForList("""
            select l.at,l.action,l.old_role,l.new_role,
                   coalesce(nullif(a.fullname,''),a.email,a.username,l.actor) as actor,
                   coalesce(nullif(t.fullname,''),t.email,t.username,l.target) as target
            from portal_v2.access_log l left join public.k_users a on a.u_id=l.actor left join public.k_users t on t.u_id=l.target
            where l.mst=? order by l.at desc,l.id desc limit 200
            """, actor.mst());
    }

    // ---- Transfer of the manager role (R7.4) ----

    String digest(String uid, String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest((uid + ":transfer:" + code + ":" + pepper).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public record TransferStart(String username) {}
    public record Transfer(String username, String code, String after) {}

    private String transferTarget(String mst, String uid, String username) {
        String target = userByName(username);
        if (target.equals(uid)) throw conflict("Chọn một thành viên khác để chuyển quyền quản trị.");
        if (!"accountant".equals(roleOf(mst, target)))
            throw conflict("Chỉ chuyển quyền quản trị cho thành viên đang có quyền kế toán trong đơn vị.");
        return target;
    }

    @PostMapping("/transfer/code")
    public Map<String, Object> transferCode(@RequestAttribute("user") Map<String, Object> user, @RequestBody TransferStart input) {
        var actor = PortalActor.from(user);
        String uid = actor.owner(), mst = actor.mst();
        requireManager(mst, uid);
        String target = transferTarget(mst, uid, input == null ? null : input.username());
        var me = person(uid);
        if (me == null || me.get("email") == null || me.get("email").toString().isBlank())
            throw conflict("Tài khoản của bạn chưa có email để nhận mã. Cập nhật email với bộ phận hỗ trợ.");
        tx.executeWithoutResult(s -> limits.hit("transfer-code", uid, 5, Duration.ofHours(1),
            "Bạn đã xin mã quá nhiều lần. Thử lại sau ít phút."));
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        var unit = db.queryForList("select k_name from public.k_orgs where tax_code=?", String.class, mst);
        var who = person(target);
        tx.executeWithoutResult(s -> {
            db.update("""
                insert into portal_v2.action_code(user_id,purpose,digest,payload,attempts,sent_at,expires)
                values(?,'transfer',?,jsonb_build_object('mst',?::text,'target',?::text),0,now(),now()+interval '10 minutes')
                on conflict(user_id,purpose) do update set digest=excluded.digest,payload=excluded.payload,attempts=0,
                  sent_at=now(),expires=excluded.expires
                """, uid, digest(uid, code), mst, target);
            outbox.enqueue("E22:" + uid + ":" + UUID.randomUUID(), "E22", me.get("email").toString(), Map.of("code", code,
                "action", "chuyển quyền quản trị đơn vị " + (unit.isEmpty() ? mst : unit.get(0)) + " cho " + who.get("name")), 1, null, null);
        });
        return Map.of("sentTo", mask(me.get("email").toString()));
    }

    /** a***@example.com: enough to recognise the mailbox without showing the whole address. */
    static String mask(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return email;
        return email.charAt(0) + "***" + email.substring(at);
    }

    private enum Check { OK, WRONG, EXPIRED }

    @PostMapping("/transfer")
    public Map<String, Object> transfer(@RequestAttribute("user") Map<String, Object> user, @RequestBody Transfer input) {
        if (input == null) throw bad("Thiếu thông tin.");
        var actor = PortalActor.from(user);
        String uid = actor.owner(), mst = actor.mst();
        String after = Objects.toString(input.after(), "accountant");
        if (!Set.of("accountant", "leave").contains(after)) throw bad("Chọn giữ quyền kế toán hoặc rời đơn vị.");
        String code = Objects.toString(input.code(), "").replaceAll("\\s", "");
        if (!code.matches("[0-9]{6}")) throw bad("Mã xác nhận gồm 6 chữ số.");
        requireManager(mst, uid);
        String target = transferTarget(mst, uid, input.username());
        if ("leave".equals(after)) {
            if (owner(mst, uid)) throw conflict(OWNER_STAYS);
            if (home(mst, uid)) throw conflict(HOME_STAYS);
        }
        // The attempt counter must survive a wrong code, so the check commits on its own.
        Check check = tx.execute(s -> {
            var rows = db.queryForList("""
                update portal_v2.action_code set attempts=attempts+1 where user_id=? and purpose='transfer' and expires>now()
                returning digest,attempts,payload->>'mst' as mst,payload->>'target' as target
                """, uid);
            if (rows.isEmpty() || ((Number) rows.get(0).get("attempts")).intValue() > 5) {
                db.update("delete from portal_v2.action_code where user_id=? and purpose='transfer'", uid);
                return Check.EXPIRED;
            }
            var row = rows.get(0);
            if (!mst.equals(row.get("mst")) || !target.equals(row.get("target"))) return Check.EXPIRED;
            if (!MessageDigest.isEqual(row.get("digest").toString().getBytes(StandardCharsets.UTF_8),
                digest(uid, code).getBytes(StandardCharsets.UTF_8))) return Check.WRONG;
            db.update("delete from portal_v2.action_code where user_id=? and purpose='transfer'", uid);
            return Check.OK;
        });
        if (check == Check.EXPIRED) throw bad("Mã đã hết hiệu lực hoặc không dùng cho người này. Xin mã mới.");
        if (check == Check.WRONG) throw bad("Mã xác nhận không đúng.");
        tx.executeWithoutResult(s -> {
            db.update("""
                insert into portal_v2.unit_access(mst,user_id,role) values(?,?,'manager')
                on conflict(mst,user_id) do update set role='manager'
                """, mst, target);
            record(mst, uid, target, "transfer", "accountant", "manager");
            if ("leave".equals(after)) {
                remove(mst, uid);
                record(mst, uid, uid, "leave", "manager", null);
            } else {
                db.update("update portal_v2.unit_access set role='accountant' where mst=? and user_id=?", mst, uid);
                record(mst, uid, uid, "change", "manager", "accountant");
            }
        });
        return Map.of("transferred", true, "left", "leave".equals(after));
    }

    // ---- Leaving a unit (R7.4) ----

    /** Removes the grant and, outside the user's own organization, their voucher assignments in the unit. */
    private void remove(String mst, String uid) {
        db.update("delete from portal_v2.unit_access where mst=? and user_id=?", mst, uid);
        if (!home(mst, uid)) {
            db.update("delete from purchase.member where mst=? and uid=?", mst, uid);
            db.update("delete from portal_v2.voucher_signer where mst=? and uid=?", mst, uid);
        }
    }

    @PostMapping("/leave")
    public Map<String, Object> leave(@RequestAttribute("user") Map<String, Object> user) {
        var actor = PortalActor.from(user);
        String uid = actor.owner(), mst = actor.mst();
        if (home(mst, uid)) throw conflict(HOME_STAYS);
        if (owner(mst, uid)) throw conflict(OWNER_STAYS);
        tx.executeWithoutResult(s -> {
            // Locks the unit's grants so two managers cannot both leave at the same moment.
            var roles = db.queryForList("select user_id,role from portal_v2.unit_access where mst=? for update", mst);
            String mine = roles.stream().filter(r -> uid.equals(r.get("user_id"))).map(r -> r.get("role").toString()).findFirst().orElse(null);
            if (mine == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bạn không còn quyền trong đơn vị này.");
            long managers = roles.stream().filter(r -> "manager".equals(r.get("role"))).count();
            if ("manager".equals(mine) && managers <= 1) throw conflict(LAST_MANAGER);
            remove(mst, uid);
            record(mst, uid, uid, "leave", mine, null);
        });
        return Map.of("left", true);
    }
}
