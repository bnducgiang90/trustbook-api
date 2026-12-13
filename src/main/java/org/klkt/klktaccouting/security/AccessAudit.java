package org.klkt.klktaccouting.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * BA spec G19 (workbook #27): structured evidence of unit-level access decisions.
 * Written to logs/access-audit.log by the "trustbook.access" logger (logback-spring.xml).
 * Format: key=value pairs, values without spaces, one decision per line.
 */
public final class AccessAudit {
    private static final Logger LOG = LoggerFactory.getLogger("trustbook.access");
    private AccessAudit() {}

    public static void record(String decision, Object uid, Object homeMst, Object unit, String method, String path, String reason) {
        LOG.info("decision={} uid={} home={} unit={} method={} path={} reason={}",
            clean(decision), clean(uid), clean(homeMst), clean(unit), clean(method), clean(path), clean(reason));
    }
    private static String clean(Object value) {
        if (value == null) return "-";
        String text = value.toString().replaceAll("[\\s=]+", "_");
        return text.isEmpty() ? "-" : (text.length() > 200 ? text.substring(0, 200) : text);
    }
}
