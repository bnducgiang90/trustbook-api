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

}
