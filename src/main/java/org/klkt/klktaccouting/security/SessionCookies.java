package org.klkt.klktaccouting.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;

import java.util.Set;

/** The browser session cookie. HttpOnly, limited to the API path, Secure outside local development. */
public final class SessionCookies {
    public static final String NAME = "TrustBookSession";
    private SessionCookies() {}

    public static String header(HttpServletRequest req, String token, boolean clear) {
        var cookie = ResponseCookie.from(NAME, token)
            .httpOnly(true).secure(req.isSecure() || !Set.of("127.0.0.1", "localhost", "::1").contains(req.getServerName()))
            .sameSite("Strict").path("/api");
        if (clear) cookie.maxAge(0);
        return cookie.build().toString();
    }
}
