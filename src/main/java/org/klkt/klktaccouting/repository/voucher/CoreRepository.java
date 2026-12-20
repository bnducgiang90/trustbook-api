package org.klkt.klktaccouting.repository.voucher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class CoreRepository {
    private final IDatabaseExecutor database;
    private final ObjectMapper mapper;

    public CoreRepository(IDatabaseExecutor database, ObjectMapper mapper) {
        this.database = database;
        this.mapper = mapper;
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("public.sp_core_get_list_data_by_user",Map.of("p_params",params.toString()));
    }

    public JsonNode partnerOptions(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.partner_options_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode upsert(JsonNode params) throws SQLException {
        var result = database.executeProcedureWithOutputParams("public.sp_core_insert_tax_docs_by_user_output",
                Map.of("p_params",params.toString()));
        return mapper.valueToTree(result.get("p_output"));
    }

    public JsonNode prepareDirect(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.core_direct_prepare_v1", Map.of("p_params", params.toString()));
    }

    public JsonNode finalizeDirect(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.core_direct_finalize_v1", Map.of("p_params", params.toString()));
    }
}
