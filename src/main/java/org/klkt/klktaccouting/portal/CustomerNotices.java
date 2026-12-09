package org.klkt.klktaccouting.portal;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * Spec P13: one bell for the customer across workspaces and units: plan and orders, book requests, access changes,
 * vouchers waiting for the person's review. Each item links to its screen. Groups can be muted in the app only;
 * transactional mail is still sent.
 */
@RestController
@RequestMapping("/api/portal/notices")
public class CustomerNotices {
    static final Map<String, String> GROUPS = new LinkedHashMap<>();
    static {
        GROUPS.put("service", "Gói dịch vụ và đơn hàng");
        GROUPS.put("books", "Mở sổ");
        GROUPS.put("access", "Quyền truy cập");
        GROUPS.put("vouchers", "Chứng từ chờ duyệt");
    }
    private final JdbcTemplate db;

    public CustomerNotices(DataSource source) {
        db = new JdbcTemplate(source);
    }

    private static String uid(Map<String, Object> user) {
        Object id = user.get("uid");
        if (id == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return id.toString();
    }

    private static Map<String, Object> item(String group, String title, Object at, String link) {
        var m = new LinkedHashMap<String, Object>();
        m.put("group", group);
        m.put("title", title);
        m.put("at", at);
        m.put("link", link);
        return m;
    }

    private static Instant instant(Object at) {
        if (at instanceof Timestamp t) return t.toInstant();
        if (at instanceof java.time.OffsetDateTime o) return o.toInstant();
        if (at instanceof Instant i) return i;
        try {
            return at == null ? Instant.EPOCH : Instant.parse(at.toString());
        } catch (Exception e) {
            return Instant.EPOCH;
        }
    }

    List<Map<String, Object>> items(String uid) {
        var out = new ArrayList<Map<String, Object>>();
        for (var r : db.queryForList("""
            select n.workspace,n.event_key,n.title,n.order_id,n.created_at from commerce.notice n
            join commerce.membership m on m.workspace=n.workspace and m.user_id=?
            where n.created_at>now()-interval '90 days' order by n.created_at desc limit 40
            """, uid)) {
            String key = Objects.toString(r.get("event_key"), "");
            boolean book = key.startsWith("book-") || key.startsWith("unit-");
            String link = "/portal/service?workspace=" + r.get("workspace") + (book ? "&tab=units" : r.get("order_id") != null ? "&order=" + r.get("order_id") : "");
            out.add(item(book ? "books" : "service", Objects.toString(r.get("title"), ""), r.get("created_at"), link));
        }
        for (var r : db.queryForList("""
            select l.mst,l.action,l.old_role,l.new_role,l.at,coalesce(k.k_name,l.mst) as unit from portal_v2.access_log l
            left join public.k_orgs k on k.tax_code=l.mst
            where l.target=? and l.actor<>l.target and l.at>now()-interval '90 days' order by l.at desc limit 20
            """, uid))
            out.add(item("access", r.get("unit") + ": " + UnitAccessChanges.change(Objects.toString(r.get("action"), ""),
                (String) r.get("old_role"), (String) r.get("new_role")), r.get("at"), "/portal/units"));
        for (var r : db.queryForList("""
            select v.mst,coalesce(k.k_name,v.mst) as unit,count(*) as n,max(coalesce((v.history->-1->>'at')::timestamptz,v.day::timestamptz)) as at
            from portal_v2.voucher_review v join purchase.member m on m.mst=v.mst and m.uid=? and m.reviewer
            left join public.k_orgs k on k.tax_code=v.mst
            where v.state='pending' and v.author<>m.uid group by v.mst,k.k_name
            """, uid))
            out.add(item("vouchers", r.get("unit") + ": " + r.get("n") + " chứng từ chờ bạn duyệt", r.get("at"), "/portal/voucher-reviews?unit=" + r.get("mst")));
        for (var r : db.queryForList("""
            select v.mst,v.title,coalesce(k.k_name,v.mst) as unit,coalesce((v.history->-1->>'at')::timestamptz,v.day::timestamptz) as at
            from portal_v2.voucher_review v left join public.k_orgs k on k.tax_code=v.mst
            where v.author=? and v.state='returned' order by 4 desc limit 20
            """, uid))
            out.add(item("vouchers", r.get("unit") + ": chứng từ " + r.get("title") + " bị trả lại", r.get("at"), "/portal/voucher-reviews?unit=" + r.get("mst")));
        out.sort(Comparator.comparing((Map<String, Object> m) -> instant(m.get("at"))).reversed());
        return out.size() > 50 ? new ArrayList<>(out.subList(0, 50)) : out;
    }

    @GetMapping
    public Object list(@RequestAttribute("user") Map<String, Object> user) {
        String uid = uid(user);
        var state = db.queryForList("select read_until,muted from portal_v2.notice_state where user_id=?", uid);
        Instant read = state.isEmpty() || state.get(0).get("read_until") == null ? Instant.EPOCH : instant(state.get(0).get("read_until"));
        List<String> muted = new ArrayList<>();
        if (!state.isEmpty() && state.get(0).get("muted") instanceof java.sql.Array a) {
            try {
                for (Object o : (Object[]) a.getArray()) muted.add(o.toString());
            } catch (java.sql.SQLException e) {
                muted = List.of();
            }
        }
        int unread = 0;
        var shown = new ArrayList<Map<String, Object>>();
        for (var m : items(uid)) {
            if (muted.contains(m.get("group").toString())) continue;
            boolean fresh = instant(m.get("at")).isAfter(read);
            m.put("unread", fresh);
            if (fresh) unread++;
            shown.add(m);
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("items", shown);
        out.put("unread", unread);
        out.put("muted", muted);
        out.put("groups", GROUPS);
        return out;
    }

    @PostMapping("/read")
    public Object read(@RequestAttribute("user") Map<String, Object> user) {
        db.update("""
            insert into portal_v2.notice_state(user_id,read_until) values(?,now())
            on conflict(user_id) do update set read_until=excluded.read_until,updated_at=now()
            """, uid(user));
        return Map.of("read", true);
    }

    public record Muted(List<String> groups) {}

    @PutMapping("/muted")
    public Object mute(@RequestAttribute("user") Map<String, Object> user, @RequestBody Muted in) {
        var groups = new TreeSet<String>();
        if (in != null && in.groups() != null) for (String g : in.groups()) {
            if (!GROUPS.containsKey(g)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nhóm thông báo không hợp lệ.");
            groups.add(g);
        }
        db.update("""
            insert into portal_v2.notice_state(user_id,muted) values(?,?::text[])
            on conflict(user_id) do update set muted=excluded.muted,updated_at=now()
            """, uid(user), "{" + String.join(",", groups) + "}");
        return Map.of("muted", groups);
    }
}
