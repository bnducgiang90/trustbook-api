package org.klkt.klktaccouting.security;

import org.springframework.http.HttpStatus;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.service.auth.LoginService;
import java.sql.SQLException;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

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
    private final LoginService service;

    public LoginGuard(LoginService service) {
        this.service = service;
    }

    private ObjectNode scope(Object identifier, String ip) {
        String account = identifier == null ? "" : identifier.toString().strip().toLowerCase(Locale.ROOT);
        return JsonNodeFactory.instance.objectNode().put("account",account).put("ip",ip);
    }

    public void check(Object identifier, String ip) throws SQLException {
        var counts = service.failures(scope(identifier,ip));
        if (counts.required("pair").asLong()>=ACCOUNT_LIMIT || counts.required("address").asLong()>=ADDRESS_LIMIT)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,LOCKED);
    }

    public void failed(Object identifier, String ip) throws SQLException {
        service.failed(scope(identifier,ip));
    }

    public void succeeded(Object identifier, String ip) throws SQLException {
        service.succeeded(scope(identifier,ip));
    }
}
