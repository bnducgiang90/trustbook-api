package org.klkt.klktaccouting.repository.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.Map;

@Repository
public class NoticeRepository {
    private final IDatabaseExecutor database;

    public NoticeRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode list(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.notice_list_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode read(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.notice_read_v1", Map.of("p_params",params.toString()));
    }

    public JsonNode mute(JsonNode params) throws SQLException {
        return database.executeProcedureToJson("portal_v2.notice_mute_v1", Map.of("p_params",params.toString()));
    }
}
