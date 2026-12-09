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

    public SignupOrders(DataSource source, PlatformTransactionManager transactions, CommerceService commerce, CommercePartners registry) {
        this.db = new JdbcTemplate(source);
        this.tx = new TransactionTemplate(transactions);
        this.commerce = commerce;
        this.registry = registry;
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

    /** R3.4: the books open with the payment only when all three conditions hold; otherwise the reasons are kept for staff. */
    static List<String> openBlockers(String unitMst, String buyerTax, CommercePartners.TaxRecord record) {
        var out = new ArrayList<String>();
        if (!unitMst.replace("-", "").equals(Objects.toString(buyerTax, "").replace("-", "")))
            out.add("Bên mua khác đơn vị dùng sổ.");
        if (record == null) out.add("Chưa tra cứu được trạng thái MST.");
        else if (!"active".equalsIgnoreCase(Objects.toString(record.status(), ""))) out.add("Tra cứu MST không báo đang hoạt động.");
        return out;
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
                insert into commerce.unit_request(id,workspace,applicant,mst,name,mode,opened,email,address,status,order_id,lookup,open_now,open_note,history)
                values(?,?,?,?,?,?,?,?,?,'awaiting_payment',?,?::jsonb,?,?,jsonb_build_array(jsonb_build_object('at',now(),'actor',?::text,'state','awaiting_payment','note','')))
                on conflict(workspace,mst) do update set name=excluded.name,mode=excluded.mode,opened=excluded.opened,email=excluded.email,
                  address=excluded.address,status='awaiting_payment',order_id=excluded.order_id,lookup=excluded.lookup,open_now=excluded.open_now,
                  open_note=excluded.open_note,applicant=excluded.applicant,evidence=null,reviewed_at=null,assignee=null,info_request=null,
                  info_reply=null,decline_code=null,history=commerce.unit_request.history||excluded.history
                  where commerce.unit_request.status in ('awaiting_payment','declined') or commerce.unit_request.order_id=excluded.order_id
                returning id
                """, UUID.randomUUID(), wid, uid, code, name, unit.mode(), unit.opened(), order.get("email"), address, orderId, lookup,
                blockers.isEmpty(), String.join(" ", blockers), uid);
            if (saved.isEmpty()) throw CommerceService.conflict("Đơn vị này đang có yêu cầu mở sổ khác. Xem ở tab Đơn vị kế toán.");
            var out = new LinkedHashMap<String, Object>();
            out.put("workspace", wid);
            out.put("order", order);
            out.put("request", saved.get(0).get("id"));
            return out;
        });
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
