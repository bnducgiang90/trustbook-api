package org.klkt.klktaccouting.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Repository
public class AuthRepository {

    private final IDatabaseExecutor dbExecutor;

    public AuthRepository(IDatabaseExecutor dbExecutor) {
        this.dbExecutor = dbExecutor;
    }

    public void createUser(Map<String, Object> data) throws Exception {

        String json = new ObjectMapper().writeValueAsString(data);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);
        dbExecutor.executeProcedureNonQuery("sp_users_insert", params);
    }

    public Map<String, Object> getUserByUsername(Map<String, Object> data) throws Exception {
        String json = new ObjectMapper().writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);
        List<Map<String, Object>> rs = dbExecutor.executeProcedure("sp_users_get_by_username", params);
        if (rs!=null && rs.size()>0)
            return rs.get(0);
        return null;
    }

    /**
     * Spec P9: the user name for what was typed on the sign-in page. A user name wins; otherwise an email
     * that belongs to exactly one account. Returns null when nothing matches, so the normal failure follows.
     */
    public String usernameForLogin(String identifier) throws Exception {
        // Positional parameters follow the insertion order of the map.
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("username", identifier);
        params.put("has_at", identifier);
        params.put("email", identifier);
        List<Map<String, Object>> rs = dbExecutor.executeQuery("""
                select coalesce((select username from public.k_users where username=?),
                  (select min(username) from public.k_users where position('@' in ?)>0 and lower(email)=lower(?) having count(*)=1)) as username
                """, params);
        return rs == null || rs.isEmpty() || rs.get(0).get("username") == null ? null : rs.get(0).get("username").toString();
    }

    /** The latest fiscal year opened for a unit, or null. */
    public Object latestYear(String mst) throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("mst", mst);
        List<Map<String, Object>> rs = dbExecutor.executeQuery("select max(namtc) as year from public.tbldmnamtaichinh where mst=?", params);
        return rs == null || rs.isEmpty() ? null : rs.get(0).get("year");
    }

    // Same grant the portal checks for X-Portal-Unit: a unit the user may open besides the home unit.
    public boolean hasUnitAccess(Object userId, String mst) throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("mst", mst);
        params.put("user_id", String.valueOf(userId));
        List<Map<String, Object>> rs = dbExecutor.executeQuery(
                "select 1 from portal_v2.unit_access where mst=? and user_id=?", params);
        return rs != null && !rs.isEmpty();
    }

}
