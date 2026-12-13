package org.klkt.klktaccouting.core.text;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class AccountRules {
    private AccountRules() {}

    public static String text(String value, int min, int max, String label) {
        String clean = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (clean.length() < min || clean.length() > max)
            throw new IllegalArgumentException(min > 0 ? label + " cần từ " + min + " đến " + max + " ký tự." : label + " tối đa " + max + " ký tự.");
        return clean;
    }
    /** Vietnamese phone: 0 then 9 or 10 digits, spaces and dots ignored. Empty clears it. */
    public static String phone(String input) {
        String value = input == null ? "" : input.replaceAll("[\\s.]", "");
        if (value.isEmpty()) return null;
        if (!value.matches("0[0-9]{9,10}")) throw new IllegalArgumentException("Số điện thoại gồm 10 hoặc 11 chữ số, bắt đầu bằng 0.");
        return value;
    }

    public static void checkPassword(String next, String current, String email, String username) {
        if (next == null || next.length() < 12 || next.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new IllegalArgumentException("Mật khẩu mới cần ít nhất 12 ký tự và tối đa 72 byte.");
        String plain = next.strip();
        if (plain.equalsIgnoreCase(Objects.toString(email, "")) || plain.equalsIgnoreCase(Objects.toString(username, "")))
            throw new IllegalArgumentException("Mật khẩu mới không được trùng email hoặc tên đăng nhập.");
        if (next.equals(current)) throw new IllegalArgumentException("Mật khẩu mới cần khác mật khẩu hiện tại.");
    }
}
