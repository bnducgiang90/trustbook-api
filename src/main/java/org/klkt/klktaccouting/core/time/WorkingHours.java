package org.klkt.klktaccouting.core.time;

import java.time.*;

public final class WorkingHours {
    private WorkingHours() {}
    private static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    /** Minutes between two instants that fall on working time, Monday to Friday 08:00 to 17:30 in Vietnam. */
    public static long workingMinutes(Instant from, Instant to) {
        if (!from.isBefore(to)) return 0;
        long total = 0;
        var day = from.atZone(ZONE).toLocalDate();
        var last = to.atZone(ZONE).toLocalDate();
        for (; !day.isAfter(last); day = day.plusDays(1)) {
            var dow = day.getDayOfWeek();
            if (dow == java.time.DayOfWeek.SATURDAY || dow == java.time.DayOfWeek.SUNDAY) continue;
            Instant open = day.atTime(8, 0).atZone(ZONE).toInstant(), close = day.atTime(17, 30).atZone(ZONE).toInstant();
            Instant a = from.isAfter(open) ? from : open, b = to.isBefore(close) ? to : close;
            if (a.isBefore(b)) total += Duration.between(a, b).toMinutes();
        }
        return total;
    }

}
