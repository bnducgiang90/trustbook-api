package org.klkt.klktaccouting.commerce;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.util.*;

/**
 * Spec P3: the short signup. One step takes the unit, the buyer and the order: the workspace is created on the way
 * (R3.1) and the book request waits for the payment (R3.2). Approving the payment can open the books (R3.3, R3.4).
 */
@RestController
@RequestMapping("/api/commerce")
public class SignupOrders {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CommerceService commerce;
    private final CommercePartners registry;
    private final BookEnrollment books;
    static final int TRIAL_DAYS = 14, TRIAL_UNITS = 1, TRIAL_SEATS = 2;

    public SignupOrders(DataSource source, PlatformTransactionManager transactions, CommerceService commerce, CommercePartners registry,
                        BookEnrollment books) {
        this.db = new JdbcTemplate(source);
        this.tx = new TransactionTemplate(transactions);
        this.commerce = commerce;
        this.registry = registry;
        this.books = books;
    }

    public record Unit(String mst, String name, String address, String mode, LocalDate opened) {}
    public record Signup(UUID requestId, String plan, int months, String version, String termsVersion, boolean consent,
                         boolean sameBuyer, String buyerKind, String buyer, String taxCode, String address, String email,
                         String phone, long total, Unit unit) {}

    static String mst(String value) {
        String raw = value == null ? "" : value.strip();
        if (!raw.matches("[0-9]{10}(-?[0-9]{3})?")) throw CommerceService.bad("Mã số thuế đơn vị cần 10 hoặc 13 chữ số.");
        String digits = raw.replace("-", "");
        return digits.length() == 13 ? digits.substring(0, 10) + "-" + digits.substring(10) : digits;
    }

    /**
     * The books open with the payment or the trial unless the registry says the tax code is not active. Everything else
     * that staff would want to look at (no registry answer, another buyer, a check digit that does not match) is kept as
     * a note to check after the book is open, so a new customer never waits for a person to start working.
     */
    static List<String> openBlockers(String unitMst, String buyerTax, CommercePartners.TaxRecord record) {
        var out = new ArrayList<String>();
        if (record != null && !"active".equalsIgnoreCase(Objects.toString(record.status(), ""))) out.add("Tra cứu MST không báo đang hoạt động.");
        return out;
    }

    /** What staff check after the book is open. Empty when the registry confirmed the unit and the buyer is the unit. */
    static List<String> checkLater(String unitMst, String buyerTax, CommercePartners.TaxRecord record) {
        var out = new ArrayList<String>();
        if (!unitMst.replace("-", "").equals(Objects.toString(buyerTax, "").replace("-", "")))
            out.add("Bên mua khác đơn vị dùng sổ.");
        if (record == null) out.add("Chưa tra cứu được MST, đối chiếu tên và địa chỉ với cơ quan thuế.");
        if (!checkDigit(unitMst)) out.add("MST không khớp số kiểm tra, có thể gõ nhầm.");
        return out;
    }

    /** The tenth digit of a Vietnamese tax code is 10 minus the weighted sum of the first nine, modulo 11. */
    static boolean checkDigit(String mst) {
        String digits = Objects.toString(mst, "").replace("-", "");
        if (!digits.matches("[0-9]{10}([0-9]{3})?")) return false;
        int[] weights = {31, 29, 23, 19, 17, 13, 7, 5, 3};
        int sum = 0;
        for (int i = 0; i < 9; i++) sum += weights[i] * (digits.charAt(i) - '0');
        return 10 - sum % 11 == digits.charAt(9) - '0';
    }

