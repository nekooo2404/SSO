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
    private static final Pattern BEARER_JWT_PATTERN = Pattern.compile(
            "(?i)Bearer\\s+[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*"
    );
    private static final Pattern RAW_JWT_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_-])eyJ[A-Za-z0-9_-]{6,}\\.[A-Za-z0-9_-]{6,}\\.[A-Za-z0-9_-]*(?![A-Za-z0-9_-])"
    );
    private static final Pattern VAULT_TOKEN_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_-])(?:hvs|hvb|hvr)\\.[A-Za-z0-9_-]{6,}(?![A-Za-z0-9_-])"
    );

    private final ObjectMapper objectMapper;

    @Autowired
    public SecretRedactor(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public SecretRedactor() {
        this(new ObjectMapper());
    }

    public String redactText(String rawText) {
        if (rawText == null || rawText.isEmpty()) {
            return rawText;
        }
        String scrubbed = BEARER_JWT_PATTERN.matcher(rawText).replaceAll("Bearer " + REDACTED);
        scrubbed = RAW_JWT_PATTERN.matcher(scrubbed).replaceAll(REDACTED);
        scrubbed = VAULT_TOKEN_PATTERN.matcher(scrubbed).replaceAll(REDACTED);
        return scrubbed;
    }

    public String redactJson(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return rawJson;
        }
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            if (root.isTextual()) {
                return objectMapper.writeValueAsString(redactText(root.asText()));
            }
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
                    JsonNode child = objectNode.get(fieldName);
                    if (child != null && child.isTextual()) {
                        String original = child.asText();
                        String scrubbed = redactText(original);
                        if (!scrubbed.equals(original)) {
                            objectNode.put(fieldName, scrubbed);
                        }
                    } else {
                        redactNode(child);
                    }
                }
            }
        } else if (node instanceof ArrayNode arrayNode) {
            for (int i = 0; i < arrayNode.size(); i++) {
                JsonNode item = arrayNode.get(i);
                if (item != null && item.isTextual()) {
                    String original = item.asText();
                    String scrubbed = redactText(original);
                    if (!scrubbed.equals(original)) {
                        arrayNode.set(i, scrubbed);
                    }
                } else {
                    redactNode(item);
                }
            }
        }
    }
}
