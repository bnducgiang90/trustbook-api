package org.klkt.klktaccouting.core.text;

import java.math.BigDecimal;

public final class SheetNumbers {
    private SheetNumbers() {}

    public static BigDecimal number(Object raw, String label) {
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

    public static BigDecimal amount(Object v) {
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof Number n) return new BigDecimal(n.toString());
        String s = v.toString().replace(" ", "").strip();
        if (s.isEmpty()) return BigDecimal.ZERO;
        // Same reading as the catalog import: 1.250 is one thousand two hundred fifty, 12,5 is twelve and a half.
        try {
            return number(s, "Số tiền");
        } catch (IllegalArgumentException e) {
            throw new NumberFormatException(s);
        }
    }
}
