package org.klkt.klktaccouting.portal;

import org.springframework.web.bind.annotation.*;
import java.sql.SQLException;
import java.util.Map;

@RestController
@RequestMapping("/api/portal/access/users")
public class PortalUserAdmin {
    private final PortalUserService users;

    public PortalUserAdmin(PortalUserService users) {
        this.users = users;
    }

    @PostMapping
    public void create(@RequestAttribute("user") Map<String, Object> user,
                       @RequestBody PortalUserService.NewUser input) throws SQLException {
        users.create(user, input);
    }
}
