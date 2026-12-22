package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class VoucherSettingRepository {
    private final IDatabaseExecutor database;

    public VoucherSettingRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode get(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.voucher_setting_get_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode save(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.voucher_setting_save_v1", Map.of("p_params",params.toString()));
    }
}
