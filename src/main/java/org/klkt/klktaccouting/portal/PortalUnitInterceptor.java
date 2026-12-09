package org.klkt.klktaccouting.portal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
class PortalUnitInterceptor implements HandlerInterceptor {
    private final IDatabaseExecutor database;

    PortalUnitInterceptor(IDatabaseExecutor database) {
        this.database = database;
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
            var params = new LinkedHashMap<String, Object>();
            params.put("mst", selected);
            params.put("uid", user.get("uid"));
            var allowed = database.executeQuery("select role from portal_v2.unit_access where mst=? and user_id=?", params);
            if (allowed.isEmpty()) {
                AccessAudit.record("deny", user.get("uid"), user.get("tax_code"), selected, request.getMethod(), request.getRequestURI(), "no_unit_access");
                // Spec P7: the page returns to the unit list and says why, instead of showing a bare error.
                throw new org.klkt.klktaccouting.exception.CodedStatusException(HttpStatus.FORBIDDEN, "unit_access_revoked",
                    "Quyền vào đơn vị này đã bị thu hồi.");
            }
            AccessAudit.record("allow", user.get("uid"), user.get("tax_code"), selected, request.getMethod(), request.getRequestURI(),
                String.valueOf(allowed.get(0).get("role")));
            scoped.put("home_mst", user.get("tax_code"));
            scoped.put("tax_code", selected);
            scoped.put("unit_role", String.valueOf(allowed.get(0).get("role")));
        }

        if (year != null) {
            if (!year.matches("[1-9][0-9]{3}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            int selectedYear = Integer.parseInt(year);
            var params = new LinkedHashMap<String, Object>();
            params.put("mst", scoped.get("tax_code"));
            params.put("year", selectedYear);
            var years = database.executeQuery("select namtc from public.tbldmnamtaichinh where mst=? and namtc=?", params);
            if (years.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            scoped.put("financialYear", selectedYear);
        }
        request.setAttribute("user", scoped);
        return true;
    }
}
