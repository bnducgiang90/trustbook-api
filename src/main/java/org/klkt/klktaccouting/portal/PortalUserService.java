package org.klkt.klktaccouting.portal;

import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.sql.SQLException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Service
public class PortalUserService {
    private final IDatabaseExecutor database;
    private final PasswordEncoder encoder;

    public PortalUserService(IDatabaseExecutor database, PasswordEncoder encoder) {
        this.database = database;
        this.encoder = encoder;
    }

    public record NewUser(String username, String password, String email, String name) {}

    public void create(Map<String, Object> user, NewUser input) throws SQLException {
        var params = PortalActor.from(user).parameters();
        if (input.username() == null || !input.username().matches("[a-zA-Z0-9_.@-]{3,80}")
                || input.password() == null || input.password().length() < 12
                || input.password().getBytes(StandardCharsets.UTF_8).length > 72
                || input.email() == null || input.email().length() > 200 || !input.email().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")
                || input.name() == null || input.name().isBlank() || input.name().length() > 150) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        params.put("login", input.username());
        params.put("hash", encoder.encode(input.password()));
        params.put("email", input.email());
        params.put("fullName", input.name().strip());
        var result = database.executeQuery("""
                with s(mst,uid,login,hash,email,fullname) as (values(?::text,?::text,?::text,?::text,?::text,?::text)),
                allowed as (select s.*,k.id,k.u_id from s join public.k_orgs k on k.tax_code=s.mst
                  join portal_v2.unit_access a on a.mst=s.mst and a.user_id=s.uid and a.role='manager'),
                reserved as (insert into portal_v2.provisioned_login(username)
                  select login from allowed where not exists(select 1 from public.k_users u where u.username=allowed.login)
                  on conflict do nothing returning username)
                insert into public.k_users(username,email,hash_password,password,fullname,org_id,org_u_id)
                  select a.login,a.email,a.hash,'',a.fullname,a.id,a.u_id from allowed a join reserved r on r.username=a.login
                returning u_id
                """, params);
        if (result.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tên đăng nhập đã có hoặc tài khoản chưa có quyền tạo.");
        }
    }
}
