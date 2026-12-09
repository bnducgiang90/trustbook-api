package org.klkt.klktaccouting.portal;

import org.klkt.klktaccouting.commerce.BookEnrollment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Spec P2 and P6: the first-run checklist of a unit's books, and loading the standard catalogs into a unit
 * that has none. The unit is the selected one (X-Portal-Unit) or the user's own.
 */
@RestController
@RequestMapping("/api/portal/onboarding")
public class PortalOnboarding {
    static final Set<String> MANUAL_STEPS = Set.of("balances", "partners", "invite", "voucher");
    private final JdbcTemplate db;
    private final CatalogGuard guard;

    public PortalOnboarding(DataSource source, CatalogGuard guard) {
        db = new JdbcTemplate(source);
        this.guard = guard;
    }

    @GetMapping
    public Map<String, Object> state(@RequestAttribute("user") Map<String, Object> user) {
        var actor = PortalActor.from(user);
        String mst = actor.mst();
        var row = db.queryForMap("""
            with marks as (select step from portal_v2.unit_onboarding where mst=?)
            select
              (select count(*) from public.tbldmtaikhoan where mst=?) as accounts,
              exists(select from public.tbldmtaikhoan where mst=? and (coalesce(du_no_dau_ky,0)<>0 or coalesce(du_co_dau_ky,0)<>0))
                or exists(select from public.tbldmtaikhoan_chitiet where mst=? and (coalesce(du_no_dau_ky,0)<>0 or coalesce(du_co_dau_ky,0)<>0))
                or exists(select from marks where step='balances') as balances,
              exists(select from public.tbldmkhachhang where mst=?) or exists(select from public.tbldmnhacungcap where mst=?)
                or exists(select from marks where step='partners') as partners,
              (select count(*) from portal_v2.unit_access where mst=?)>1 or exists(select from marks where step='invite') as invite,
              exists(select from public.tblchungtu_hdr where mst=?) or exists(select from marks where step='voucher') as voucher,
              exists(select from marks where step='hidden') as hidden,
              (select mode from portal_v2.unit_profile where mst=?) as mode
            """, mst, mst, mst, mst, mst, mst, mst, mst, mst);
        boolean manager = guard.mayEditChart(user);
        long accounts = ((Number) row.get("accounts")).longValue();
        var steps = new LinkedHashMap<String, Object>();
        steps.put("accounts", accounts > 0);
        for (String step : new String[]{"balances", "partners", "invite", "voucher"}) steps.put(step, Boolean.TRUE.equals(row.get(step)));
        var out = new LinkedHashMap<String, Object>();
        out.put("mst", mst);
        out.put("mode", row.get("mode"));
        out.put("accounts", accounts);
        out.put("manager", manager);
        out.put("canSeed", manager && accounts == 0);
        out.put("hidden", Boolean.TRUE.equals(row.get("hidden")));
        out.put("steps", steps);
        return out;
    }

    /** "Ẩn khung này", or a step the user marks as done by hand, such as a unit without opening balances. */
    @PostMapping("/steps/{step}")
    public Map<String, Object> mark(@RequestAttribute("user") Map<String, Object> user, @PathVariable String step) {
        var actor = PortalActor.from(user);
        if (!"hidden".equals(step) && !MANUAL_STEPS.contains(step)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        db.update("insert into portal_v2.unit_onboarding(mst,step,done_by) values(?,?,?) on conflict(mst,step) do nothing",
            actor.mst(), step, actor.owner());
        return state(user);
    }

    /** "Nạp danh mục mẫu": only for a unit with no account yet, and only by its manager. */
    @PostMapping("/seed-catalog")
    public Map<String, Object> seed(@RequestAttribute("user") Map<String, Object> user) {
        var actor = PortalActor.from(user);
        if (!guard.mayEditChart(user)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, CatalogGuard.CHART_REFUSED);
        if (Boolean.TRUE.equals(db.queryForObject("select exists(select from public.tbldmtaikhoan where mst=?)", Boolean.class, actor.mst())))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn vị đã có hệ thống tài khoản. Danh mục mẫu chỉ nạp cho sổ chưa có tài khoản nào.");
        db.update("insert into portal_v2.unit_profile(mst,mode) values(?,'sme') on conflict(mst) do nothing", actor.mst());
        var added = db.queryForList("""
            select public.sp_seed_unit_catalog(?,?,?) where exists(select from public.dm_template where code=? and state='published')
            """, Integer.class, actor.mst(), BookEnrollment.CATALOG_TEMPLATE, actor.owner(), BookEnrollment.CATALOG_TEMPLATE);
        if (added.isEmpty()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Danh mục mẫu chưa sẵn sàng. Liên hệ bộ phận hỗ trợ.");
        var out = state(user);
        out.put("added", added.get(0));
        return out;
    }
}
