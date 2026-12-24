package org.klkt.klktaccouting.security;


import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.klkt.klktaccouting.service.portal.BookAccessService;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

@Component
public class PortalUnitInterceptor implements HandlerInterceptor {
    private final BookAccessService access;

    PortalUnitInterceptor(BookAccessService access) {
        this.access = access;
    }

    @Override
    @SuppressWarnings("unchecked")
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws SQLException {
        String selected = request.getHeader("X-Portal-Unit");
        String year = request.getHeader("X-Portal-Year");
        boolean hasUnit = selected != null && !selected.isBlank();
        if (!hasUnit && year == null) return true;

        var user = (Map<String, Object>) request.getAttribute("user");
        if (user == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var scoped = new HashMap<>(user);
        if (hasUnit && !selected.equals(user.get("tax_code"))) {
            var params = JsonNodeFactory.instance.objectNode().put("mst",selected)
                    .put("uid",java.util.Objects.toString(user.get("uid"),null));
            var allowed = access.unit(params);
            if (allowed.isEmpty()) {
                AccessAudit.record("deny", user.get("uid"), user.get("tax_code"), selected, request.getMethod(), request.getRequestURI(), "no_unit_access");
                // Spec P7: the page returns to the unit list and says why, instead of showing a bare error.
                throw new org.klkt.klktaccouting.exception.CodedStatusException(HttpStatus.FORBIDDEN, "unit_access_revoked",
                    "Quyền vào đơn vị này đã bị thu hồi.");
            }
            AccessAudit.record("allow", user.get("uid"), user.get("tax_code"), selected, request.getMethod(), request.getRequestURI(),
                allowed.get(0).get("role").asText());
            scoped.put("home_mst", user.get("tax_code"));
            scoped.put("tax_code", selected);
            scoped.put("unit_role", allowed.get(0).get("role").asText());
        }

        // Adding a year must work for a unit that has none yet, and for a browser still sending an old year.
        if (year != null && !"/api/portal/access/years".equals(request.getServletPath())) {
            if (!year.matches("[1-9][0-9]{3}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            int selectedYear = Integer.parseInt(year);
            var params = JsonNodeFactory.instance.objectNode()
                    .put("mst",java.util.Objects.toString(scoped.get("tax_code"),null)).put("year",selectedYear);
            var years = access.year(params);
            if (years.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            scoped.put("financialYear", selectedYear);
        }
        request.setAttribute("user", scoped);
        return true;
    }
}
