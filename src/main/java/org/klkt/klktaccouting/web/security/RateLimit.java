package org.klkt.klktaccouting.web.security;

import jakarta.servlet.http.HttpServletRequest;
import org.klkt.klktaccouting.service.commerce.RateService;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Request counters in commerce.rate_event (spec R1.2, R8.7). Called before any heavy database work.
 * Old rows are removed by the mail sender every hour.
 */
@Component
public class RateLimit {
    private final RateService service;
    public RateLimit(RateService service) { this.service = service; }

    /** Counts this request and refuses it with 429 when more than max happened within the window. */
    public void hit(String kind, String key, int max, Duration window, String message) {
        if (!service.hit(JsonNodeFactory.instance.objectNode().put("kind", kind).put("key", key)
                .put("max", max).put("seconds", window.toSeconds())).asBoolean()) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, message);
        }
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
