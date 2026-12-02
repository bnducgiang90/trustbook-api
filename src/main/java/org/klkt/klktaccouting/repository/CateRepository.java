package org.klkt.klktaccouting.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.util.*;
import java.sql.SQLException;

@Repository
public class CateRepository {
    private final ObjectMapper objectMapper;

    private final IDatabaseExecutor dbExecutor;

    public CateRepository(IDatabaseExecutor dbExecutor, ObjectMapper objectMapper) {
        this.dbExecutor = dbExecutor;
        this.objectMapper = objectMapper;
    }

    public List<Map<String, Object>> accounts(String taxCode) throws SQLException {
        return dbExecutor.executeQuery("""
                select sohieutk, ten_tk, sohieutk_cha, trang_thai,
                       du_no_dau_ky::text, du_co_dau_ky::text
                from public.tbldmtaikhoan
                where mst = ?
                order by sohieutk
                """, Map.of("mst", taxCode));
    }

    public List<Map<String, Object>> accountDetails(String taxCode, String code) throws SQLException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("mst", taxCode);
        params.put("sohieutk", code);
        return dbExecutor.executeQuery("""
                select ma_chitiet, ten_chitiet, du_no_dau_ky::text, du_co_dau_ky::text
                from public.tbldmtaikhoan_chitiet
                where mst = ? and sohieutk = ?
                order by ma_chitiet
                """, params);
    }

    public List<Map<String, Object>> get_list_cate_data(Map<String, Object> data) throws Exception {
        String json = this.objectMapper.writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);
        List<Map<String, Object>> rs = dbExecutor.executeProcedure(
                "sp_cate_get_list_data",
                params
        );

        return rs;
    }

    public List<Map<String, Object>> get_list_cate_search(Map<String, Object> data) throws Exception {
        String json = this.objectMapper.writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);
        List<Map<String, Object>> rs = dbExecutor.executeProcedure(
                "sp_cate_search",
                params
        );

        return rs;
    }

    public Map<String, Object> upsert_cate(Map<String, Object> data) throws Exception {
        String json = this.objectMapper.writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);

        Map<String, Object> rs = dbExecutor.executeProcedureWithOutputParams(
                "sp_cate_upsert",
                params
        );
        // Trả về một List chứa Map báo thành công
        Map<String, Object> result = new HashMap<>();
        result.put("out_data", rs.get("p_output"));

        return result;
    }

    public Map<String, Object> update_status(Map<String, Object> data) throws Exception {
        String json = this.objectMapper.writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);

        Map<String, Object> rs = dbExecutor.executeProcedureWithOutputParams(
                "sp_cate_update_status",
                params
        );
        // Trả về một List chứa Map báo thành công
        Map<String, Object> result = new HashMap<>();
        result.put("out_data", rs.get("p_output"));

        return result;
    }

    public Map<String, Object> dmtaikhoan_update_balance(Map<String, Object> data) throws Exception {
        String json = this.objectMapper.writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);

        Map<String, Object> rs = dbExecutor.executeProcedureWithOutputParams(
                "sp_tbldmtaikhoan_update_balance",
                params
        );
        // Trả về một List chứa Map báo thành công
        Map<String, Object> result = new HashMap<>();
        result.put("out_data", rs.get("p_output"));

        return result;
    }

    public List<Map<String, Object>> dmtaikhoan_chitiet_get_balance(Map<String, Object> data) throws Exception {
        String json = this.objectMapper.writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);
        List<Map<String, Object>> rs = dbExecutor.executeProcedure(
                "sp_tbldmtaikhoan_chitiet_get_balance",
                params
        );

        return rs;
    }

    public Map<String, Object> update(Map<String, Object> data) throws Exception {
        String json = this.objectMapper.writeValueAsString(data);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("p_params", json);

        Map<String, Object> rs = dbExecutor.executeProcedureWithOutputParams(
                "sp_cate_update",
                params
        );
        // Trả về một List chứa Map báo thành công
        Map<String, Object> result = new HashMap<>();
        result.put("out_data", rs.get("p_output"));

        return result;
    }

}
