package org.klkt.klktaccouting.core.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;

public final class CatalogColumns {
    private CatalogColumns() {}

    private static final JsonNode CATALOGS;
    static {
        try (var stream = CatalogColumns.class.getResourceAsStream("/catalog-columns.json")) {
            CATALOGS = new ObjectMapper().readTree(stream);
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    public static JsonNode catalogs() {
        return CATALOGS.deepCopy();
    }

    public static JsonNode spec(String key) {
        return CATALOGS.path(key).deepCopy();
    }

    public static JsonNode column(JsonNode spec,String field) {
        for (var col : spec.path("columns")) {
            if (field.equals(col.get("field").asText())) return col;
        }
        throw new IllegalArgumentException("Unknown catalog column");
    }

    private static final DateTimeFormatter VN_DATE = DateTimeFormatter.ofPattern("d/M/uuuu");

    /** Reads a cell into the column's type. Throws IllegalArgumentException with the message for the row. */
    public static Object value(JsonNode c, Object raw) {
        String text = raw == null ? "" : raw.toString().strip();
        if (text.isEmpty()) {
            if (c.get("required").asBoolean()) throw new IllegalArgumentException("Thiếu " + c.get("label").asText().toLowerCase(Locale.ROOT) + ".");
            return null;
        }
        return switch (c.get("kind").asText()) {
            case "code" -> {
                if (text.length() > c.get("max").asInt()) throw new IllegalArgumentException(c.get("label").asText() + " tối đa " + c.get("max").asInt() + " ký tự.");
                if (!text.matches("[\\p{L}0-9_.\\-/]+")) throw new IllegalArgumentException(c.get("label").asText() + " chỉ gồm chữ, số và các dấu _ . - /");
                yield text;
            }
            case "text" -> {
                if (text.length() > c.get("max").asInt()) throw new IllegalArgumentException(c.get("label").asText() + " tối đa " + c.get("max").asInt() + " ký tự.");
                yield text.replaceAll("\\s+", " ");
            }
            case "mst" -> {
                String mst = text.replaceAll("\\s", "");
                if (mst.equals("-")) yield null;
                if (!mst.matches("[0-9]{10}(-?[0-9]{3})?")) throw new IllegalArgumentException("Mã số thuế gồm 10 chữ số, hoặc 10 chữ số và 3 chữ số chi nhánh.");
                yield mst;
            }
            case "number" -> number(raw, c.get("label").asText());
            case "date" -> {
                try {
                    yield text.matches("\\d{4}-\\d{2}-\\d{2}.*") ? LocalDate.parse(text.substring(0, 10)) : LocalDate.parse(text, VN_DATE);
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException(c.get("label").asText() + " cần dạng ngày/tháng/năm, ví dụ 15/01/2026.");
                }
            }
            default -> throw new IllegalArgumentException("Unsupported cell");
        };
    }

    /** Numbers as Excel gives them, or typed the Vietnamese way: 1.250.000,5 */
    public static BigDecimal number(Object raw, String label) {
        return org.klkt.klktaccouting.core.text.SheetNumbers.number(raw,label);
    }

    public static String parent(String code, Set<String> accounts) {
        for (int length = code.length() - 1; length >= 3; length--) {
            String candidate = code.substring(0, length);
            if (accounts.contains(candidate)) return candidate;
        }
        return null;
    }
}
