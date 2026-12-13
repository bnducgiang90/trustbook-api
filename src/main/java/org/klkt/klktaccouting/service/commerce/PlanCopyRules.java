package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.exception.CommerceProblem;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shape and copy rules for the plan descriptions shown on the public pricing pages.
 * Copy follows UI spec section 11: no em/en dashes, minus sign, arrows, middle dots, curly quotes or emoji,
 * and none of the banned phrases in commerce/site-copy-banned.txt (same list as the front end test).
 * Returns a normalized copy with trimmed text and only the known fields, so stored content never carries extras.
 */
public final class PlanCopyRules {
    public static final List<String> PLANS = List.of("Mini", "Basic", "Pro", "Partner");
    static final Set<String> KINDS = Set.of("inc", "quote", "no", "pending", "text");
    static final Set<String> LIMITS = Set.of("units", "seats");
    private static final String BANNED_CHARS = "—–−→·“”";
    private static final List<String> BANNED_WORDS = loadBanned();

    private PlanCopyRules() {}

    private static List<String> loadBanned() {
        try (InputStream in = PlanCopyRules.class.getResourceAsStream("/commerce/site-copy-banned.txt")) {
            if (in == null) throw new IllegalStateException("Missing commerce/site-copy-banned.txt");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                .map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .map(line -> line.toLowerCase(Locale.ROOT)).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static JsonNode validate(JsonNode content) {
        if (content == null || !content.isObject()) throw new CommerceProblem(CommerceProblem.Reason.INVALID, "Nội dung mô tả gói không hợp lệ.");
        ObjectNode out = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        JsonNode plans = content.path("plans");
        if (!plans.isArray() || plans.size() != PLANS.size()) throw new CommerceProblem(CommerceProblem.Reason.INVALID, "Cần mô tả đủ 4 gói Mini, Basic, Pro, Partner.");
        ArrayNode outPlans = out.putArray("plans");
        for (int i = 0; i < PLANS.size(); i++) {
            JsonNode plan = plans.get(i);
            String key = PLANS.get(i);
            if (!key.equals(plan.path("key").asText())) throw new CommerceProblem(CommerceProblem.Reason.INVALID, "Thứ tự gói phải là Mini, Basic, Pro, Partner.");
            ObjectNode p = outPlans.addObject();
            p.put("key", key);
            p.put("audience", text(plan.path("audience"), 60, "Đối tượng gói " + key));
            p.put("desc", text(plan.path("desc"), 200, "Mô tả gói " + key));
            JsonNode features = plan.path("features");
            if (!features.isArray() || features.isEmpty() || features.size() > 6)
                throw new CommerceProblem(CommerceProblem.Reason.INVALID, "Gói " + key + " cần từ 1 đến 6 dòng tính năng.");
            ArrayNode f = p.putArray("features");
            for (JsonNode item : features) f.add(text(item, 120, "Tính năng gói " + key));
        }
        JsonNode groups = content.path("groups");
        if (!groups.isArray() || groups.isEmpty() || groups.size() > 12) throw new CommerceProblem(CommerceProblem.Reason.INVALID, "Bảng so sánh cần từ 1 đến 12 nhóm.");
        ArrayNode outGroups = out.putArray("groups");
        for (JsonNode group : groups) {
            ObjectNode g = outGroups.addObject();
            String name = text(group.path("name"), 80, "Tên nhóm");
            g.put("name", name);
            JsonNode rows = group.path("rows");
            if (!rows.isArray() || rows.isEmpty() || rows.size() > 20) throw new CommerceProblem(CommerceProblem.Reason.INVALID, "Nhóm " + name + " cần từ 1 đến 20 dòng.");
            ArrayNode outRows = g.putArray("rows");
            for (JsonNode row : rows) {
                ObjectNode r = outRows.addObject();
                String label = text(row.path("label"), 80, "Tên dòng trong nhóm " + name);
                r.put("label", label);
                if (row.hasNonNull("limit")) {
                    String limit = row.path("limit").asText();
                    if (!LIMITS.contains(limit)) throw new CommerceProblem(CommerceProblem.Reason.INVALID, "Dòng " + label + " chỉ lấy được số đơn vị hoặc số người dùng.");
                    r.put("limit", limit);
                    continue;
                }
                JsonNode cells = row.path("cells");
                if (!cells.isArray() || cells.size() != PLANS.size()) throw new CommerceProblem(CommerceProblem.Reason.INVALID, "Dòng " + label + " cần đủ 4 ô.");
                ArrayNode c = r.putArray("cells");
                for (JsonNode cell : cells) {
                    String kind = cell.path("kind").asText();
                    if (!KINDS.contains(kind)) throw new CommerceProblem(CommerceProblem.Reason.INVALID, "Dòng " + label + " có loại ô không hợp lệ.");
                    ObjectNode o = c.addObject();
                    o.put("t", text(cell.path("t"), 80, "Ô trong dòng " + label));
                    o.put("kind", kind);
                }
            }
        }
        return out;
    }

    private static String text(JsonNode node, int max, String what) {
        String value = node == null || !node.isTextual() ? "" : node.asText().trim().replaceAll("\\s+", " ");
        if (value.isEmpty() || value.length() > max) throw new CommerceProblem(CommerceProblem.Reason.INVALID, what + " cần từ 1 đến " + max + " ký tự.");
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            if (BANNED_CHARS.indexOf(cp) >= 0 || emoji(cp))
                throw new CommerceProblem(CommerceProblem.Reason.INVALID, what + " có ký tự không dùng trên trang công khai: " + new String(Character.toChars(cp)) + ". Dùng dấu phẩy, dấu chấm hoặc gạch nối -.");
            i += Character.charCount(cp);
        }
        String lower = value.toLowerCase(Locale.ROOT);
        for (String word : BANNED_WORDS)
            if (lower.contains(word)) throw new CommerceProblem(CommerceProblem.Reason.INVALID, what + " có cụm từ không dùng trên trang công khai: " + word + ".");
        return value;
    }

    private static boolean emoji(int cp) {
        if (cp == 0x00A9 || cp == 0x00AE) return false;
        return (cp >= 0x1F000 && cp <= 0x1FAFF) || (cp >= 0x2600 && cp <= 0x27BF) || (cp >= 0x2B00 && cp <= 0x2BFF) || cp == 0xFE0F;
    }
}
