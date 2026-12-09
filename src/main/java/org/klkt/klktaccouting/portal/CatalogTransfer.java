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
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Spec P6 part 2: Excel import (R6.7), copy from another unit (R6.8), export (R6.9) and the accounts of the
 * template that a unit does not have yet (R6.4). The browser reads and writes the .xlsx file; this class receives
 * and returns rows as JSON, checks every row again and writes all of them in one transaction or none.
 */
@RestController
@RequestMapping("/api/dm")
public class CatalogTransfer {
    static final int MAX_ROWS = 5000;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CatalogGuard guard;

    public CatalogTransfer(DataSource source, PlatformTransactionManager transactions, CatalogGuard guard) {
        this.db = new JdbcTemplate(source);
        this.tx = new TransactionTemplate(transactions);
        this.guard = guard;
    }

    enum Kind { CODE, TEXT, NUMBER, DATE, MST }

    /** A column of the file. Hidden columns are derived on the server and never appear in the file. */
    record Col(String field, String label, boolean required, Kind kind, int max, boolean hidden) {
        static Col code(String field, String label) { return new Col(field, label, true, Kind.CODE, 30, false); }
        static Col text(String field, String label, boolean required, int max) { return new Col(field, label, required, Kind.TEXT, max, false); }
        static Col number(String field, String label) { return new Col(field, label, false, Kind.NUMBER, 0, false); }
    }

    /**
     * One catalog: its table, file columns, duplicate key (R6.7), literal values written on insert, the accounts
     * and warehouses it refers to, and an example row for the template file.
     */
    record Spec(String key, String table, String title, List<Col> cols, List<String> keys, boolean chart,
                Map<String, String> insertDefaults, String accountField, boolean needsWarehouse, Map<String, Object> example) {
        List<Col> fileCols() { return cols.stream().filter(c -> !c.hidden()).toList(); }
        Col col(String field) { return cols.stream().filter(c -> c.field().equals(field)).findFirst().orElseThrow(); }
    }

