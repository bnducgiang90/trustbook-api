package org.klkt.klktaccouting.service.catalog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.catalog.MetadataRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = SQLException.class)
public class MetadataService {
    private final MetadataRepository repository;
    private final ObjectMapper mapper;

    public JsonNode tables(JsonNode params) throws SQLException {
        var tables = repository.tables(params);
        // Legacy metadata stores nested objects and arrays in text columns.
        for (var row : tables) {
            row.fields().forEachRemaining(entry -> {
                String text = entry.getValue().asText("");
                if (text.startsWith("{") || text.startsWith("[")) {
                    try {
                        entry.setValue(mapper.readTree(text));
                    } catch (JsonProcessingException ignored) {
                        // Preserve malformed descriptions as ordinary text.
                    }
                }
            });
        }
        return tables;
    }

    public JsonNode metadata(JsonNode params) throws SQLException {
        var meta = tables(params).get(0);
        if (meta == null) throw new SQLException("Unknown catalog", "P0002");
        var result = mapper.createObjectNode();
        result.set("metadata", meta);
        var values = result.putObject("dropdownValues");
        var definitions = meta.path("column_dropdown_sources");
        for (int i = 0; i < definitions.size(); i++) {
            var def = definitions.path(i);
            if ("dropdown".equals(def.path("type").asText())) {
                ObjectNode query = params.deepCopy();
                values.set(def.path("name").asText(), rows(query.put("dropdown", i)));
            }
        }
        return result;
    }

    public JsonNode rows(JsonNode params) throws SQLException {
        return repository.read(params);
    }

    public JsonNode change(JsonNode params) throws SQLException {
        if (!params.path("data").isObject()) throw new SQLException("Invalid record", "TB400");
        return BooleanNode.valueOf(repository.write(params).get(0).path("affected").asLong() > 0);
    }
}
