package org.klkt.klktaccouting.repository;


import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.util.*;

@Repository
public class CoreRepository {
    private final ObjectMapper objectMapper;

    private final IDatabaseExecutor dbExecutor;

    public CoreRepository(IDatabaseExecutor dbExecutor, ObjectMapper objectMapper) {
        this.dbExecutor = dbExecutor;
        this.objectMapper = objectMapper;
    }

    public List<Map<String, Object>> get_list_data_by_user(Map<String, Object> data) throws Exception {
        String json = this.objectMapper.writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);
        List<Map<String, Object>> rs = dbExecutor.executeProcedure(
                "sp_core_get_list_data_by_user",
                params
        );

        return rs;
    }

    public Map<String, Object> upsert_tax_doc(Map<String, Object> data) throws Exception {
        String json = this.objectMapper.writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);

        Map<String, Object> rs = dbExecutor.executeProcedureWithOutputParams(
                "sp_core_insert_tax_docs_by_user_output",
                params
        );
        //Map.of("p_params", json)

        // Trả về một List chứa Map báo thành công
        Map<String, Object> result = new HashMap<>();
        result.put("hdr_id", rs.get("p_output"));

        return result;
    }





}
