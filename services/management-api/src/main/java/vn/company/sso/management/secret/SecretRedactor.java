package vn.company.sso.management.secret;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

@Component
public class SecretRedactor {

    public static final String REDACTED = "[REDACTED]";
    private static final String REDACTED_NON_JSON = "\"[REDACTED_NON_JSON]\"";

    private static final Pattern SENSITIVE_KEY_PATTERN = Pattern.compile(
            "(?i)(password|secret|token|authorization|private_?key|signing_?key)"
    );

    private final ObjectMapper objectMapper;

    @Autowired
    public SecretRedactor(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public SecretRedactor() {
        this(new ObjectMapper());
    }

    public String redactJson(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return rawJson;
        }
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            redactNode(root);
            return objectMapper.writeValueAsString(root);
        } catch (JsonProcessingException ex) {
            return REDACTED_NON_JSON;
        }
    }

    private void redactNode(JsonNode node) {
        if (node instanceof ObjectNode objectNode) {
            List<String> fieldNames = new ArrayList<>();
            objectNode.fieldNames().forEachRemaining(fieldNames::add);
            for (String fieldName : fieldNames) {
                if (SENSITIVE_KEY_PATTERN.matcher(fieldName).find()) {
                    objectNode.put(fieldName, REDACTED);
                } else {
                    redactNode(objectNode.get(fieldName));
                }
            }
        } else if (node instanceof ArrayNode arrayNode) {
            for (JsonNode item : arrayNode) {
                redactNode(item);
            }
        }
    }
}
