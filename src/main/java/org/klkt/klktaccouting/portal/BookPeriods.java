package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.util.*;

/**
 * Spec P12: the unit manager locks the books month by month. A locked month refuses every voucher dated in it
 * (database guard on the voucher tables). Unlocking needs a reason; both are logged. Every saved change of a voucher
 * keeps the state before it (database trigger), shown in the voucher's history.
 */
@RestController
public class BookPeriods {
    private final JdbcTemplate db;
    private final ObjectMapper json = new ObjectMapper();

    public BookPeriods(DataSource source) {
        db = new JdbcTemplate(source);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private boolean manager(PortalActor a) {
        return Boolean.TRUE.equals(db.queryForObject(
            "select exists(select from portal_v2.unit_access where mst=? and user_id=? and role='manager')", Boolean.class, a.mst(), a.owner()));
    }

    private static int year(Map<String, Object> user, Integer asked) {
        if (asked != null) {
            if (asked < 2000 || asked > 2100) throw bad("Chọn năm tài chính.");
            return asked;
        }
        Object fy = user.get("financialYear");
        try {
            return fy == null ? LocalDate.now().getYear() : Integer.parseInt(fy.toString());
        } catch (NumberFormatException e) {
            return LocalDate.now().getYear();
        }
    }

    @GetMapping("/api/portal/periods")
    public Object list(@RequestAttribute("user") Map<String, Object> user, @RequestParam(required = false) Integer year) {
        var a = PortalActor.from(user);
        int y = year(user, year);
        var months = db.queryForList("""
            select to_char(m,'YYYY-MM-DD') as month,l.locked_at,coalesce(nullif(u.fullname,''),u.email,u.username,l.locked_by) as locked_by,
                   (select count(*) from public.tblchungtu_hdr h where h.mst=? and h.ngay_ct>=m and h.ngay_ct<m+interval '1 month') as vouchers
            from generate_series(make_date(?,1,1),make_date(?,12,1),interval '1 month') m
            left join portal_v2.period_lock l on l.mst=? and l.month=m::date
            left join public.k_users u on u.u_id=l.locked_by
            order by m
            """, a.mst(), y, y, a.mst());
        var log = db.queryForList("""
            select to_char(g.month,'YYYY-MM-DD') as month,g.action,g.reason,g.at,coalesce(nullif(u.fullname,''),u.email,u.username,g.actor) as actor
            from portal_v2.period_log g left join public.k_users u on u.u_id=g.actor
            where g.mst=? and extract(year from g.month)=? order by g.at desc limit 50
            """, a.mst(), y);
        var out = new LinkedHashMap<String, Object>();
        out.put("year", y);
        out.put("manager", manager(a));
        out.put("months", months);
        out.put("log", log);
        return out;
    }

    public record Change(LocalDate month, String reason) {}

    private LocalDate month(Change in) {
        if (in == null || in.month() == null) throw bad("Chọn tháng.");
        return in.month().withDayOfMonth(1);
    }

    @Transactional
    @PostMapping("/api/portal/periods/lock")
    public Object lock(@RequestAttribute("user") Map<String, Object> user, @RequestBody Change in) {
        var a = PortalActor.from(user);
        if (!manager(a)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Chỉ quản trị đơn vị khóa được sổ.");
        LocalDate m = month(in);
        if (m.isAfter(LocalDate.now().withDayOfMonth(1))) throw bad("Không khóa trước tháng chưa tới.");
        if (db.update("insert into portal_v2.period_lock(mst,month,locked_by) values(?,?,?) on conflict do nothing", a.mst(), m, a.owner()) == 1)
            db.update("insert into portal_v2.period_log(mst,month,action,reason,actor) values(?,?,'lock',?,?)", a.mst(), m,
                Objects.toString(in.reason(), "").strip(), a.owner());
        return Map.of("month", m.toString(), "locked", true);
    }

    @Transactional
    @PostMapping("/api/portal/periods/unlock")
    public Object unlock(@RequestAttribute("user") Map<String, Object> user, @RequestBody Change in) {
        var a = PortalActor.from(user);
        if (!manager(a)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Chỉ quản trị đơn vị mở khóa được sổ.");
        LocalDate m = month(in);
        String reason = Objects.toString(in.reason(), "").strip();
        if (reason.length() < 5 || reason.length() > 500) throw bad("Ghi lý do mở khóa, từ 5 đến 500 ký tự.");
        if (db.update("delete from portal_v2.period_lock where mst=? and month=?", a.mst(), m) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Kỳ này đang mở.");
        db.update("insert into portal_v2.period_log(mst,month,action,reason,actor) values(?,?,'unlock',?,?)", a.mst(), m, reason, a.owner());
        return Map.of("month", m.toString(), "locked", false);
    }

    /** Versions of one voucher, oldest first: each with who saved the next change and when; the last one is the voucher now. */
    @GetMapping("/api/portal/vouchers/{id}/history")
    public Object history(@RequestAttribute("user") Map<String, Object> user, @PathVariable String id) {
        var a = PortalActor.from(user);
        var now = db.queryForList("""
            select jsonb_build_object('header',to_jsonb(h),'lines',coalesce((select jsonb_agg(to_jsonb(d) order by d.dong_ct,d.id)
              from public.tblchungtu_dtl_hachtoan d where d.mst=h.mst and d.hdr_id=h.id),'[]'::jsonb))::text
            from public.tblchungtu_hdr h where h.mst=? and h.id=?
            """, String.class, a.mst(), id);
        var changes = db.queryForList("""
            select v.op,v.at,coalesce(nullif(u.fullname,''),u.email,u.username,v.actor) as actor,v.before::text as before
            from portal_v2.voucher_history v
            left join lateral (select fullname,email,username from public.k_users k where k.username=v.actor or k.u_id=v.actor limit 1) u on true
            where v.mst=? and v.hdr_id=? order by v.id
            """, a.mst(), id);
        if (now.isEmpty() && changes.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var versions = new ArrayList<Map<String, Object>>();
        for (var c : changes) {
            var v = new LinkedHashMap<String, Object>();
            v.put("state", read(c.get("before")));
            v.put("changedBy", c.get("actor"));
            v.put("changedAt", c.get("at"));
            v.put("change", c.get("op"));
            versions.add(v);
        }
        if (!now.isEmpty()) {
            var v = new LinkedHashMap<String, Object>();
            v.put("state", read(now.get(0)));
            v.put("current", true);
            versions.add(v);
        }
        return Map.of("versions", versions);
    }

    private Object read(Object text) {
        try {
            return json.readTree(Objects.toString(text, "{}"));
        } catch (Exception e) {
            return Map.of();
        }
    }
}
