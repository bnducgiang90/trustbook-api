package org.klkt.klktaccouting.core.text;

import java.util.Map;
import java.util.Objects;

public final class MembershipText {
    private MembershipText() {}

    static final Map<String, String> ROLES = Map.of("manager", "quản trị đơn vị", "accountant", "kế toán");
    public static String change(String action, String oldRole, String newRole) {
        String from = ROLES.getOrDefault(Objects.toString(oldRole, ""), "chưa có quyền");
        String to = ROLES.getOrDefault(Objects.toString(newRole, ""), "");
        return switch (action) {
            case "revoke" -> "Thu hồi quyền " + from;
            case "transfer" -> "Được chuyển quyền quản trị đơn vị";
            default -> "Đổi từ " + from + " sang " + to;
        };
    }

    public static String mask(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return email;
        return email.charAt(0) + "***" + email.substring(at);
    }
}
