package org.klkt.klktaccouting.core.database.impl;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.AbstractDatabaseExecutor;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

public class PostgresExecutor extends AbstractDatabaseExecutor {
    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresExecutor.class);

    public PostgresExecutor(DataSource dataSource) {
        super(dataSource);
    }

    @Override
    @Transactional(rollbackFor = SQLException.class)
    public List<Map<String, Object>> executeProcedure(String procedure, Map<String, Object> params) throws SQLException {
        var values = params == null ? Collections.<String, Object>emptyMap() : params;
        try (Connection conn = dataSource.getConnection();
             CallableStatement stmt = prepareProcedureStatement(conn, procedure, values, true, false)) {
            stmt.execute();
            try (ResultSet cursor = (ResultSet) stmt.getObject(values.size() + 1)) {
                return mapResultSetToList(cursor);
            }
        }
    }

    @Override
    @Transactional(rollbackFor = SQLException.class)
    public JsonNode executeProcedureToJson(String procedure, Map<String, Object> params) throws SQLException {
        var values = params == null ? Collections.<String, Object>emptyMap() : params;
        try (Connection conn = dataSource.getConnection();
             CallableStatement stmt = prepareProcedureStatement(conn, procedure, values, true, false)) {
            boolean hasData = stmt.execute();
            if (hasData) {
                try (ResultSet cursor = (ResultSet) stmt.getObject(values.size() + 1)) {
                    return resultSetToJson(cursor);
                }
            }
            return objectMapper.createObjectNode();
        }
    }

    @Override
    protected CallableStatement prepareProcedureStatement(Connection conn, String procedure, Map<String, Object> params, boolean hasOutCursor, boolean hasOutputParam) throws SQLException {
        String sql;
        int paramCount = params != null ? params.size() : 0;

        // Nếu có out cursor, thì thêm 1 chỗ cho nó ở đầu
        if (hasOutCursor) {
            sql = "CALL " + procedure + "(" + String.join(",", Collections.nCopies(paramCount + 1, "?")) + ")";
        }
        else if (hasOutputParam) {
            sql = "CALL " + procedure + "(" + String.join(",", Collections.nCopies(paramCount + 1, "?")) + ")";
        }
        else {
            sql = "CALL " + procedure + "(" + String.join(",", Collections.nCopies(paramCount, "?")) + ")";
        }
        LOGGER.info("PostgresExecutor - Using procedure: {}", procedure);
        LOGGER.info("Generated SQL: {}", sql);
        CallableStatement stmt = conn.prepareCall(sql);
        this.setParams(stmt, params);
        if (hasOutCursor) stmt.registerOutParameter(params.size() + 1, Types.REF_CURSOR);
        if (hasOutputParam) stmt.registerOutParameter(params.size() + 1  , Types.VARCHAR);
        return stmt;
    }

}
