package org.klkt.klktaccouting.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Timestamp;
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
    private final JdbcTemplate db;

    public SessionGuard(DataSource source) { db = new JdbcTemplate(source); }

    /** True when the token was issued before the user's sessions were ended. */
    public boolean revoked(Object uid, Date issuedAt) {
        if (uid == null || issuedAt == null) return false;
        var rows = db.queryForList("select valid_after from portal_v2.user_session where user_id=?", Timestamp.class, uid.toString());
        return !rows.isEmpty() && rows.get(0) != null && issuedAt.toInstant().isBefore(rows.get(0).toInstant());
    }

    /** Ends all sessions issued before now. A token issued afterwards, even within the same second, stays valid. */
    public Instant endAll(Object uid) {
        Instant at = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        db.update("""
            insert into portal_v2.user_session(user_id,valid_after) values(?,?)
            on conflict(user_id) do update set valid_after=excluded.valid_after
            """, uid.toString(), Timestamp.from(at));
        return at;
    }
}
