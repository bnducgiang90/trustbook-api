package org.klkt.klktaccouting.core.time;

import java.time.ZoneId;
import java.time.ZonedDateTime;

public final class SubscriptionCalendar {
    private SubscriptionCalendar() {}
    public static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");

    public static ZonedDateTime periodEnd(ZonedDateTime start,int anchor,int months) {
        var target=start.plusMonths(months);
        return target.withDayOfMonth(Math.min(anchor,target.toLocalDate().lengthOfMonth()));
    }
}