    @PostMapping("/signup/orders")
    public Map<String, Object> place(@RequestAttribute("user") Map<String, Object> user, @RequestBody Signup in) {
        String uid = OpsAccess.uid(user);
        if (in == null || in.requestId() == null || in.unit() == null) throw CommerceService.bad("Thiếu thông tin đơn vị hoặc đơn hàng.");
        var unit = in.unit();
        String code = mst(unit.mst());
        String name = CommerceService.field(unit.name(), 150);
        String address = Objects.toString(unit.address(), "").strip();
        if (address.length() > 300) throw CommerceService.bad("Địa chỉ đơn vị tối đa 300 ký tự.");
        if (unit.opened() == null || unit.opened().getYear() < 2000 || unit.opened().getYear() > 2100)
            throw CommerceService.bad("Chọn ngày bắt đầu ghi sổ.");
        CommerceService.checkMode(in.plan(), unit.mode(), true);
        String buyerKind = in.sameBuyer() ? ("household".equals(unit.mode()) ? "household" : "company") : in.buyerKind();
        String buyer = in.sameBuyer() ? name : in.buyer();
        String taxCode = in.sameBuyer() ? code : in.taxCode();
        String buyerAddress = in.sameBuyer() ? address : in.address();
        // The registry may be slow; ask it before any lock is taken.
        var record = registry.find(code);
        var blockers = openBlockers(code, taxCode, record);
        var later = checkLater(code, taxCode, record);
        return tx.execute(s -> {
            db.queryForList("select pg_advisory_xact_lock(hashtext(?))", "signup:" + uid);
            var prior = db.queryForList("select workspace from commerce.orders where id=? and created_by=?", in.requestId(), uid);
            if (prior.isEmpty() && !db.queryForList("select 1 from public.k_orgs where replace(tax_code,'-','')=?", code.replace("-", "")).isEmpty())
                throw CommerceService.conflict("Đơn vị này đã có sổ trên TrustBook. Nhờ quản trị đơn vị cấp quyền cho email của bạn.");
            UUID wid;
            if (!prior.isEmpty()) wid = (UUID) prior.get(0).get("workspace");
            else {
                // R3.1: reuse the customer's own workspace; one with an active plan adds units in the Units tab instead (R3.7).
                var spaces = db.queryForList("""
                    select w.id,w.plan from commerce.workspace w join commerce.membership m on m.workspace=w.id
                    where m.user_id=? and m.role='owner' order by (w.plan is null) desc,w.id limit 1
                    """, uid);
                if (!spaces.isEmpty() && spaces.get(0).get("plan") != null)
                    throw CommerceService.conflict("Tài khoản đã có gói dịch vụ. Thêm đơn vị ở tab Đơn vị kế toán của trang Gói dịch vụ.");
                wid = spaces.isEmpty() ? commerce.createSpace(uid, name) : (UUID) spaces.get(0).get("id");
            }
            var order = commerce.place(wid, uid, new CommerceService.Checkout(in.requestId(), in.plan(), in.months(), in.version(),
                in.termsVersion(), in.consent(), buyer, taxCode, buyerAddress, in.email(), in.total(), buyerKind, in.phone()));
            UUID orderId = (UUID) order.get("id");
            String lookup = record == null ? null : "{\"name\":" + quote(record.name()) + ",\"address\":" + quote(record.address())
                + ",\"status\":" + quote(record.status()) + "}";
            var saved = db.queryForList("""
                insert into commerce.unit_request(id,workspace,applicant,mst,name,mode,opened,email,address,status,order_id,lookup,open_now,open_note,verify_note,history)
                values(?,?,?,?,?,?,?,?,?,'awaiting_payment',?,?::jsonb,?,?,nullif(?,''),jsonb_build_array(jsonb_build_object('at',now(),'actor',?::text,'state','awaiting_payment','note','')))
                on conflict(workspace,mst) do update set name=excluded.name,mode=excluded.mode,opened=excluded.opened,email=excluded.email,
                  address=excluded.address,status='awaiting_payment',order_id=excluded.order_id,lookup=excluded.lookup,open_now=excluded.open_now,
                  open_note=excluded.open_note,verify_note=excluded.verify_note,verified_at=null,verified_by=null,applicant=excluded.applicant,evidence=null,reviewed_at=null,assignee=null,info_request=null,
                  info_reply=null,decline_code=null,history=commerce.unit_request.history||excluded.history
                  where commerce.unit_request.status in ('awaiting_payment','declined') or commerce.unit_request.order_id=excluded.order_id
                returning id
                """, UUID.randomUUID(), wid, uid, code, name, unit.mode(), unit.opened(), order.get("email"), address, orderId, lookup,
                blockers.isEmpty(), String.join(" ", blockers), String.join(" ", later), uid);
            if (saved.isEmpty()) throw CommerceService.conflict("Đơn vị này đang có yêu cầu mở sổ khác. Xem ở tab Đơn vị kế toán.");
            var out = new LinkedHashMap<String, Object>();
            out.put("workspace", wid);
            out.put("order", order);
            out.put("request", saved.get(0).get("id"));
            return out;
        });
    }

