package vn.company.sso.sdk.jwt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.text.ParseException;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fetches JSON Web Key Sets (JWKS) strictly for a configured trusted issuer.
 */
@FunctionalInterface
public interface JwksProvider {

    JWKSet fetchJwks(String issuer) throws IOException;

    static JwksProvider http(Duration timeout) {
        return new HttpJwksProvider(timeout, Map.of());
    }

    static JwksProvider http(Duration timeout, Map<String, String> jwksUriOverrides) {
        return new HttpJwksProvider(timeout, jwksUriOverrides);
    }

    /**
     * Default HTTP-based JWKS provider using {@link HttpClient} with bounded connect/read timeouts,
     * OIDC Discovery ({@code /.well-known/openid-configuration} -> {@code jwks_uri}) with same-origin
     * SSRF validation, and fallback to Keycloak's {@code {issuer}/protocol/openid-connect/certs}.
     */
    final class HttpJwksProvider implements JwksProvider {

        private static final Logger log = LoggerFactory.getLogger(HttpJwksProvider.class);
        private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

        private final HttpClient httpClient;
        private final Duration readTimeout;
        private final ObjectMapper objectMapper;
        private final Map<String, String> jwksUriOverrides;
        private final ConcurrentHashMap<String, URI> discoveredJwksUris = new ConcurrentHashMap<>();

        public HttpJwksProvider() {
            this(DEFAULT_TIMEOUT, Map.of());
        }

        public HttpJwksProvider(Duration timeout, Map<String, String> jwksUriOverrides) {
            this(HttpClient.newBuilder()
                            .connectTimeout(Objects.requireNonNull(timeout, "timeout must not be null"))
                            .followRedirects(HttpClient.Redirect.NEVER)
                            .build(),
                    timeout,
                    jwksUriOverrides);
        }

        public HttpJwksProvider(HttpClient httpClient, Duration readTimeout, Map<String, String> jwksUriOverrides) {
            this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
            this.readTimeout = Objects.requireNonNull(readTimeout, "readTimeout must not be null");
            this.objectMapper = new ObjectMapper();
            this.jwksUriOverrides = jwksUriOverrides == null ? Map.of() : Map.copyOf(jwksUriOverrides);
        }

        @Override
        public JWKSet fetchJwks(String issuer) throws IOException {
            if (issuer == null || issuer.isBlank()) {
                throw new IOException("Issuer must not be blank");
            }
            URI jwksUri = resolveJwksUri(issuer);
            HttpRequest request = HttpRequest.newBuilder(jwksUri)
                    .timeout(readTimeout)
                    .header("Accept", "application/json")
                    .GET()
                    .build();

            HttpResponse<String> response = send(request);
            if (response.statusCode() != 200) {
                throw new IOException("JWKS endpoint " + jwksUri + " returned HTTP " + response.statusCode());
            }

            try {
                return JWKSet.parse(response.body());
            } catch (ParseException e) {
                throw new IOException("Failed to parse JWKS JSON from " + jwksUri, e);
            }
        }

        private URI resolveJwksUri(String issuer) {
            String override = jwksUriOverrides.get(issuer);
            if (override != null && !override.isBlank()) {
                return URI.create(override.trim());
            }
            URI cached = discoveredJwksUris.get(issuer);
            if (cached != null) {
                return cached;
            }
            URI discovered = discoverJwksUri(issuer);
            if (discovered != null) {
                discoveredJwksUris.putIfAbsent(issuer, discovered);
                return discovered;
            }
            return URI.create(stripTrailingSlash(issuer) + "/protocol/openid-connect/certs");
        }

        private URI discoverJwksUri(String issuer) {
            String base = stripTrailingSlash(issuer);
            URI discoveryUri = URI.create(base + "/.well-known/openid-configuration");
            try {
                HttpRequest request = HttpRequest.newBuilder(discoveryUri)
                        .timeout(readTimeout)
                        .header("Accept", "application/json")
                        .GET()
                        .build();
                HttpResponse<String> response = send(request);
                if (response.statusCode() == 200) {
                    JsonNode node = objectMapper.readTree(response.body());
                    String rawJwksUri = node.path("jwks_uri").asText(null);
                    if (rawJwksUri != null && !rawJwksUri.isBlank()) {
                        URI candidate = URI.create(rawJwksUri.trim());
                        if (isSameOrigin(URI.create(base), candidate)) {
                            return candidate;
                        }
                        log.warn("Ignoring discovered jwks_uri {} with different origin from issuer {}",
                                candidate, issuer);
                    }
                }
            } catch (Exception e) {
                log.debug("OIDC discovery failed for issuer {}, using fallback certs endpoint for this attempt: {}",
                        issuer, e.getMessage());
            }
            return null;
        }

        private HttpResponse<String> send(HttpRequest request) throws IOException {
            try {
                return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while calling " + request.uri(), e);
            }
        }

        private static String stripTrailingSlash(String value) {
            String trimmed = value.trim();
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            return trimmed;
        }

        public static boolean isSameOrigin(URI issuerUri, URI candidateUri) {
            if (issuerUri == null || candidateUri == null) {
                return false;
            }
            String issuerScheme = issuerUri.getScheme();
            String candidateScheme = candidateUri.getScheme();
            if (issuerScheme == null || candidateScheme == null) {
                return false;
            }
            if (!"http".equalsIgnoreCase(candidateScheme) && !"https".equalsIgnoreCase(candidateScheme)) {
                return false;
            }
            String issuerHost = issuerUri.getHost();
            String candidateHost = candidateUri.getHost();
            if (issuerHost == null || issuerHost.isBlank() || candidateHost == null || candidateHost.isBlank()) {
                return false;
            }
            return issuerScheme.equalsIgnoreCase(candidateScheme)
                    && issuerHost.equalsIgnoreCase(candidateHost)
                    && effectivePort(issuerUri) == effectivePort(candidateUri);
        }

        private static int effectivePort(URI uri) {
            if (uri.getPort() != -1) {
                return uri.getPort();
            }
            return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        }
    }
}
