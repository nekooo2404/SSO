package vn.company.sso.management.identity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.HrmHmacFilter;
import vn.company.sso.management.security.HrmHmacVerifier;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

@Component
public class QSystemHrmHttpGateway implements QSystemHrmGateway {

    public static final String TIMESTAMP_HEADER = "X-HRM-Timestamp";
    private static final String EMPLOYEES_PATH = "/api/v1/internal/sso/hrm-employees";
    private static final String IDENTITY_LINKS_PATH = "/api/v1/internal/sso/identity-links";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);

    private final RestClient.Builder restClientBuilder;
    private final SecretStore secretStore;
    private final ObjectMapper objectMapper;

    @Autowired
    public QSystemHrmHttpGateway(
            SecretStore secretStore,
            ObjectMapper objectMapper
    ) {
        this(RestClient.builder().requestFactory(createRequestFactory()), secretStore, objectMapper);
    }

    public QSystemHrmHttpGateway(
            RestClient.Builder restClientBuilder,
            SecretStore secretStore,
            ObjectMapper objectMapper
    ) {
        this.restClientBuilder = Objects.requireNonNull(restClientBuilder);
        this.secretStore = Objects.requireNonNull(secretStore);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    private static SimpleClientHttpRequestFactory createRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    @Override
    public List<QSystemEmployeeRecord> fetchEmployees(QSystemHrmTarget target) {
        Objects.requireNonNull(target, "target must not be null");
        String baseUrl = stripTrailingSlash(target.baseUrl());
        if (!StringUtils.hasText(baseUrl)) {
            throw new IllegalStateException("QSystem HRM baseUrl is not configured for tenant " + target.tenantSlug());
        }
        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        String signature = sign(target.hmacSecretPath(), timestamp + "\nGET\n" + EMPLOYEES_PATH);

        RestClient client = restClientBuilder.baseUrl(baseUrl).build();
        JsonNode root = client.get()
                .uri(uriBuilder -> uriBuilder
                        .path(EMPLOYEES_PATH)
                        .queryParam("tenantSlug", target.tenantSlug())
                        .build())
                .header(TIMESTAMP_HEADER, timestamp)
                .header(HrmHmacFilter.SIGNATURE_HEADER, "sha256=" + signature)
                .retrieve()
                .body(JsonNode.class);

        if (root == null) {
            return List.of();
        }
        JsonNode items = root.isArray() ? root : root.path("employees");
        if (items == null || !items.isArray()) {
            return List.of();
        }
        List<QSystemEmployeeRecord> result = new ArrayList<>(items.size());
        for (JsonNode node : items) {
            String userId = textOrNull(node, "userId");
            String email = textOrNull(node, "email");
            if (!StringUtils.hasText(userId) || !StringUtils.hasText(email)) {
                continue;
            }
            result.add(new QSystemEmployeeRecord(
                    userId,
                    textOrNull(node, "employeeCode"),
                    email,
                    textOrNull(node, "fullName"),
                    textOrNull(node, "status"),
                    node.path("legalHold").asBoolean(false),
                    node.path("sourceVersion").asLong(1L),
                    textOrNull(node, "ssoIssuer"),
                    textOrNull(node, "ssoSubject")
            ));
        }
        return result;
    }

    @Override
    public void notifyIdentityLink(QSystemHrmTarget target, QSystemIdentityLinkPayload payload) {
        Objects.requireNonNull(target, "target must not be null");
        String baseUrl = stripTrailingSlash(target.baseUrl());
        if (!StringUtils.hasText(baseUrl)) {
            return;
        }
        String rawBody = toJson(payload);
        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        String canonical = timestamp + "\nPOST\n" + IDENTITY_LINKS_PATH + "\n"
                + payload.userId() + "|" + payload.issuer() + "|" + payload.subject() + "|" + payload.tenantSlug();
        String signature = sign(target.hmacSecretPath(), canonical);

        RestClient client = restClientBuilder.baseUrl(baseUrl).build();
        client.post()
                .uri(IDENTITY_LINKS_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .header(TIMESTAMP_HEADER, timestamp)
                .header(HrmHmacFilter.SIGNATURE_HEADER, "sha256=" + signature)
                .body(rawBody)
                .retrieve()
                .toBodilessEntity();
    }

    private String sign(String secretPath, String canonical) {
        String effectivePath = StringUtils.hasText(secretPath) ? secretPath.trim() : HrmHmacVerifier.HRM_SECRET_PATH;
        String signingKey = secretStore.getSecret(effectivePath)
                .map(data -> data.get(HrmHmacVerifier.SIGNING_KEY_FIELD))
                .orElse(null);
        if (!StringUtils.hasText(signingKey) && !HrmHmacVerifier.HRM_SECRET_PATH.equals(effectivePath)) {
            signingKey = secretStore.getSecret(HrmHmacVerifier.HRM_SECRET_PATH)
                    .map(data -> data.get(HrmHmacVerifier.SIGNING_KEY_FIELD))
                    .orElse(null);
        }
        if (!StringUtils.hasText(signingKey)) {
            throw new IllegalStateException("HRM HMAC signing key is not configured in Vault at " + effectivePath);
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to sign QSystem HRM request", e);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return StringUtils.hasText(text) ? text.trim() : null;
    }

    private static String stripTrailingSlash(String value) {
        if (value == null) {
            return "";
        }
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }
}
