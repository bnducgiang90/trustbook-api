package org.klkt.klktaccouting.portal;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.*;

/**
 * Spec P10: opening balances of a unit. Four tabs (accounts, partner details, stock, fixed assets), each editable
 * in the table or through the shared Excel import frame (same contract as the catalog import, R6.7). The manager
 * locks them once totals and details agree; reopening needs a reason. The database refuses opening changes while locked.
 */
@RestController
@RequestMapping("/api/portal/opening")
public class OpeningBalances {
    static final int MAX_ROWS = 5000;
    static final Set<String> TABS = Set.of("accounts", "details", "stock", "assets");
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    public OpeningBalances(DataSource source, PlatformTransactionManager transactions) {
        db = new JdbcTemplate(source);
        tx = new TransactionTemplate(transactions);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static Map<String, Object> column(String field, String label, boolean required) {
        var c = new LinkedHashMap<String, Object>();
        c.put("field", field);
        c.put("label", label);
        c.put("required", required);
        return c;
    }

    static Map<String, Object> spec(String tab) {
        var out = new LinkedHashMap<String, Object>();
        out.put("maxRows", MAX_ROWS);
        switch (tab) {
            case "accounts" -> {
                out.put("title", "Số dư tài khoản");
                out.put("columns", List.of(column("account", "Số hiệu tài khoản", true), column("debit", "Dư Nợ đầu kỳ", false), column("credit", "Dư Có đầu kỳ", false)));
                out.put("example", Map.of("account", "1111", "debit", 15000000, "credit", 0));
            }
            case "details" -> {
                out.put("title", "Số dư công nợ chi tiết");
                out.put("columns", List.of(column("account", "Số hiệu tài khoản", true), column("code", "Mã chi tiết", true), column("name", "Tên chi tiết", false),
                    column("debit", "Dư Nợ đầu kỳ", false), column("credit", "Dư Có đầu kỳ", false)));
                out.put("example", Map.of("account", "131", "code", "KH001", "name", "Công ty Minh An", "debit", 5000000, "credit", 0));
            }
            case "stock" -> {
                out.put("title", "Tồn kho đầu kỳ");
                out.put("columns", List.of(column("code", "Mã vật tư", true), column("warehouse", "Mã kho", true), column("quantity", "Số lượng đầu kỳ", false),
                    column("amount", "Giá trị đầu kỳ", false)));
                out.put("example", Map.of("code", "VT001", "warehouse", "K01", "quantity", 10, "amount", 2500000));
            }
            case "assets" -> {
                out.put("title", "Tài sản cố định đầu kỳ");
                out.put("columns", List.of(column("code", "Mã tài sản", true), column("cost", "Nguyên giá", false), column("depreciation", "Hao mòn lũy kế", false)));
                out.put("example", Map.of("code", "TS001", "cost", 120000000, "depreciation", 30000000));
            }
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return out;
    }

    private boolean manager(PortalActor a) {
        return Boolean.TRUE.equals(db.queryForObject(
            "select exists(select from portal_v2.unit_access where mst=? and user_id=? and role='manager')", Boolean.class, a.mst(), a.owner()));
    }

    private boolean locked(String mst) {
        return !db.queryForList("select 1 from portal_v2.opening_lock where mst=?", mst).isEmpty();
    }

    /** The first fiscal year of the unit: stock openings belong to it. */
    private int year(String mst) {
        Integer y = db.queryForObject("select min(namtc) from public.tbldmnamtaichinh where mst=?", Integer.class, mst);
        return y == null ? java.time.LocalDate.now().getYear() : y;
    }

    // ---- reading ----

    private List<Map<String, Object>> accounts(String mst) {
        return db.queryForList("""
            select a.sohieutk as account,a.ten_tk as name,nullif(btrim(a.sohieutk_cha),'') as parent,
                   coalesce(a.du_no_dau_ky,0) as debit,coalesce(a.du_co_dau_ky,0) as credit,
                   not exists(select from public.tbldmtaikhoan c where c.mst=a.mst and nullif(btrim(c.sohieutk_cha),'')=a.sohieutk) as leaf,
                   coalesce(a.chitiet_doituong,0)=1 or coalesce(a.co_chitiet,0)=1 as detail,coalesce(a.tk_vattu_hanghoa,0)=1 as stock
            from public.tbldmtaikhoan a where a.mst=? order by a.sohieutk
            """, mst);
    }

    private List<Map<String, Object>> rows(String tab, String mst) {
        return switch (tab) {
            case "accounts" -> db.queryForList("""
                select a.sohieutk as account,a.ten_tk as name,coalesce(a.du_no_dau_ky,0) as debit,coalesce(a.du_co_dau_ky,0) as credit
                from public.tbldmtaikhoan a where a.mst=?
                  and not exists(select from public.tbldmtaikhoan c where c.mst=a.mst and nullif(btrim(c.sohieutk_cha),'')=a.sohieutk)
                order by a.sohieutk
                """, mst);
            case "details" -> db.queryForList("""
                select sohieutk as account,ma_chitiet as code,ten_chitiet as name,coalesce(du_no_dau_ky,0) as debit,coalesce(du_co_dau_ky,0) as credit
                from public.tbldmtaikhoan_chitiet where mst=? order by sohieutk,ma_chitiet limit ?
                """, mst, MAX_ROWS);
            case "stock" -> db.queryForList("""
                select ma_vattu as code,ten_vattu as name,ma_kho as warehouse,sohieutk as account,dvt as unit,
                       coalesce(luong_dau_ky,0) as quantity,coalesce(gia_tri_dau_ky,0) as amount
                from public.tbldmvattu_hanghoa where mst=? and (nam=? or nam is null) order by ma_kho,ma_vattu limit ?
                """, mst, year(mst), MAX_ROWS);
            case "assets" -> db.queryForList("""
                select ma_taisan as code,ten_taisan as name,sohieutk as account,coalesce(nguyengia,0) as cost,coalesce(haomon_luyke,0) as depreciation
                from public.tbldmtaisan where mst=? order by ma_taisan limit ?
                """, mst, MAX_ROWS);
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        };
    }

    private static BigDecimal dec(Object v) {
        return v == null ? BigDecimal.ZERO : v instanceof BigDecimal b ? b : new BigDecimal(v.toString());
    }

    private static String money(BigDecimal v) {
        return String.format(Locale.ROOT, "%,.0f", v).replace(',', '.');
    }

    /** What stands in the way of the lock, in words the accountant can act on. */
    List<String> checks(String mst) {
        var issues = new ArrayList<String>();
        var totals = db.queryForMap("""
            select coalesce(sum(coalesce(du_no_dau_ky,0)),0) as d,coalesce(sum(coalesce(du_co_dau_ky,0)),0) as c from public.tbldmtaikhoan a where a.mst=?
              and not exists(select from public.tbldmtaikhoan x where x.mst=a.mst and nullif(btrim(x.sohieutk_cha),'')=a.sohieutk)
            """, mst);
        if (dec(totals.get("d")).compareTo(dec(totals.get("c"))) != 0)
            issues.add("Tổng dư Nợ " + money(dec(totals.get("d"))) + " khác tổng dư Có " + money(dec(totals.get("c"))) + ".");
        for (var r : db.queryForList("""
            select d.sohieutk as account,sum(coalesce(d.du_no_dau_ky,0)) as dd,sum(coalesce(d.du_co_dau_ky,0)) as dc,
                   coalesce(max(a.du_no_dau_ky),0) as ad,coalesce(max(a.du_co_dau_ky),0) as ac
            from public.tbldmtaikhoan_chitiet d left join public.tbldmtaikhoan a on a.mst=d.mst and a.sohieutk=d.sohieutk
            where d.mst=? group by d.sohieutk
            having sum(coalesce(d.du_no_dau_ky,0))<>coalesce(max(a.du_no_dau_ky),0) or sum(coalesce(d.du_co_dau_ky,0))<>coalesce(max(a.du_co_dau_ky),0)
            order by 1
            """, mst))
            issues.add("TK " + r.get("account") + ": chi tiết đối tượng Nợ " + money(dec(r.get("dd"))) + ", Có " + money(dec(r.get("dc")))
                + " chưa khớp tài khoản Nợ " + money(dec(r.get("ad"))) + ", Có " + money(dec(r.get("ac"))) + ".");
        for (var r : db.queryForList("""
            select v.sohieutk as account,sum(coalesce(v.gia_tri_dau_ky,0)) as stock,
                   coalesce(max(a.du_no_dau_ky),0)-coalesce(max(a.du_co_dau_ky),0) as book
            from public.tbldmvattu_hanghoa v left join public.tbldmtaikhoan a on a.mst=v.mst and a.sohieutk=v.sohieutk
            where v.mst=? and (v.nam=? or v.nam is null) group by v.sohieutk
            having sum(coalesce(v.gia_tri_dau_ky,0))<>coalesce(max(a.du_no_dau_ky),0)-coalesce(max(a.du_co_dau_ky),0)
            order by 1
            """, mst, year(mst)))
            issues.add("TK " + r.get("account") + ": tồn kho đầu kỳ " + money(dec(r.get("stock"))) + " chưa khớp số dư tài khoản " + money(dec(r.get("book"))) + ".");
        for (var r : db.queryForList("""
            select t.sohieutk as account,sum(coalesce(t.nguyengia,0)) as cost,coalesce(max(a.du_no_dau_ky),0) as book
            from public.tbldmtaisan t left join public.tbldmtaikhoan a on a.mst=t.mst and a.sohieutk=t.sohieutk
            where t.mst=? group by t.sohieutk having sum(coalesce(t.nguyengia,0))<>coalesce(max(a.du_no_dau_ky),0) order by 1
            """, mst))
            issues.add("TK " + r.get("account") + ": nguyên giá tài sản " + money(dec(r.get("cost"))) + " chưa khớp dư Nợ " + money(dec(r.get("book"))) + ".");
        var wear = db.queryForMap("""
            select (select coalesce(sum(coalesce(haomon_luyke,0)),0) from public.tbldmtaisan where mst=?) as assets,
                   (select coalesce(sum(coalesce(du_co_dau_ky,0)-coalesce(du_no_dau_ky,0)),0) from public.tbldmtaikhoan a where a.mst=? and a.sohieutk like '214%'
                      and not exists(select from public.tbldmtaikhoan x where x.mst=a.mst and nullif(btrim(x.sohieutk_cha),'')=a.sohieutk)) as book
            """, mst, mst);
        if (dec(wear.get("assets")).compareTo(dec(wear.get("book"))) != 0)
            issues.add("Hao mòn lũy kế của tài sản " + money(dec(wear.get("assets"))) + " chưa khớp dư Có TK 214 " + money(dec(wear.get("book"))) + ".");
        return issues;
    }

    @GetMapping
    public Object state(@RequestAttribute("user") Map<String, Object> user) {
        var a = PortalActor.from(user);
        var lock = db.queryForList("""
            select l.locked_at,coalesce(nullif(u.fullname,''),u.email,u.username,l.locked_by) as locked_by
            from portal_v2.opening_lock l left join public.k_users u on u.u_id=l.locked_by where l.mst=?
            """, a.mst());
        var out = new LinkedHashMap<String, Object>();
        out.put("locked", !lock.isEmpty());
        out.put("lockedAt", lock.isEmpty() ? null : lock.get(0).get("locked_at"));
        out.put("lockedBy", lock.isEmpty() ? null : lock.get(0).get("locked_by"));
        out.put("manager", manager(a));
        out.put("year", year(a.mst()));
        var opened = db.queryForList("select min(ngay_nhap_so_du)::date::text from public.tblthongtindoanhnghiep where mst=?", String.class, a.mst());
        out.put("openingDate", opened.isEmpty() ? null : opened.get(0));
        out.put("accounts", accounts(a.mst()));
        out.put("details", rows("details", a.mst()));
        out.put("stock", rows("stock", a.mst()));
        out.put("assets", rows("assets", a.mst()));
        out.put("issues", checks(a.mst()));
        out.put("log", db.queryForList("""
            select g.action,g.reason,g.at,coalesce(nullif(u.fullname,''),u.email,u.username,g.actor) as actor
            from portal_v2.opening_log g left join public.k_users u on u.u_id=g.actor where g.mst=? order by g.at desc limit 20
            """, a.mst()));
        return out;
    }

    @GetMapping("/{tab}/columns")
    public Object columns(@PathVariable String tab) {
        return spec(tab);
    }

    @GetMapping("/{tab}/export")
    public Object export(@RequestAttribute("user") Map<String, Object> user, @PathVariable String tab) {
        spec(tab);
        return Map.of("rows", rows(tab, PortalActor.from(user).mst()));
    }

    // ---- writing ----

    /** Amounts from the sheet or the table: numbers, or text with dot thousands and an optional comma decimal. */
    static BigDecimal amount(Object v) {
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof Number n) return new BigDecimal(n.toString());
        String s = v.toString().replace(" ", "").strip();
        if (s.isEmpty()) return BigDecimal.ZERO;
        // Same reading as the catalog import: 1.250 is one thousand two hundred fifty, 12,5 is twelve and a half.
        try {
            return CatalogTransfer.number(s, "Số tiền");
        } catch (IllegalArgumentException e) {
            throw new NumberFormatException(s);
        }
    }

    private static String text(Object v) {
        return v == null ? "" : v.toString().strip();
    }

    public record Import(String mode, boolean dryRun, List<Map<String, Object>> rows) {}

    @PostMapping("/{tab}/import")
    public ResponseEntity<Object> importRows(@RequestAttribute("user") Map<String, Object> user, @PathVariable String tab, @RequestBody Import in) {
        spec(tab);
        var a = PortalActor.from(user);
        if (in == null || in.rows() == null || in.rows().isEmpty()) throw bad("Chưa có dòng nào.");
        if (in.rows().size() > MAX_ROWS) throw bad("Mỗi lần ghi tối đa " + MAX_ROWS + " dòng.");
        if (locked(a.mst())) throw new ResponseStatusException(HttpStatus.CONFLICT, "Số dư đầu kỳ đã chốt. Quản trị đơn vị cần mở lại trước khi sửa.");
        var issues = new ArrayList<Map<String, Object>>();
        var plan = new ArrayList<Object[]>();
        var seen = new HashSet<String>();
        int year = year(a.mst());
        Set<String> leaves = new HashSet<>(db.queryForList("""
            select a.sohieutk from public.tbldmtaikhoan a where a.mst=?
              and not exists(select from public.tbldmtaikhoan c where c.mst=a.mst and nullif(btrim(c.sohieutk_cha),'')=a.sohieutk)
            """, String.class, a.mst()));
        Set<String> all = new HashSet<>(db.queryForList("select sohieutk from public.tbldmtaikhoan where mst=?", String.class, a.mst()));
        for (int i = 0; i < in.rows().size(); i++) {
            var r = in.rows().get(i);
            int line = r.get("_line") instanceof Number n ? n.intValue() : i + 2;
            var problems = new ArrayList<String>();
            BigDecimal x = BigDecimal.ZERO, y = BigDecimal.ZERO;
            String[] fields = switch (tab) {
                case "accounts", "details" -> new String[]{"debit", "credit"};
                case "stock" -> new String[]{"quantity", "amount"};
                default -> new String[]{"cost", "depreciation"};
            };
            try {
                x = amount(r.get(fields[0]));
                y = amount(r.get(fields[1]));
                if (x.signum() < 0 || y.signum() < 0) problems.add("Số âm không hợp lệ.");
                if (x.scale() > 2 || y.scale() > 2 || x.precision() > 20 || y.precision() > 20) problems.add("Số quá dài.");
            } catch (NumberFormatException e) {
                problems.add("Số tiền hoặc số lượng không đọc được.");
            }
            String key;
            switch (tab) {
                case "accounts" -> {
                    String acc = text(r.get("account"));
                    key = acc;
                    if (!all.contains(acc)) problems.add("Chưa có tài khoản " + acc + " trong hệ thống tài khoản.");
                    else if (!leaves.contains(acc)) problems.add("TK " + acc + " có tài khoản con. Ghi số dư vào tài khoản chi tiết nhất.");
                    plan.add(new Object[]{acc, x, y});
                }
                case "details" -> {
                    String acc = text(r.get("account")), code = text(r.get("code")), name = text(r.get("name"));
                    key = acc + "|" + code;
                    if (!all.contains(acc)) problems.add("Chưa có tài khoản " + acc + " trong hệ thống tài khoản.");
                    if (code.isEmpty() || code.length() > 50) problems.add("Mã chi tiết từ 1 đến 50 ký tự.");
                    if (name.length() > 200) problems.add("Tên chi tiết tối đa 200 ký tự.");
                    plan.add(new Object[]{acc, code, name, x, y});
                }
                case "stock" -> {
                    String code = text(r.get("code")), wh = text(r.get("warehouse"));
                    key = wh + "|" + code;
                    long n = db.queryForObject("select count(*) from public.tbldmvattu_hanghoa where mst=? and ma_vattu=? and ma_kho=? and (nam=? or nam is null)",
                        Long.class, a.mst(), code, wh, year);
                    if (n == 0) problems.add("Chưa có vật tư " + code + " ở kho " + wh + " trong danh mục năm " + year + ".");
                    if (n > 1) problems.add("Vật tư " + code + " ở kho " + wh + " có nhiều dòng trong danh mục. Sửa danh mục trước.");
                    plan.add(new Object[]{code, wh, x, y});
                }
                default -> {
                    String code = text(r.get("code"));
                    key = code;
                    long n = db.queryForObject("select count(*) from public.tbldmtaisan where mst=? and ma_taisan=?", Long.class, a.mst(), code);
                    if (n == 0) problems.add("Chưa có tài sản " + code + " trong danh mục.");
                    if (n > 1) problems.add("Mã tài sản " + code + " có nhiều dòng trong danh mục. Sửa danh mục trước.");
                    if (y.compareTo(x) > 0) problems.add("Hao mòn lũy kế lớn hơn nguyên giá.");
                    plan.add(new Object[]{code, x, y});
                }
            }
            if (!seen.add(key)) problems.add("Dòng trùng với một dòng phía trên.");
            for (String p : problems) issues.add(Map.of("row", line, "message", p));
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("added", 0);
        out.put("updated", in.rows().size());
        out.put("skipped", 0);
        out.put("issues", issues);
        if (!issues.isEmpty()) return ResponseEntity.unprocessableEntity().body(out);
        if (in.dryRun()) return ResponseEntity.ok(out);
        tx.executeWithoutResult(s -> {
            db.queryForList("select pg_advisory_xact_lock(hashtext(?))", "opening:" + a.mst());
            if (locked(a.mst())) throw new ResponseStatusException(HttpStatus.CONFLICT, "Số dư đầu kỳ vừa được chốt.");
            for (Object[] p : plan) switch (tab) {
                case "accounts" -> db.update("update public.tbldmtaikhoan set du_no_dau_ky=?,du_co_dau_ky=? where mst=? and sohieutk=?", p[1], p[2], a.mst(), p[0]);
                case "details" -> db.update("""
                    insert into public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,du_no_dau_ky,du_co_dau_ky,su_dung,trang_thai)
                    values(?,?,?,nullif(?,''),?,?,true,1)
                    on conflict(mst,sohieutk,ma_chitiet) do update set du_no_dau_ky=excluded.du_no_dau_ky,du_co_dau_ky=excluded.du_co_dau_ky,
                      ten_chitiet=coalesce(excluded.ten_chitiet,public.tbldmtaikhoan_chitiet.ten_chitiet)
                    """, a.mst(), p[0], p[1], p[2], p[3], p[4]);
                case "stock" -> db.update("update public.tbldmvattu_hanghoa set luong_dau_ky=?,gia_tri_dau_ky=?,nam=? where mst=? and ma_vattu=? and ma_kho=? and (nam=? or nam is null)",
                    p[2], p[3], year, a.mst(), p[0], p[1], year);
                default -> db.update("update public.tbldmtaisan set nguyengia=?,haomon_luyke=?,giatri_conlai=? where mst=? and ma_taisan=?",
                    p[1], p[2], ((BigDecimal) p[1]).subtract((BigDecimal) p[2]), a.mst(), p[0]);
            }
            if (tab.equals("accounts")) rollUp(a.mst());
        });
        return ResponseEntity.ok(out);
    }

    /** Parent accounts carry the sum of their detail accounts, as the opening check expects. */
    void rollUp(String mst) {
        db.update("""
            with recursive acc as (
              select sohieutk as code,nullif(btrim(sohieutk_cha),'') as parent,coalesce(du_no_dau_ky,0) as d,coalesce(du_co_dau_ky,0) as c
              from public.tbldmtaikhoan where mst=?
            ), leaf as (select * from acc a where not exists(select from acc b where b.parent=a.code)),
            up(code,anc,d,c,depth) as (
              select code,parent,d,c,1 from leaf where parent is not null
              union all select u.code,a.parent,u.d,u.c,u.depth+1 from up u join acc a on a.code=u.anc where a.parent is not null and u.depth<20
            ), sums as (select anc,sum(d) as d,sum(c) as c from up group by anc)
            update public.tbldmtaikhoan t set du_no_dau_ky=coalesce(s.d,0),du_co_dau_ky=coalesce(s.c,0)
            from acc a left join sums s on s.anc=a.code
            where t.mst=? and t.sohieutk=a.code and exists(select from acc b where b.parent=a.code)
              and (coalesce(t.du_no_dau_ky,0)<>coalesce(s.d,0) or coalesce(t.du_co_dau_ky,0)<>coalesce(s.c,0))
            """, mst, mst);
    }

    public record Reason(String reason) {}

    @PostMapping("/lock")
    public Object lock(@RequestAttribute("user") Map<String, Object> user) {
        var a = PortalActor.from(user);
        if (!manager(a)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Chỉ quản trị đơn vị chốt được số dư đầu kỳ.");
        return tx.execute(s -> {
            db.queryForList("select pg_advisory_xact_lock(hashtext(?))", "opening:" + a.mst());
            rollUp(a.mst());
            var issues = checks(a.mst());
            if (!issues.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Chưa chốt được: " + issues.get(0));
            if (db.update("insert into portal_v2.opening_lock(mst,locked_by) values(?,?) on conflict do nothing", a.mst(), a.owner()) == 1)
                db.update("insert into portal_v2.opening_log(mst,action,actor) values(?,'lock',?)", a.mst(), a.owner());
            return Map.of("locked", true);
        });
    }

    @PostMapping("/unlock")
    public Object unlock(@RequestAttribute("user") Map<String, Object> user, @RequestBody Reason in) {
        var a = PortalActor.from(user);
        if (!manager(a)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Chỉ quản trị đơn vị mở lại được số dư đầu kỳ.");
        String reason = in == null ? "" : text(in.reason());
        if (reason.length() < 5 || reason.length() > 500) throw bad("Ghi lý do mở lại, từ 5 đến 500 ký tự.");
        return tx.execute(s -> {
            if (db.update("delete from portal_v2.opening_lock where mst=?", a.mst()) == 0)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Số dư đầu kỳ đang mở.");
            db.update("insert into portal_v2.opening_log(mst,action,reason,actor) values(?,'unlock',?,?)", a.mst(), reason, a.owner());
            return Map.of("locked", false);
        });
    }
}