    // ---- P14 (R3.8, PO decision Q2): free trial, 14 days, one unit, two users, once per tax code and per email ----

    public record Trial(String plan, String termsVersion, boolean consent, String phone, Unit unit) {}

    @PostMapping("/signup/trial")
    public Map<String, Object> trial(@RequestAttribute("user") Map<String, Object> user, @RequestBody Trial in) {
        String uid = OpsAccess.uid(user);
        if (in == null || in.unit() == null) throw CommerceService.bad("Thiếu thông tin đơn vị.");
        if (!Set.of("Mini", "Basic", "Pro").contains(Objects.toString(in.plan(), ""))) throw CommerceService.bad("Chọn gói Mini, Basic hoặc Pro để dùng thử.");
        var offer = db.queryForList("select terms_version from commerce.offer where plan=? and enabled limit 1", in.plan());
        if (offer.isEmpty()) throw CommerceService.bad("Gói này chưa mở bán.");
        if (!in.consent() || !Objects.equals(offer.get(0).get("terms_version"), in.termsVersion()))
            throw CommerceService.bad("Đọc và đồng ý hợp đồng phiên bản hiện hành trước khi dùng thử.");
        var unit = in.unit();
        String code = mst(unit.mst());
        String name = CommerceService.field(unit.name(), 150);
        String address = Objects.toString(unit.address(), "").strip();
        if (address.isEmpty() || address.length() > 300) throw CommerceService.bad("Nhập địa chỉ đơn vị, tối đa 300 ký tự.");
        if (unit.opened() == null || unit.opened().getYear() < 2000 || unit.opened().getYear() > 2100)
            throw CommerceService.bad("Chọn ngày bắt đầu ghi sổ.");
        CommerceService.checkMode(in.plan(), unit.mode(), true);
        var emails = db.queryForList("select email from public.k_users where u_id=?", String.class, uid);
        String email = emails.isEmpty() || emails.get(0) == null ? "" : emails.get(0).strip().toLowerCase(Locale.ROOT);
        if (email.isEmpty()) throw CommerceService.conflict("Tài khoản cần có email để dùng thử.");
        var record = registry.find(code);
        var blockers = openBlockers(code, code, record);
        var later = checkLater(code, code, record);
        var out = tx.execute(s -> {
            db.queryForList("select pg_advisory_xact_lock(hashtext(?))", "signup:" + uid);
            if (!db.queryForList("select 1 from public.k_orgs where replace(tax_code,'-','')=?", code.replace("-", "")).isEmpty())
                throw CommerceService.conflict("Đơn vị này đã có sổ trên TrustBook. Nhờ quản trị đơn vị cấp quyền cho email của bạn.");
            if (!db.queryForList("select 1 from commerce.trial where replace(mst,'-','')=?", code.replace("-", "")).isEmpty())
                throw CommerceService.conflict("Mã số thuế này đã dùng thử. Đặt hàng để tiếp tục dùng TrustBook.");
            if (!db.queryForList("select 1 from commerce.trial where lower(email)=?", email).isEmpty())
                throw CommerceService.conflict("Email này đã dùng thử. Đặt hàng để tiếp tục dùng TrustBook.");
            var spaces = db.queryForList("""
                select w.id,w.plan from commerce.workspace w join commerce.membership m on m.workspace=w.id
                where m.user_id=? and m.role='owner' order by (w.plan is null) desc,w.id limit 1
                """, uid);
            if (!spaces.isEmpty() && spaces.get(0).get("plan") != null)
                throw CommerceService.conflict("Tài khoản đã có gói dịch vụ. Thêm đơn vị ở tab Đơn vị kế toán của trang Gói dịch vụ.");
            if (!db.queryForList("""
                select 1 from commerce.orders o join commerce.membership m on m.workspace=o.workspace and m.user_id=? and m.role='owner'
                where o.state in ('pending','confirming')
                """, uid).isEmpty())
                throw CommerceService.conflict("Bạn đang có đơn chờ thanh toán. Hủy đơn đó trước khi dùng thử.");
            UUID wid = spaces.isEmpty() ? commerce.createSpace(uid, name) : (UUID) spaces.get(0).get("id");
            db.update("""
                update commerce.workspace set plan=?,begins=now(),ends=now()+(? * interval '1 day'),anchor=extract(day from now() at time zone 'Asia/Ho_Chi_Minh')::int,
                  unit_limit=?,seat_limit=? where id=?
                """, in.plan(), TRIAL_DAYS, TRIAL_UNITS, TRIAL_SEATS, wid);
            db.update("insert into commerce.trial(workspace,user_id,mst,email,plan,terms_version,ends) values(?,?,?,?,?,?,now()+(? * interval '1 day'))",
                wid, uid, code, email, in.plan(), in.termsVersion(), TRIAL_DAYS);
            String lookup = record == null ? null : "{\"name\":" + quote(record.name()) + ",\"address\":" + quote(record.address())
                + ",\"status\":" + quote(record.status()) + "}";
            var saved = db.queryForList("""
                insert into commerce.unit_request(id,workspace,applicant,mst,name,mode,opened,email,address,status,lookup,open_now,open_note,verify_note,history)
                values(?,?,?,?,?,?,?,?,?,'awaiting_payment',?::jsonb,?,?,nullif(?,''),jsonb_build_array(jsonb_build_object('at',now(),'actor',?::text,'state','trial','note','')))
                on conflict(workspace,mst) do update set status='awaiting_payment',lookup=excluded.lookup,open_now=excluded.open_now,open_note=excluded.open_note,
                  verify_note=excluded.verify_note,verified_at=null,verified_by=null
                  where commerce.unit_request.status in ('awaiting_payment','declined')
                returning id
                """, UUID.randomUUID(), wid, uid, code, name, unit.mode(), unit.opened(), email, address, lookup,
                blockers.isEmpty(), String.join(" ", blockers), String.join(" ", later), uid);
            if (saved.isEmpty()) throw CommerceService.conflict("Đơn vị này đang có yêu cầu mở sổ khác. Xem ở tab Đơn vị kế toán.");
            db.update("insert into commerce.notice(workspace,event_key,title) values(?,?,?) on conflict do nothing",
                wid, "trial-" + wid, "Bắt đầu dùng thử " + TRIAL_DAYS + " ngày, gói " + in.plan());
            var result = new LinkedHashMap<String, Object>();
            result.put("workspace", wid);
            result.put("request", saved.get(0).get("id"));
            result.put("days", TRIAL_DAYS);
            return result;
        });
        books.afterTrial((UUID) out.get("request"));
        out.put("status", db.queryForObject("select status from commerce.unit_request where id=?", String.class, out.get("request")));
        return out;
    }

    static String quote(String value) {
        if (value == null) return "null";
        var b = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.append('"').toString();
    }
}
