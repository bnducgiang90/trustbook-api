package org.klkt.klktaccouting.core.database.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.postgresql.util.PGobject;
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
            // PostgreSQL delivers the refcursor through OUT even when execute() is false.
            stmt.execute();
            try (ResultSet cursor = (ResultSet) stmt.getObject(values.size() + 1)) {
                if (cursor == null) throw new SQLException("Procedure returned a null cursor", "22004");
                return readCursor(cursor);
            }
        }
    }

    private final ObjectReader json = objectMapper.readerFor(JsonNode.class)
            .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private JsonNode readCursor(ResultSet cursor) throws SQLException {
        var rows = objectMapper.createArrayNode();
        var columns = cursor.getMetaData();
        while (cursor.next()) {
            var row = rows.addObject();
            for (int i = 1; i <= columns.getColumnCount(); i++) {
                String name = columns.getColumnLabel(i);
                Object value = cursor.getObject(i);
                if (value instanceof PGobject pg && ("json".equals(pg.getType()) || "jsonb".equals(pg.getType()))) {
                    try {
                        row.set(name, json.readTree(pg.getValue()));
                    } catch (JsonProcessingException e) {
                        throw new SQLException("Invalid JSON in cursor column " + name, "22032", e);
                    }
                } else if (value instanceof Timestamp timestamp) {
                    row.put(name, new com.fasterxml.jackson.databind.util.StdDateFormat().format(timestamp));
                } else if (value instanceof Date date) {
                    row.put(name, date.toLocalDate().toString());
                } else {
                    row.set(name, objectMapper.valueToTree(value));
                }
            }
        }
        return rows;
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
