package org.klkt.klktaccouting.security;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.klkt.klktaccouting.service.portal.SessionService;
import java.sql.SQLException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

/**
 * Spec P8, P15: ends every session of a user that started before a moment, for example after a password change.
 * Tokens carry their issue time in whole seconds, so the moment is rounded down to a second and taken from the
 * application clock that also stamps the tokens.
 */
@Component
public class SessionGuard {
    private final SessionService sessions;

    public SessionGuard(SessionService sessions) {
        this.sessions = sessions;
    }

    public boolean revoked(Object uid, Date issuedAt) {
        if (uid == null || issuedAt == null) return false;
        var scope = JsonNodeFactory.instance.objectNode().put("uid",uid.toString())
                .put("issuedAt",issuedAt.toInstant().toString());
        try {
            return sessions.revoked(scope).asBoolean();
        } catch (SQLException error) {
            throw new IllegalStateException("Session verification failed",error);
        }
    }

    public Instant endAll(Object uid) {
        Instant at = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        try {
            sessions.end(JsonNodeFactory.instance.objectNode().put("uid",uid.toString()).put("at",at.toString()));
            return at;
        } catch (SQLException error) {
            throw new IllegalStateException("Session invalidation failed",error);
        }
    }
}