    private static Map<String, Object> example(Object... pairs) {
        var out = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    private static final List<Col> PARTNER = List.of(
        new Col("id", "Mã đối tác", false, Kind.CODE, 30, false),
        new Col("mst_kh_ncc", "Mã số thuế", false, Kind.MST, 14, false),
        Col.text("ten_congty", "Tên đối tác", true, 255),
        Col.text("dia_chi", "Địa chỉ", false, 255),
        Col.text("tinh", "Tỉnh, thành phố", false, 100),
        Col.text("dien_thoai", "Điện thoại", false, 30),
        Col.text("ten_giamdoc", "Người đại diện", false, 100),
        Col.text("tai_khoan", "Số tài khoản ngân hàng", false, 30),
        Col.text("ngan_hang", "Ngân hàng", false, 150));

    static final Map<String, Spec> SPECS = new LinkedHashMap<>();
    static {
        for (Spec s : List.of(
            new Spec("accounts", "tbldmtaikhoan", "Hệ thống tài khoản", List.of(
                Col.code("sohieutk", "Số hiệu tài khoản"),
                Col.text("ten_tk", "Tên tài khoản", true, 255),
                Col.text("ten_tk_ta", "Tên tiếng Anh", false, 255),
                Col.number("du_no_dau_ky", "Dư Nợ đầu kỳ"),
                Col.number("du_co_dau_ky", "Dư Có đầu kỳ"),
                new Col("sohieutk_cha", "Tài khoản cha", false, Kind.CODE, 30, true)),
                List.of("sohieutk"), true,
                Map.of("cap_chitet", "0", "chitiet_doituong", "0", "tk_vattu_hanghoa", "0", "co_chitiet", "0", "su_dung", "1", "trang_thai", "1"),
                null, false, example("sohieutk", "1121", "ten_tk", "Tiền Việt Nam gửi ngân hàng", "ten_tk_ta", "", "du_no_dau_ky", 0, "du_co_dau_ky", 0)),
            new Spec("account-details", "tbldmtaikhoan_chitiet", "Tài khoản chi tiết", List.of(
                Col.code("sohieutk", "Số hiệu tài khoản"),
                Col.code("ma_chitiet", "Mã chi tiết"),
                Col.text("ten_chitiet", "Tên chi tiết", true, 255),
                Col.number("du_no_dau_ky", "Dư Nợ đầu kỳ"),
                Col.number("du_co_dau_ky", "Dư Có đầu kỳ")),
                List.of("sohieutk", "ma_chitiet"), true, Map.of("su_dung", "true", "trang_thai", "1"),
                "sohieutk", false, example("sohieutk", "1121", "ma_chitiet", "VCB", "ten_chitiet", "Vietcombank chi nhánh Hà Nội", "du_no_dau_ky", 0, "du_co_dau_ky", 0)),
            new Spec("customers", "tbldmkhachhang", "Khách hàng", PARTNER, List.of("id"), false,
                Map.of("khach_hang", "true", "nha_cungcap", "false", "trang_thai", "1"), null, false,
                example("id", "KH001", "mst_kh_ncc", "0101234567", "ten_congty", "Công ty TNHH Minh An", "dia_chi", "12 Láng Hạ, Đống Đa",
                    "tinh", "Hà Nội", "dien_thoai", "0900000000", "ten_giamdoc", "Nguyễn Văn A", "tai_khoan", "", "ngan_hang", "")),
            new Spec("suppliers", "tbldmnhacungcap", "Nhà cung cấp", PARTNER, List.of("id"), false,
                Map.of("khach_hang", "false", "nha_cungcap", "true", "trang_thai", "1"), null, false,
                example("id", "NCC001", "mst_kh_ncc", "0109876543", "ten_congty", "Công ty CP Vật tư Bình Minh", "dia_chi", "5 Nguyễn Trãi, Thanh Xuân",
                    "tinh", "Hà Nội", "dien_thoai", "", "ten_giamdoc", "", "tai_khoan", "", "ngan_hang", "")),
            new Spec("warehouses", "tbldmkhohang", "Kho hàng", List.of(
                Col.code("sohieutk", "Tài khoản kho"),
                Col.code("ma_kho", "Mã kho"),
                Col.text("ten_kho", "Tên kho", true, 255)),
                List.of("sohieutk", "ma_kho"), false, Map.of("trang_thai", "1", "created_at", "now()"),
                "sohieutk", false, example("sohieutk", "156", "ma_kho", "KHO2", "ten_kho", "Kho chi nhánh")),
            new Spec("materials", "tbldmvattu_hanghoa", "Vật tư hàng hóa", List.of(
                Col.code("sohieutk", "Tài khoản kho"),
                Col.code("ma_kho", "Mã kho"),
                Col.code("ma_nhom", "Mã nhóm hàng"),
                Col.code("ma_vattu", "Mã vật tư"),
                Col.text("ten_vattu", "Tên vật tư hàng hóa", true, 255),
                Col.text("dvt", "Đơn vị tính", false, 30),
                Col.number("luong_dau_ky", "Số lượng đầu kỳ"),
                Col.number("gia_tri_dau_ky", "Giá trị đầu kỳ")),
                List.of("sohieutk", "ma_kho", "ma_nhom", "ma_vattu"), false, Map.of("trang_thai", "1"),
                "sohieutk", true, example("sohieutk", "156", "ma_kho", "KHO", "ma_nhom", "HH", "ma_vattu", "VT001", "ten_vattu", "Giấy in A4",
                    "dvt", "Ram", "luong_dau_ky", 0, "gia_tri_dau_ky", 0)),
            new Spec("assets", "tbldmtaisan", "Tài sản cố định", List.of(
                Col.code("sohieutk", "Tài khoản tài sản"),
                Col.code("ma_kho", "Mã kho"),
                Col.code("ma_nhom", "Mã nhóm"),
                Col.code("ma_taisan", "Mã tài sản"),
                Col.text("ten_taisan", "Tên tài sản", true, 255),
                Col.text("dvt", "Đơn vị tính", false, 30),
                new Col("ngaylap_the", "Ngày ghi tăng", false, Kind.DATE, 0, false),
                Col.number("nguyengia", "Nguyên giá"),
                Col.number("haomon_luyke", "Hao mòn lũy kế"),
                Col.number("so_nam_phanbo", "Số năm khấu hao"),
                new Col("taikhoan_phanbo", "Tài khoản chi phí khấu hao", false, Kind.CODE, 30, false)),
                List.of("sohieutk", "ma_kho", "ma_nhom", "ma_taisan"), false, Map.of("trang_thai", "1"),
                "sohieutk", true, example("sohieutk", "2112", "ma_kho", "KHO", "ma_nhom", "TS", "ma_taisan", "TS001", "ten_taisan", "Máy tính xách tay",
                    "dvt", "Chiếc", "ngaylap_the", "2026-01-15", "nguyengia", 25000000, "haomon_luyke", 0, "so_nam_phanbo", 3, "taikhoan_phanbo", "6422"))
        )) SPECS.put(s.key(), s);
    }

    static Spec spec(String key) {
        Spec s = SPECS.get(key);
        if (s == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Danh mục này chưa hỗ trợ nhập, xuất.");
        return s;
    }
    private static String unit(Map<String, Object> user) { return PortalActor.from(user).mst(); }
    private void mayWrite(Spec s, Map<String, Object> user) {
        if (s.chart() && !guard.mayEditChart(user)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, CatalogGuard.CHART_REFUSED);
    }

    // ---- Columns and template ----

    @GetMapping("/{catalog}/columns")
    public Map<String, Object> columns(@PathVariable String catalog) {
        Spec s = spec(catalog);
        return Map.of("key", s.key(), "title", s.title(), "keys", s.keys(), "maxRows", MAX_ROWS,
            "columns", s.fileCols().stream().map(c -> Map.of("field", c.field(), "label", c.label(), "required", c.required(),
                "kind", c.kind().name().toLowerCase(Locale.ROOT))).toList(),
            "example", s.example());
    }

    // ---- Export (R6.9) ----

    @GetMapping("/{catalog}/export")
    public Map<String, Object> export(@RequestAttribute("user") Map<String, Object> user, @PathVariable String catalog) {
        Spec s = spec(catalog);
        String fields = s.fileCols().stream().map(c -> c.kind() == Kind.DATE ? "to_char(" + c.field() + ",'YYYY-MM-DD') as " + c.field() : c.field())
            .collect(Collectors.joining(","));
        var rows = db.queryForList("select " + fields + " from public." + s.table() + " where mst=? order by " + String.join(",", s.keys()), unit(user));
        var out = new LinkedHashMap<String, Object>(columns(catalog));
        out.put("rows", rows);
        return out;
    }

    // ---- Import (R6.7) ----

    public record ImportInput(String mode, List<Map<String, Object>> rows, Boolean dryRun) {}
    record Issue(int row, String column, String message) {}

    private static final DateTimeFormatter VN_DATE = DateTimeFormatter.ofPattern("d/M/uuuu");

    /** Reads a cell into the column's type. Throws IllegalArgumentException with the message for the row. */
    static Object value(Col c, Object raw) {
        String text = raw == null ? "" : raw.toString().strip();
        if (text.isEmpty()) {
            if (c.required()) throw new IllegalArgumentException("Thiếu " + c.label().toLowerCase(Locale.ROOT) + ".");
            return null;
        }
        return switch (c.kind()) {
            case CODE -> {
                if (text.length() > c.max()) throw new IllegalArgumentException(c.label() + " tối đa " + c.max() + " ký tự.");
                if (!text.matches("[\\p{L}0-9_.\\-/]+")) throw new IllegalArgumentException(c.label() + " chỉ gồm chữ, số và các dấu _ . - /");
                yield text;
            }
            case TEXT -> {
                if (text.length() > c.max()) throw new IllegalArgumentException(c.label() + " tối đa " + c.max() + " ký tự.");
                yield text.replaceAll("\\s+", " ");
            }
            case MST -> {
                String mst = text.replaceAll("\\s", "");
                if (mst.equals("-")) yield null;
                if (!mst.matches("[0-9]{10}(-?[0-9]{3})?")) throw new IllegalArgumentException("Mã số thuế gồm 10 chữ số, hoặc 10 chữ số và 3 chữ số chi nhánh.");
                yield mst;
            }
            case NUMBER -> number(raw, c.label());
            case DATE -> {
                try {
                    yield text.matches("\\d{4}-\\d{2}-\\d{2}.*") ? LocalDate.parse(text.substring(0, 10)) : LocalDate.parse(text, VN_DATE);
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException(c.label() + " cần dạng ngày/tháng/năm, ví dụ 15/01/2026.");
                }
            }
        };
    }

    /** Numbers as Excel gives them, or typed the Vietnamese way: 1.250.000,5 */
    static BigDecimal number(Object raw, String label) {
        if (raw instanceof Number n) return new BigDecimal(n.toString());
        String text = raw.toString().strip().replace(" ", "");
        if (text.matches("-?\\d{1,3}(\\.\\d{3})+(,\\d+)?")) text = text.replace(".", "").replace(',', '.');
        else if (text.matches("-?\\d+,\\d+")) text = text.replace(',', '.');
        else if (text.matches("-?\\d{1,3}(,\\d{3})+(\\.\\d+)?")) text = text.replace(",", "");
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + " phải là số.");
        }
    }

