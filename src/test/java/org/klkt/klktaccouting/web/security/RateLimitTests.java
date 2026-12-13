package org.klkt.klktaccouting.web.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RateLimitTests {
    @Test void cloudflareAddressWinsOverAForgedForwardedHeader() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.9");
        request.addHeader("X-Forwarded-For", "1.2.3.4, 203.0.113.7");
        request.addHeader("CF-Connecting-IP", "203.0.113.7");
        assertEquals("203.0.113.7", RateLimit.ip(request));
    }

    @Test void fallsBackToForwardedHeaderThenSocket() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.9");
        assertEquals("10.0.0.9", RateLimit.ip(request));
        request.addHeader("X-Forwarded-For", "198.51.100.2, 10.0.0.1");
        assertEquals("198.51.100.2", RateLimit.ip(request));
        assertEquals("", RateLimit.ip(null));
    }
}
