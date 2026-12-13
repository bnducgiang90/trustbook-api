package org.klkt.klktaccouting.service.validation;


import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.*;
import jakarta.validation.ValidationException;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class JsonSchemaValidator {

    private final JsonSchemaFactory schemaFactory;
    private final Map<String, JsonSchema> cache = new ConcurrentHashMap<>();

    public JsonSchemaValidator() {
        // Sử dụng SpecVersion tương ứng với schema của bạn
        schemaFactory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7);
    }

    public JsonNode validate(JsonNode data, JsonNode schemaNode) throws JsonSchemaException {
        JsonSchema schema = cache.computeIfAbsent(schemaNode.toString(), key -> schemaFactory.getSchema(schemaNode));
        Set<ValidationMessage> errors = schema.validate(data);
        if (!errors.isEmpty()) {
            throw new ValidationException(errors.stream()
                    .map(this::formatErrorMessage)
                    .collect(Collectors.joining(", ")));
        }
        return data;
    }

    private String formatErrorMessage(ValidationMessage message) {
        return String.format("[%s] %s",
                message.getPath().replace("$.", ""),
                message.getMessage()
        );
    }
}