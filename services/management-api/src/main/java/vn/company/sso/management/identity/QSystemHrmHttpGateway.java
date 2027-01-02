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
import vn.company.sso.management.security.TenantCredentials;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Component
public class QSystemHrmHttpGateway implements QSystemHrmGateway {

    public static final String TIMESTAMP_HEADER = "X-HRM-Timestamp";
    private static final String EMPLOYEES_PATH = "/api/v1/internal/sso/hrm-employees";
    private static final String IDENTITY_LINKS_PATH = "/api/v1/internal/sso/identity-links";
    private static final String ENTITLEMENTS_PUSH_PATH = "/api/v1/internal/sso/entitlements-push";
    private static final String REGISTRY_ENTITLEMENTS_PATH = "/registry/entitlements";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);

    private final RestClient.Builder restClientBuilder;
    private final TenantCredentials tenantCredentials;
    private final ObjectMapper objectMapper;

    @Autowired
    public QSystemHrmHttpGateway(
            TenantCredentials tenantCredentials,
            ObjectMapper objectMapper
    ) {
        this(RestClient.builder().requestFactory(createRequestFactory()), tenantCredentials, objectMapper);
    }

    public QSystemHrmHttpGateway(
            RestClient.Builder restClientBuilder,
            SecretStore secretStore,
            ObjectMapper objectMapper
    ) {
        this(restClientBuilder, new TenantCredentials(Objects.requireNonNull(secretStore)), objectMapper);
    }

    public QSystemHrmHttpGateway(
            RestClient.Builder restClientBuilder,
            TenantCredentials tenantCredentials,
            ObjectMapper objectMapper
    ) {
        this.restClientBuilder = Objects.requireNonNull(restClientBuilder);
        this.tenantCredentials = Objects.requireNonNull(tenantCredentials);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    private static org.springframework.http.client.JdkClientHttpRequestFactory createRequestFactory() {
        java.net.http.HttpClient httpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
                .build();
        org.springframework.http.client.JdkClientHttpRequestFactory factory =
                new org.springframework.http.client.JdkClientHttpRequestFactory(httpClient);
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

    @Override
    public SiloHealthProbeResult probeSiloHealth(String rawBaseUrl) {
        String baseUrl = stripTrailingSlash(rawBaseUrl);
        if (!StringUtils.hasText(baseUrl)) {
            return new SiloHealthProbeResult(false, 0, null, null, null, 0, "Missing Silo API base URL");
        }
        long startNanos = System.nanoTime();
        try {
            RestClient client = restClientBuilder.baseUrl(baseUrl).build();
            JsonNode root = client.get()
                    .uri(REGISTRY_ENTITLEMENTS_PATH)
                    .retrieve()
                    .body(JsonNode.class);
            int latencyMs = (int) Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            if (root == null) {
                return new SiloHealthProbeResult(false, latencyMs, null, null, null, 0, "Empty response from Silo");
            }
            String tenantSlug = textOrNull(root, "tenantSlug");
            String governanceMode = textOrNull(root, "governanceMode");
            String commercialStatus = root.has("commercial") && root.get("commercial").isObject()
                    ? textOrNull(root.get("commercial"), "commercialStatus")
                    : "ACTIVE";
            int moduleCount = root.has("enabledModules") && root.get("enabledModules").isArray()
                    ? root.get("enabledModules").size()
                    : 0;
            String summary = "OK (" + latencyMs + "ms) · mode=" + (governanceMode != null ? governanceMode : "UNKNOWN")
                    + " · status=" + (commercialStatus != null ? commercialStatus : "ACTIVE")
                    + " · modules=" + moduleCount;
            return new SiloHealthProbeResult(true, latencyMs, tenantSlug, governanceMode, commercialStatus, moduleCount, summary);
        } catch (RuntimeException ex) {
            int latencyMs = (int) Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            if (msg.length() > 280) {
                msg = msg.substring(0, 280);
            }
            return new SiloHealthProbeResult(false, latencyMs, null, null, null, 0, "UNREACHABLE: " + msg);
        }
    }

    @Override
    public boolean pushEntitlementSnapshot(QSystemHrmTarget target, String productCode, Object snapshotPayload) {
        Objects.requireNonNull(target, "target must not be null");
        String baseUrl = stripTrailingSlash(target.baseUrl());
        if (!StringUtils.hasText(baseUrl) || snapshotPayload == null) {
            return false;
        }
        String rawBody = toJson(snapshotPayload);
        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        String effectiveProduct = StringUtils.hasText(productCode) ? productCode.trim().toLowerCase() : "qsystem";
        String canonical = timestamp + "\nPOST\n" + ENTITLEMENTS_PUSH_PATH + "\n"
                + target.tenantSlug() + "|" + effectiveProduct;
        String signature = sign(target.hmacSecretPath(), canonical);

        RestClient client = restClientBuilder.baseUrl(baseUrl).build();
        client.post()
                .uri(ENTITLEMENTS_PUSH_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .header(TIMESTAMP_HEADER, timestamp)
                .header(HrmHmacFilter.SIGNATURE_HEADER, "sha256=" + signature)
                .body(rawBody)
                .retrieve()
                .toBodilessEntity();
        return true;
    }

    private String sign(String secretPath, String canonical) {
        return tenantCredentials.signOutbound(secretPath, canonical);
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
