package vn.company.sso.management.secret;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Component
public class VaultSecretStore implements SecretStore {

    private static final String VAULT_TOKEN_HEADER = "X-Vault-Token";
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    private final RestClient restClient;
    private final VaultProperties properties;
    private final Object tokenLock = new Object();

    private volatile String cachedAppRoleToken;
    private volatile Instant tokenExpiresAt = Instant.EPOCH;

    @Autowired
    public VaultSecretStore(VaultProperties properties) {
        this(RestClient.builder().requestFactory(createTimeoutRequestFactory()), properties);
    }

    public VaultSecretStore(RestClient.Builder restClientBuilder, VaultProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        String baseUrl = stripTrailingSlashes(properties.getUri());
        this.restClient = Objects.requireNonNull(restClientBuilder, "restClientBuilder must not be null")
                .baseUrl(baseUrl)
                .build();
    }

    public static SimpleClientHttpRequestFactory createTimeoutRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    @Override
    public void putSecret(String path, Map<String, String> data) {
        Objects.requireNonNull(data, "data must not be null");
        String uriPath = kvDataPath(path);
        executeWithTokenRetry(() -> {
            restClient.post()
                    .uri(uriPath)
                    .header(VAULT_TOKEN_HEADER, resolveToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("data", data))
                    .retrieve()
                    .toBodilessEntity();
            return null;
        });
    }

    @Override
    public Optional<Map<String, String>> getSecret(String path) {
        String uriPath = kvDataPath(path);
        return executeWithTokenRetry(() -> {
            try {
                JsonNode response = restClient.get()
                        .uri(uriPath)
                        .header(VAULT_TOKEN_HEADER, resolveToken())
                        .retrieve()
                        .body(JsonNode.class);

                if (response == null) {
                    return Optional.empty();
                }
                JsonNode innerData = response.path("data").path("data");
                if (!innerData.isObject()) {
                    return Optional.empty();
                }

                Map<String, String> result = new LinkedHashMap<>();
                Iterator<Map.Entry<String, JsonNode>> fields = innerData.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    JsonNode val = entry.getValue();
                    if (val != null && !val.isNull()) {
                        result.put(entry.getKey(), val.asText());
                    }
                }
                return Optional.of(Collections.unmodifiableMap(result));
            } catch (HttpClientErrorException.NotFound ignored) {
                return Optional.empty();
            }
        });
    }

    @Override
    public void deleteSecret(String path) {
        String uriPath = kvDataPath(path);
        executeWithTokenRetry(() -> {
            try {
                restClient.delete()
                        .uri(uriPath)
                        .header(VAULT_TOKEN_HEADER, resolveToken())
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException.NotFound ignored) {
                // Idempotent delete
            }
            return null;
        });
    }

    @Override
    public void destroySecret(String path) {
        String uriPath = kvMetadataPath(path);
        executeWithTokenRetry(() -> {
            try {
                restClient.delete()
                        .uri(uriPath)
                        .header(VAULT_TOKEN_HEADER, resolveToken())
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException.NotFound ignored) {
                // Idempotent destroy
            }
            return null;
        });
    }

    private <T> T executeWithTokenRetry(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (HttpClientErrorException.Forbidden ex) {
            if (StringUtils.hasText(properties.getToken())) {
                throw ex;
            }
            synchronized (tokenLock) {
                cachedAppRoleToken = null;
                tokenExpiresAt = Instant.EPOCH;
            }
            return call.get();
        }
    }

    @Override
    public boolean probeHealth() {
        try {
            JsonNode health = restClient.get()
                    .uri("/v1/sys/health")
                    .retrieve()
                    .body(JsonNode.class);
            if (health == null) {
                return false;
            }
            return health.path("initialized").asBoolean(false)
                    && !health.path("sealed").asBoolean(true);
        } catch (Exception ex) {
            return false;
        }
    }

    private String resolveToken() {
        if (StringUtils.hasText(properties.getToken())) {
            return properties.getToken();
        }

        Instant now = Instant.now();
        String existing = cachedAppRoleToken;
        if (existing != null && now.isBefore(tokenExpiresAt)) {
            return existing;
        }

        synchronized (tokenLock) {
            now = Instant.now();
            if (cachedAppRoleToken != null && now.isBefore(tokenExpiresAt)) {
                return cachedAppRoleToken;
            }
            if (!StringUtils.hasText(properties.getRoleId()) || !StringUtils.hasText(properties.getSecretId())) {
                throw new IllegalStateException(
                        "Vault authentication is not configured: set sso.vault.token or sso.vault.role-id and sso.vault.secret-id"
                );
            }
            JsonNode loginResponse = restClient.post()
                    .uri("/v1/auth/approle/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "role_id", properties.getRoleId(),
                            "secret_id", properties.getSecretId()
                    ))
                    .retrieve()
                    .body(JsonNode.class);

            if (loginResponse == null || !StringUtils.hasText(loginResponse.path("auth").path("client_token").asText())) {
                throw new IllegalStateException("Vault AppRole login succeeded without returning auth.client_token");
            }

            String clientToken = loginResponse.path("auth").path("client_token").asText();
            long leaseDuration = loginResponse.path("auth").path("lease_duration").asLong(3600L);
            long refreshWindow = leaseDuration > 60 ? leaseDuration - 30 : Math.max(1L, leaseDuration / 2);

            cachedAppRoleToken = clientToken;
            tokenExpiresAt = Instant.now().plusSeconds(refreshWindow);
            return clientToken;
        }
    }

    private String kvDataPath(String rawPath) {
        return buildKvPath("data", rawPath);
    }

    private String kvMetadataPath(String rawPath) {
        return buildKvPath("metadata", rawPath);
    }

    private String buildKvPath(String segment, String rawPath) {
        if (!StringUtils.hasText(rawPath)) {
            throw new IllegalArgumentException("Vault secret path must not be blank");
        }
        String mount = stripLeadingAndTrailingSlashes(
                StringUtils.hasText(properties.getMount()) ? properties.getMount() : "secret"
        );
        String cleanPath = stripLeadingAndTrailingSlashes(rawPath);
        String mountDataPrefix = mount + "/data/";
        String mountMetadataPrefix = mount + "/metadata/";
        String mountPrefix = mount + "/";
        if (cleanPath.startsWith(mountDataPrefix)) {
            cleanPath = cleanPath.substring(mountDataPrefix.length());
        } else if (cleanPath.startsWith(mountMetadataPrefix)) {
            cleanPath = cleanPath.substring(mountMetadataPrefix.length());
        } else if (cleanPath.startsWith(mountPrefix)) {
            cleanPath = cleanPath.substring(mountPrefix.length());
        }
        if (!StringUtils.hasText(cleanPath)) {
            throw new IllegalArgumentException("Vault secret path must not resolve to empty path");
        }
        if (cleanPath.contains("..")
                || cleanPath.contains("\\")
                || cleanPath.contains("?")
                || cleanPath.contains("#")
                || cleanPath.contains("%")
                || cleanPath.chars().anyMatch(ch -> ch <= 0x20 || ch == 0x7F)) {
            throw new IllegalArgumentException("Vault secret path contains forbidden traversal or control characters");
        }
        return "/v1/" + mount + "/" + segment + "/" + cleanPath;
    }

    private static String stripTrailingSlashes(String value) {
        if (value == null) {
            return "";
        }
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private static String stripLeadingAndTrailingSlashes(String value) {
        if (value == null) {
            return "";
        }
        int start = 0;
        int end = value.length();
        while (start < end && value.charAt(start) == '/') {
            start++;
        }
        while (end > start && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(start, end);
    }
}
