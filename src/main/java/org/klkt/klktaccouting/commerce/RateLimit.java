package org.klkt.klktaccouting.commerce;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.time.Duration;

/**
 * Request counters in commerce.rate_event (spec R1.2, R8.7). Called before any heavy database work.
 * Old rows are removed by the mail sender every hour.
 */
@Component
public class RateLimit {
    private final JdbcTemplate db;
    public RateLimit(DataSource source) { db = new JdbcTemplate(source); }

    /** Counts this request and refuses it with 429 when more than max happened within the window. */
    public void hit(String kind, String key, int max, Duration window, String message) {
        // One advisory lock per counter keeps two parallel requests from both passing the last free slot.
        db.queryForList("select pg_advisory_xact_lock(hashtext(?))", kind + ":" + key);
        Long count = db.queryForObject("select count(*) from commerce.rate_event where kind=? and key=? and at>now()-(? * interval '1 second')",
            Long.class, kind, key, window.toSeconds());
        if (count != null && count >= max) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, message);
        db.update("insert into commerce.rate_event(kind,key) values(?,?)", kind, key);
    }

    /**
     * Client address for rate limits. Render runs behind Cloudflare, which sets CF-Connecting-IP and overwrites any
     * value the client sent; X-Forwarded-For is only a fallback because Render appends to a client-supplied header.
     */
    public static String ip(HttpServletRequest request) {
        if (request == null) return "";
        String cloudflare = request.getHeader("CF-Connecting-IP");
        if (cloudflare != null && !cloudflare.isBlank()) return cloudflare.strip();
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",")[0].strip();
        return request.getRemoteAddr() == null ? "" : request.getRemoteAddr();
    }

    public static String agent(HttpServletRequest request) {
        String value = request == null ? null : request.getHeader("User-Agent");
        if (value == null) return "";
        return value.length() > 300 ? value.substring(0, 300) : value;
    }
}
