package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.core.text.SheetNumbers;
import org.klkt.klktaccouting.core.text.OpeningColumns;
import org.klkt.klktaccouting.repository.portal.OpeningRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.*;

@Service
@Transactional(rollbackFor = SQLException.class)
public class OpeningService {
    private final OpeningRepository repository;
    private final ObjectMapper mapper;

    public OpeningService(OpeningRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    private ObjectNode info(ObjectNode params) throws SQLException {
        ObjectNode metadata = repository.state(params).required(0).deepCopy();
        params.set("year",metadata.required("year"));
        return metadata;
    }

    private JsonNode rows(ObjectNode params,String tab) throws SQLException {
        return repository.rows(params.deepCopy().put("tab",tab));
    }

    private static BigDecimal dec(JsonNode value) {
        return value == null || value.isNull() ? BigDecimal.ZERO : value.decimalValue();
    }

    private static BigDecimal amount(JsonNode value) {
        return SheetNumbers.amount(value == null || value.isNull() ? null :
                value.isNumber() ? value.numberValue() : value.asText());
    }

    private static String text(JsonNode value) {
        return value == null ? "" : value.asText("").strip();
    }

    private static String money(BigDecimal v) {
        return String.format(Locale.ROOT, "%,.0f", v).replace(',', '.');
    }

    /**
     * Account, detail and asset openings are one set for all years, kept in the first year of the books. A database
     * without firstYear (before portal-year-v1) does not block anything.
     */
    private static boolean otherYear(JsonNode metadata) {
        var first = metadata.path("firstYear");
        return first.isNumber() && first.asInt() != metadata.path("year").asInt();
    }

    private static boolean noYear(JsonNode metadata) {
        return metadata.path("firstYear").isNull();
    }

    /** What stands in the way of the lock, in words the accountant can act on. */
    private ArrayNode checks(ObjectNode params) throws SQLException {
        var issues = mapper.createArrayNode();
        var totals = rows(params,"totals").required(0);
        if (dec(totals.get("d")).compareTo(dec(totals.get("c"))) != 0)
            issues.add("Tổng dư Nợ " + money(dec(totals.get("d"))) + " khác tổng dư Có " + money(dec(totals.get("c"))) + ".");
        for (var r : rows(params,"partners"))
            issues.add("TK " + r.path("account").asText() + ": chi tiết đối tượng Nợ " + money(dec(r.get("dd"))) + ", Có " + money(dec(r.get("dc")))
                + " chưa khớp tài khoản Nợ " + money(dec(r.get("ad"))) + ", Có " + money(dec(r.get("ac"))) + ".");
        for (var r : rows(params,"inventory"))
            issues.add("TK " + r.path("account").asText() + ": tồn kho đầu kỳ " + money(dec(r.get("stock"))) + " chưa khớp số dư tài khoản " + money(dec(r.get("book"))) + ".");
        for (var r : rows(params,"equipment"))
            issues.add("TK " + r.path("account").asText() + ": nguyên giá tài sản " + money(dec(r.get("cost"))) + " chưa khớp dư Nợ " + money(dec(r.get("book"))) + ".");
        var wear = rows(params,"wear").required(0);
        if (dec(wear.get("assets")).compareTo(dec(wear.get("book"))) != 0)
            issues.add("Hao mòn lũy kế của tài sản " + money(dec(wear.get("assets"))) + " chưa khớp dư Có TK 214 " + money(dec(wear.get("book"))) + ".");
        return issues;
    }

    public JsonNode state(JsonNode context) throws SQLException {
        ObjectNode params = context.deepCopy();
        ObjectNode result = info(params);
        result.set("accounts",rows(params,"chart"));
        for (String tab : List.of("details","stock","assets")) result.set(tab,rows(params,tab));
        // Outside the first year the comparisons would set one year's figures against another's.
        result.set("issues",otherYear(result) ? mapper.createArrayNode() : checks(params));
        result.set("log",rows(params,"log"));
        return result;
    }

    public JsonNode export(JsonNode context) throws SQLException {
        ObjectNode params = context.deepCopy();
        info(params);
        return mapper.createObjectNode().set("rows",repository.rows(params));
    }

    private ObjectNode error(String key) {
        return mapper.createObjectNode().put("error",key);
    }

    public JsonNode save(JsonNode context,JsonNode input) throws SQLException {
        ObjectNode params = context.deepCopy();
        String tab = params.required("tab").asText();
        var uploaded = input.path("rows");
        if (!uploaded.isArray() || uploaded.isEmpty()) return error("empty");
        if (uploaded.size()>OpeningColumns.MAX_ROWS) return error("limit");
        var metadata = info(params);
        if (noYear(metadata) || (!tab.equals("stock") && otherYear(metadata))) {
            // The database refuses it, with the same code and words as every other write path.
            repository.sharedCheck(params.deepCopy()).required(0);
        }
        if (metadata.path("locked").asBoolean()) return error("closed");
        int year = params.get("year").asInt();
        var issues = mapper.createArrayNode();
        var plan = mapper.createArrayNode();
        var seen = new HashSet<String>();
        var leaves = new HashSet<String>();
        var all = new HashSet<String>();
        var counts = new HashMap<String,Long>();
        var itemAccounts = new HashMap<String,Set<String>>();
        if (tab.equals("accounts") || tab.equals("details")) {
            for (var a : rows(params,"chart")) {
                String code = a.path("account").asText();
                all.add(code);
                if (a.path("leaf").asBoolean()) leaves.add(code);
            }
        } else {
            for (var c : repository.counts(params)) {
                if (tab.equals("stock")) {
                    String code = c.path("code").asText();
                    String acc = c.path("account").asText("");
                    itemAccounts.computeIfAbsent(code, k -> new HashSet<>()).add(acc);
                    counts.put(code + "|" + acc, c.required("n").asLong());
                } else {
                    counts.put(c.path("code").asText(),c.required("n").asLong());
                }
            }
        }
        for (int i = 0; i < uploaded.size(); i++) {
            var r = uploaded.get(i);
            int line = r.path("_line").isNumber() ? r.get("_line").asInt() : i + 2;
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
                }
                case "details" -> {
                    String acc = text(r.get("account")), code = text(r.get("code")), name = text(r.get("name"));
                    key = acc + "|" + code;
                    if (!all.contains(acc)) problems.add("Chưa có tài khoản " + acc + " trong hệ thống tài khoản.");
                    if (code.isEmpty() || code.length() > 50) problems.add("Mã chi tiết từ 1 đến 50 ký tự.");
                    if (name.length() > 200) problems.add("Tên chi tiết tối đa 200 ký tự.");
                }
                case "stock" -> {
                    String code = text(r.get("code")), wh = text(r.get("warehouse")), acc = text(r.get("account"));
                    var allowed = itemAccounts.getOrDefault(code, Set.of());
                    if (wh.isEmpty() || wh.length() > 50) problems.add("Mã kho từ 1 đến 50 ký tự.");
                    if (allowed.isEmpty()) {
                        problems.add("Chưa có vật tư " + code + " trong danh mục năm " + year + ".");
                    } else if (!acc.isEmpty() && !allowed.contains(acc)) {
                        problems.add("Tài khoản " + acc + " chưa khai báo trên thẻ vật tư " + code + ".");
                    } else if (acc.isEmpty() && allowed.size() > 1) {
                        problems.add("Vật tư " + code + " có nhiều tài khoản tồn kho. Chỉ rõ cột account.");
                    }
                    String resolvedAcc = !acc.isEmpty() ? acc : (allowed.size() == 1 ? allowed.iterator().next() : "");
                    key = wh + "|" + code + "|" + resolvedAcc;
                }
                default -> {
                    String code = text(r.get("code"));
                    key = code;
                    long n = counts.getOrDefault(key,0L);
                    if (n == 0) problems.add("Chưa có tài sản " + code + " trong danh mục.");
                    if (n > 1) problems.add("Mã tài sản " + code + " có nhiều dòng trong danh mục. Sửa danh mục trước.");
                    if (y.compareTo(x) > 0) problems.add("Hao mòn lũy kế lớn hơn nguyên giá.");
                }
            }
            if (!seen.add(key)) problems.add("Dòng trùng với một dòng phía trên.");
            for (String problem : problems) issues.addObject().put("row",line).put("message",problem);
            var rowPlan = plan.addObject().put("account",text(r.get("account"))).put("code",text(r.get("code")))
                    .put("warehouse",text(r.get("warehouse"))).put("name",text(r.get("name"))).put("x",x).put("y",y);
            if (r.has("confirmed") && r.get("confirmed").isBoolean()) rowPlan.put("confirmed", r.get("confirmed").asBoolean());
        }
        var result = mapper.createObjectNode().put("added",0).put("updated",uploaded.size()).put("skipped",0);
        result.set("issues",issues);
        if (!issues.isEmpty() || input.path("dryRun").asBoolean()) return result;
        params.set("rows",plan);
        var write = repository.save(params).required(0);
        if (write.has("error")) return write;
        if (write.has("costDirty")) result.set("costDirty", write.get("costDirty"));
        if (tab.equals("accounts")) repository.rollup(params).required(0);
        return result;
    }

    public JsonNode change(JsonNode context) throws SQLException {
        ObjectNode params = context.deepCopy();
        boolean lock = params.required("locked").asBoolean();
        var metadata = info(params);
        if (!metadata.path("manager").asBoolean()) return error(lock ? "managerLock" : "managerUnlock");
        // Outside the first year the lock only closes that year's stock: no roll-up into parent accounts.
        if (lock && !otherYear(metadata)) {
            repository.rollup(params).required(0);
            var issues = checks(params);
            if (!issues.isEmpty()) throw new IllegalStateException("Chưa chốt được: "+issues.get(0).asText());
        } else if (!lock) {
            String reason = text(params.get("reason"));
            if (reason.length()<5 || reason.length()>500) return error("reason");
            params.put("reason",reason);
        }
        return repository.change(params).required(0);
    }
}
