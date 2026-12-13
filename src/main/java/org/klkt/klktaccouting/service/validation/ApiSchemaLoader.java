package org.klkt.klktaccouting.service.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.util.AntPathMatcher;

import java.io.IOException;

@Service
public class ApiSchemaLoader {
    private final JsonNode schemas;
    private final AntPathMatcher matcher = new AntPathMatcher();

    public ApiSchemaLoader(ObjectMapper mapper) throws IOException {
        try (var stream = new ClassPathResource("api-schemas.json").getInputStream()) {
            schemas = mapper.readTree(stream);
        }
    }

    public JsonNode findSchema(JsonNode request) {
        for (var entry : schemas) {
            if (matcher.match(entry.required("api_router").asText(), request.required("path").asText())
                    && entry.required("method").asText().equalsIgnoreCase(request.required("method").asText())) {
                return entry.required("schema");
            }
        }
        return MissingNode.getInstance();
    }
}
