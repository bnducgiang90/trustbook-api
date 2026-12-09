package org.klkt.klktaccouting.security;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.util.Locale;

/**
 * Spec P15: after 5 wrong passwords in a row for an account from one address, sign-in from that address waits
 * 15 minutes. One address that fails 30 times on any accounts waits as well. Counting the pair, not the account
 * alone, keeps a stranger from locking somebody else out.
 */
@Component
public class LoginGuard {
    static final int ACCOUNT_LIMIT = 5, ADDRESS_LIMIT = 30, MINUTES = 15;
    public static final String LOCKED = "Bạn đã nhập sai mật khẩu 5 lần. Thử lại sau 15 phút, hoặc dùng Quên mật khẩu.";
    private final JdbcTemplate db;

    public LoginGuard(DataSource source) { db = new JdbcTemplate(source); }

    static String account(Object identifier) {
        return identifier == null ? "" : identifier.toString().strip().toLowerCase(Locale.ROOT);
    }

    public void check(Object identifier, String ip) {
        Integer pair = db.queryForObject("""
            select count(*)::int from portal_v2.login_failure where account=? and ip=? and at>now()-(? * interval '1 minute')
            """, Integer.class, account(identifier), ip, MINUTES);
        Integer address = db.queryForObject("""
            select count(*)::int from portal_v2.login_failure where ip=? and at>now()-(? * interval '1 minute')
            """, Integer.class, ip, MINUTES);
        if ((pair != null && pair >= ACCOUNT_LIMIT) || (address != null && address >= ADDRESS_LIMIT))
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, LOCKED);
    }

    public void failed(Object identifier, String ip) {
        db.update("insert into portal_v2.login_failure(account,ip) values(?,?)", account(identifier), ip);
    }

    /** A successful sign-in starts the count again for that account and address. */
    public void succeeded(Object identifier, String ip) {
        db.update("delete from portal_v2.login_failure where account=? and ip=?", account(identifier), ip);
    }
}