    static String keyOf(Spec s, Map<String, Object> row) {
        return s.keys().stream().map(k -> Objects.toString(row.get(k), "").toUpperCase(Locale.ROOT)).collect(Collectors.joining("\u0001"));
    }

    /** The longest account code of the unit or the file that is a proper prefix of this one. */
    static String parent(String code, Set<String> accounts) {
        for (int length = code.length() - 1; length >= 3; length--) {
            String candidate = code.substring(0, length);
            if (accounts.contains(candidate)) return candidate;
        }
        return null;
    }

    private Set<String> set(String sql, Object... args) {
        return new HashSet<>(db.queryForList(sql, String.class, args));
    }

    /** Checks the whole file. Returns the rows ready to write, each with "_existing" set, and the issues found. */
    Map<String, Object> check(Spec s, String mst, List<Map<String, Object>> input, boolean update) {
        var issues = new ArrayList<Issue>();
        var rows = new ArrayList<Map<String, Object>>();
        var seen = new HashMap<String, Integer>();
        Set<String> accounts = set("select sohieutk from public.tbldmtaikhoan where mst=?", mst);
        Set<String> existing = new HashSet<>(db.queryForList("select " + String.join(",", s.keys()) + " from public." + s.table() + " where mst=?", mst)
            .stream().map(r -> keyOf(s, r)).toList());
        Set<String> warehouses = s.needsWarehouse() ? set("select sohieutk||'\u0001'||upper(ma_kho) from public.tbldmkhohang where mst=?", mst) : Set.of();
        Set<String> fileAccounts = "accounts".equals(s.key())
            ? input.stream().map(r -> Objects.toString(r.get("sohieutk"), "").strip()).filter(v -> !v.isEmpty()).collect(Collectors.toSet()) : Set.of();
        for (int i = 0; i < input.size(); i++) {
            int line = i + 2; // the header is row 1 of the sheet
            var raw = input.get(i) == null ? Map.<String, Object>of() : input.get(i);
            var row = new LinkedHashMap<String, Object>();
            row.put("_line", line);
            boolean ok = true;
            for (Col c : s.fileCols()) {
                try {
                    row.put(c.field(), value(c, raw.get(c.field())));
                } catch (IllegalArgumentException e) {
                    issues.add(new Issue(line, c.label(), e.getMessage()));
                    ok = false;
                }
            }
            if (!ok) continue;
            if (s.keys().contains("id") && row.get("id") == null) row.put("id", null); // a new partner gets a code when written
            else {
                String key = keyOf(s, row);
                Integer first = seen.putIfAbsent(key, line);
                if (first != null) {
                    issues.add(new Issue(line, s.col(s.keys().get(s.keys().size() - 1)).label(), "Trùng mã với dòng " + first + " trong tệp."));
                    continue;
                }
                row.put("_existing", existing.contains(key));
            }
            if (s.accountField() != null) {
                String account = Objects.toString(row.get(s.accountField()), "");
                if (!accounts.contains(account)) {
                    issues.add(new Issue(line, s.col(s.accountField()).label(), "Tài khoản " + account + " chưa có trong hệ thống tài khoản của đơn vị."));
                    continue;
                }
            }
            if (s.needsWarehouse() && !warehouses.contains(row.get("sohieutk") + "\u0001" + Objects.toString(row.get("ma_kho"), "").toUpperCase(Locale.ROOT))) {
                issues.add(new Issue(line, "Mã kho", "Kho " + row.get("ma_kho") + " của tài khoản " + row.get("sohieutk") + " chưa có trong danh mục kho."));
                continue;
            }
            if ("assets".equals(s.key()) && row.get("taikhoan_phanbo") != null && !accounts.contains(row.get("taikhoan_phanbo").toString())) {
                issues.add(new Issue(line, "Tài khoản chi phí khấu hao", "Tài khoản " + row.get("taikhoan_phanbo") + " chưa có trong hệ thống tài khoản của đơn vị."));
                continue;
            }
            if ("accounts".equals(s.key())) {
                String code = row.get("sohieutk").toString();
                if (!code.matches("[0-9][0-9A-Za-z]{2,19}")) {
                    issues.add(new Issue(line, "Số hiệu tài khoản", "Số hiệu tài khoản bắt đầu bằng chữ số, từ 3 đến 20 ký tự."));
                    continue;
                }
                var all = new HashSet<>(accounts);
                all.addAll(fileAccounts);
                row.put("sohieutk_cha", parent(code, all));
            }
            rows.add(row);
        }
        if ("assets".equals(s.key()) && issues.isEmpty()) {
            // G14: one active asset card per code in a unit, whatever its account, warehouse and group.
            for (var row : rows) {
                if (Boolean.TRUE.equals(row.get("_existing"))) continue;
                if (guard.assetCodeTaken(mst, row.get("ma_taisan").toString(), null))
                    issues.add(new Issue((Integer) row.get("_line"), "Mã tài sản", "Mã tài sản " + row.get("ma_taisan") + " đã có trong sổ của đơn vị."));
            }
        }
        long existingRows = rows.stream().filter(r -> Boolean.TRUE.equals(r.get("_existing"))).count();
        var out = new LinkedHashMap<String, Object>();
        out.put("rows", rows);
        out.put("issues", issues.stream().sorted(Comparator.comparingInt(Issue::row))
            .map(x -> Map.of("row", x.row(), "column", x.column(), "message", x.message())).toList());
        out.put("added", rows.size() - existingRows);
        out.put("updated", update ? existingRows : 0);
        out.put("skipped", update ? 0 : existingRows);
        return out;
    }

