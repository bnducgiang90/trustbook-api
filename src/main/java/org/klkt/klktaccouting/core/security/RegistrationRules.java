package org.klkt.klktaccouting.core.security;

import org.klkt.klktaccouting.exception.CommerceProblem;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.INVALID;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;

public final class RegistrationRules {
    private RegistrationRules() {}
    private static final SecureRandom RANDOM=new SecureRandom();
    public static String email(String input) {
        if (input==null || input.isBlank() || input.length()>80) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
        String value = input.strip().toLowerCase(Locale.ROOT);
        if (!value.matches("[a-z0-9_.+%-]+@[a-z0-9.-]+\\.[a-z]{2,}")) throw new CommerceProblem(INVALID,"Email không hợp lệ.");
        return value;
    }
    public static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
    public static String newCode() { return String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000)); }
    /** Vietnamese phone: 0 then 9 or 10 digits, spaces and dots ignored. Empty is allowed where the phone is optional. */
    public static String phone(String input, boolean required) {
        String value = input == null ? "" : input.replaceAll("[\\s.]", "");
        if (value.isEmpty() && !required) return null;
        if (!value.matches("0[0-9]{9,10}")) throw new CommerceProblem(INVALID,"Số điện thoại gồm 10 hoặc 11 chữ số, bắt đầu bằng 0.");
        return value;
    }
    public static void password(String password, String email) {
        if (password == null || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new CommerceProblem(INVALID,"Mật khẩu cần ít nhất 12 ký tự và tối đa 72 byte.");
        if (password.strip().equalsIgnoreCase(email)) throw new CommerceProblem(INVALID,"Mật khẩu không được trùng email.");
    }

}
