package org.klkt.klktaccouting.repository.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class CateRepository {
    private final IDatabaseExecutor database;

    private final ObjectMapper mapper;

    public CateRepository(IDatabaseExecutor database,ObjectMapper mapper) {
        this.mapper = mapper;
        this.database = database;
    }

    public JsonNode accounts(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.lookup_accounts_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode details(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.lookup_details_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode partnerSearch(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_search_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode partnerSave(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_save_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode partnerStatus(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_status_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode partnerRoles(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_roles_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode employeeSearch(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.employee_search_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode employeeSave(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.employee_save_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode search(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("public.sp_cate_search",Map.of("p_params",params.toString()));
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("public.sp_cate_get_list_data",Map.of("p_params",params.toString()));
    }

    public JsonNode balance(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("public.sp_tbldmtaikhoan_chitiet_get_balance",Map.of("p_params",params.toString()));
    }

    public JsonNode syncPartnerProfile(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_profile_sync_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode assetOpeningState(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.asset_opening_state_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode assetRow(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.asset_row_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode sharedCheck(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.opening_shared_check_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode upsert(JsonNode params) throws SQLException {
        var output = database.executeProcedureWithOutputParams("public.sp_cate_upsert",Map.of("p_params",params.toString()));
        return mapper.valueToTree(output.get("p_output"));
    }

    public JsonNode status(JsonNode params) throws SQLException {
        var output = database.executeProcedureWithOutputParams("public.sp_cate_update_status",Map.of("p_params",params.toString()));
        return mapper.valueToTree(output.get("p_output"));
    }

    public JsonNode opening(JsonNode params) throws SQLException {
        var output = database.executeProcedureWithOutputParams("public.sp_tbldmtaikhoan_update_balance",Map.of("p_params",params.toString()));
        return mapper.valueToTree(output.get("p_output"));
    }

    public JsonNode update(JsonNode params) throws SQLException {
        var output = database.executeProcedureWithOutputParams("public.sp_cate_update",Map.of("p_params",params.toString()));
        return mapper.valueToTree(output.get("p_output"));
    }
}