    @PostMapping("/{catalog}/import")
    public ResponseEntity<Map<String, Object>> importRows(@RequestAttribute("user") Map<String, Object> user, @PathVariable String catalog,
                                                          @RequestBody ImportInput input) {
        Spec s = spec(catalog);
        mayWrite(s, user);
        if (input == null || input.rows() == null || input.rows().isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tệp chưa có dòng dữ liệu nào.");
        if (input.rows().size() > MAX_ROWS) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mỗi lần nhập tối đa " + MAX_ROWS + " dòng.");
        String mode = Objects.toString(input.mode(), "add");
        if (!Set.of("add", "update").contains(mode)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chọn cách ghi.");
        String mst = unit(user);
        String actor = Objects.toString(user.get("username"), "import");
        @SuppressWarnings("unchecked")
        Map<String, Object> result = tx.execute(state -> {
            // One import at a time per unit and catalog keeps the duplicate check true until the rows are written.
            db.queryForList("select pg_advisory_xact_lock(hashtext(?))", "catalog-import:" + mst + ":" + s.table());
            var checked = check(s, mst, input.rows(), "update".equals(mode));
            if (!((List<?>) checked.get("issues")).isEmpty() || Boolean.TRUE.equals(input.dryRun())) {
                state.setRollbackOnly();
                return checked;
            }
            write(s, mst, actor, (List<Map<String, Object>>) checked.get("rows"), "update".equals(mode));
            return checked;
        });
        result.remove("rows");
        boolean failed = !((List<?>) result.get("issues")).isEmpty();
        result.put("written", !failed && !Boolean.TRUE.equals(input.dryRun()));
        return ResponseEntity.status(failed ? HttpStatus.UNPROCESSABLE_ENTITY : HttpStatus.OK).body(result);
    }

    private static Object jdbc(Object value) {
        return value instanceof LocalDate d ? Timestamp.valueOf(d.atStartOfDay()) : value;
    }

    private void write(Spec s, String mst, String actor, List<Map<String, Object>> rows, boolean update) {
        var cols = s.cols().stream().map(Col::field).toList();
        var defaults = new TreeMap<>(s.insertDefaults());
        if ("tbldmkhohang".equals(s.table())) defaults.put("created_by", "'" + actor.replace("'", "''") + "'");
        String insert = "insert into public." + s.table() + "(mst," + String.join(",", cols)
            + (defaults.isEmpty() ? "" : "," + String.join(",", defaults.keySet())) + ") values(?"
            + ",?".repeat(cols.size()) + (defaults.isEmpty() ? "" : "," + String.join(",", defaults.values())) + ")";
        var changeable = cols.stream().filter(c -> !s.keys().contains(c)).toList();
        // An empty cell keeps the current value; only filled cells change a row that exists.
        String change = "update public." + s.table() + " set " + changeable.stream().map(c -> c + "=coalesce(?," + c + ")").collect(Collectors.joining(","))
            + " where mst=? and " + s.keys().stream().map(k -> k + "=?").collect(Collectors.joining(" and "));
        long next = System.currentTimeMillis();
        var used = "customers".equals(s.key()) || "suppliers".equals(s.key()) ? set("select id from public." + s.table() + " where mst=?", mst) : Set.<String>of();
        if (s.needsWarehouse()) {
            // Groups are created as needed; the code doubles as the name until someone renames it.
            for (var row : rows)
                db.update("""
                    insert into public.tbldmnhomhang(mst,sohieutk,ma_kho,ma_nhom,ten_nhom,trang_thai,created_at,created_by)
                    values(?,?,?,?,?,1,now(),?) on conflict do nothing
                    """, mst, row.get("sohieutk"), row.get("ma_kho"), row.get("ma_nhom"), "Nhóm " + row.get("ma_nhom"), actor);
        }
        // Parents first, so an account and its sub-accounts can arrive in any order in the file.
        if ("accounts".equals(s.key())) rows.sort(Comparator.comparingInt(r -> r.get("sohieutk").toString().length()));
        for (var row : rows) {
            boolean exists = Boolean.TRUE.equals(row.get("_existing"));
            if (exists && !update) continue;
            if (exists) {
                var args = new ArrayList<>();
                for (String c : changeable) args.add(jdbc(row.get(c)));
                args.add(mst);
                for (String k : s.keys()) args.add(row.get(k));
                db.update(change, args.toArray());
                continue;
            }
            if (s.keys().contains("id") && row.get("id") == null) {
                String id;
                do id = String.valueOf(next++); while (used.contains(id));
                row.put("id", id);
            }
            var args = new ArrayList<>();
            args.add(mst);
            for (String c : cols) {
                Object v = row.get(c);
                if (v == null && Set.of("du_no_dau_ky", "du_co_dau_ky").contains(c)) v = BigDecimal.ZERO;
                args.add(jdbc(v));
            }
            db.update(insert, args.toArray());
        }
    }

    // ---- Copy from another unit (R6.8) ----

    @GetMapping("/copy-sources")
    public List<Map<String, Object>> copySources(@RequestAttribute("user") Map<String, Object> user) {
        return db.queryForList("""
            select a.mst,k.k_name as name from portal_v2.unit_access a join public.k_orgs k on k.tax_code=a.mst
            where a.user_id=? and a.role='manager' and a.mst<>? order by k.k_name
            """, String.valueOf(user.get("uid")), unit(user));
    }

    public record CopyInput(String from, String group) {}

    @PostMapping("/copy")
    public Map<String, Object> copy(@RequestAttribute("user") Map<String, Object> user, @RequestBody CopyInput input) {
        String mst = unit(user), uid = String.valueOf(user.get("uid"));
        String from = input == null ? null : input.from();
        String group = input == null ? "" : Objects.toString(input.group(), "");
        if (!Set.of("accounts", "partners", "materials").contains(group)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chọn danh mục cần chép.");
        if (from == null || from.equals(mst)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chọn đơn vị nguồn khác đơn vị đang làm việc.");
        if (db.queryForList("select 1 from portal_v2.unit_access where mst=? and user_id=? and role='manager'", from, uid).isEmpty())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Chỉ chép được từ đơn vị mà bạn là quản trị.");
        if ("accounts".equals(group)) mayWrite(spec("accounts"), user);
        var counts = new LinkedHashMap<String, Object>();
        tx.executeWithoutResult(state -> {
            // Only rows the unit does not have yet; opening balances belong to each unit and are never copied.
            switch (group) {
                case "accounts" -> {
                    counts.put("accounts", db.update("""
                        insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,ten_tk_ta,sohieutk_cha,cap_chitet,chitiet_doituong,tk_vattu_hanghoa,
                          phieu_thu,phieu_chi,phieu_nhap,phieu_xuat,ban_hang,ngan_hang,tien_luong,khau_hao,gia_thanh,luu_chuyen_nb,tinh_gia_von,
                          chung_tu_khac,ngoai_bang,su_dung,co_chitiet,trang_thai,du_no_dau_ky,du_co_dau_ky)
                        select ?,sohieutk,ten_tk,ten_tk_ta,sohieutk_cha,cap_chitet,chitiet_doituong,tk_vattu_hanghoa,
                          phieu_thu,phieu_chi,phieu_nhap,phieu_xuat,ban_hang,ngan_hang,tien_luong,khau_hao,gia_thanh,luu_chuyen_nb,tinh_gia_von,
                          chung_tu_khac,ngoai_bang,su_dung,co_chitiet,trang_thai,0,0
                        from public.tbldmtaikhoan where mst=? order by length(sohieutk),sohieutk
                        on conflict (mst,sohieutk) do nothing
                        """, mst, from));
                    counts.put("accountDetails", db.update("""
                        insert into public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,su_dung,trang_thai,du_no_dau_ky,du_co_dau_ky)
                        select ?,c.sohieutk,c.ma_chitiet,c.ten_chitiet,c.su_dung,c.trang_thai,0,0 from public.tbldmtaikhoan_chitiet c
                        where c.mst=? and exists(select from public.tbldmtaikhoan a where a.mst=? and a.sohieutk=c.sohieutk)
                        on conflict (mst,sohieutk,ma_chitiet) do nothing
                        """, mst, from, mst));
                }
                case "partners" -> {
                    for (String table : List.of("tbldmkhachhang", "tbldmnhacungcap"))
                        counts.put(table.equals("tbldmkhachhang") ? "customers" : "suppliers", db.update("""
                            insert into public.%s(id,mst,mst_kh_ncc,ten_congty,dia_chi,huyen,tinh,dien_thoai,ten_giamdoc,ten_ketoan,linh_vuc_kd,
                              khach_hang,nha_cungcap,tai_khoan,ngan_hang,cap,trang_thai)
                            select id,?,mst_kh_ncc,ten_congty,dia_chi,huyen,tinh,dien_thoai,ten_giamdoc,ten_ketoan,linh_vuc_kd,
                              khach_hang,nha_cungcap,tai_khoan,ngan_hang,cap,trang_thai from public.%s s where s.mst=?
                            and not exists(select from public.%s t where t.mst=? and (t.id=s.id
                              or (s.mst_kh_ncc is not null and s.mst_kh_ncc not in ('','-') and t.mst_kh_ncc=s.mst_kh_ncc)))
                            on conflict (id,mst) do nothing
                            """.formatted(table, table, table), mst, from, mst));
                }
                default -> {
                    counts.put("warehouses", db.update("""
                        insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho,trang_thai,created_at,created_by)
                        select ?,w.sohieutk,w.ma_kho,w.ten_kho,w.trang_thai,now(),? from public.tbldmkhohang w
                        where w.mst=? and exists(select from public.tbldmtaikhoan a where a.mst=? and a.sohieutk=w.sohieutk)
                        on conflict (mst,sohieutk,ma_kho) do nothing
                        """, mst, Objects.toString(user.get("username"), "copy"), from, mst));
                    counts.put("groups", db.update("""
                        insert into public.tbldmnhomhang(mst,sohieutk,ma_kho,ma_nhom,ten_nhom,trang_thai,created_at,created_by)
                        select ?,g.sohieutk,g.ma_kho,g.ma_nhom,g.ten_nhom,g.trang_thai,now(),? from public.tbldmnhomhang g
                        where g.mst=? and exists(select from public.tbldmkhohang w where w.mst=? and w.sohieutk=g.sohieutk and w.ma_kho=g.ma_kho)
                        on conflict (mst,sohieutk,ma_kho,ma_nhom) do nothing
                        """, mst, Objects.toString(user.get("username"), "copy"), from, mst));
                    counts.put("materials", db.update("""
                        insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,he_so_quy_doi,ma_don_vi_quy_doi,
                          vi_tri_luu_tru,trang_thai)
                        select ?,v.sohieutk,v.ma_kho,v.ma_nhom,v.ma_vattu,v.ten_vattu,v.dvt,v.he_so_quy_doi,v.ma_don_vi_quy_doi,v.vi_tri_luu_tru,v.trang_thai
                        from public.tbldmvattu_hanghoa v where v.mst=?
                        and exists(select from public.tbldmnhomhang g where g.mst=? and g.sohieutk=v.sohieutk and g.ma_kho=v.ma_kho and g.ma_nhom=v.ma_nhom)
                        on conflict (mst,sohieutk,ma_kho,ma_nhom,ma_vattu) do nothing
                        """, mst, from, mst));
                }
            }
        });
        return counts;
    }

    // ---- New accounts of the template (R6.4) ----

    private String template(String mst) {
        var rows = db.queryForList("select catalog_template from portal_v2.unit_profile where mst=?", String.class, mst);
        String code = rows.isEmpty() || rows.get(0) == null ? org.klkt.klktaccouting.commerce.BookEnrollment.CATALOG_TEMPLATE : rows.get(0);
        return code;
    }

    @GetMapping("/accounts/template-new")
    public Map<String, Object> templateNew(@RequestAttribute("user") Map<String, Object> user) {
        String mst = unit(user), template = template(mst);
        var rows = db.queryForList("""
            select t.sohieutk,t.ten_tk,t.sohieutk_cha from public.dm_template_account t
            where t.template=? and not exists(select from public.tbldmtaikhoan a where a.mst=? and a.sohieutk=t.sohieutk)
            order by t.ordinal,t.sohieutk
            """, template, mst);
        return Map.of("template", template, "accounts", rows, "canAdd", guard.mayEditChart(user));
    }

    public record TemplateAdd(List<String> codes) {}

    /** Adds the chosen accounts with their parents from the template. Never renames or removes an account of the unit. */
    @PostMapping("/accounts/template-new")
    public Map<String, Object> addFromTemplate(@RequestAttribute("user") Map<String, Object> user, @RequestBody TemplateAdd input) {
        mayWrite(spec("accounts"), user);
        if (input == null || input.codes() == null || input.codes().isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chọn tài khoản cần thêm.");
        if (input.codes().size() > 500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mỗi lần thêm tối đa 500 tài khoản.");
        String mst = unit(user), template = template(mst);
        Integer added = tx.execute(state -> db.update("""
            with recursive chosen(code) as (
              select t.sohieutk from public.dm_template_account t where t.template=? and t.sohieutk = any(?::text[])
              union select t.sohieutk_cha from chosen c join public.dm_template_account t on t.template=? and t.sohieutk=c.code
              where t.sohieutk_cha is not null)
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,sohieutk_cha,cap_chitet,chitiet_doituong,tk_vattu_hanghoa,co_chitiet,su_dung,trang_thai,du_no_dau_ky,du_co_dau_ky)
            select ?,t.sohieutk,t.ten_tk,t.sohieutk_cha,t.cap_chitet,t.chitiet_doituong,t.tk_vattu_hanghoa,0,1,1,0,0
            from public.dm_template_account t where t.template=? and t.sohieutk in (select code from chosen)
            order by length(t.sohieutk),t.ordinal
            on conflict (mst,sohieutk) do nothing
            """, template, input.codes().toArray(String[]::new), template, mst, template));
        return Map.of("added", added == null ? 0 : added);
    }
}
