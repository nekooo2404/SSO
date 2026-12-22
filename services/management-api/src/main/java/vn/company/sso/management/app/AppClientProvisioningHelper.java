package vn.company.sso.management.app;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakClientRequest;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.tenant.TenantEntity;

import java.net.URI;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Component
public class AppClientProvisioningHelper {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final KeycloakAdminGateway keycloakAdminGateway;
    private final SecretStore secretStore;
    private final ObjectMapper objectMapper;

    public AppClientProvisioningHelper(
            KeycloakAdminGateway keycloakAdminGateway,
            SecretStore secretStore,
            ObjectMapper objectMapper
    ) {
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.secretStore = Objects.requireNonNull(secretStore);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    public static String clientSecretPath(String tenantSlug, String clientId) {
        return "sso/tenants/" + tenantSlug + "/clients/" + clientId;
    }

    /**
     * Generates/resolves the confidential client secret in Vault SecretStore and provisions a
     * hardened, DISABLED OIDC client in Keycloak (PKCE S256, dedicated aud=clientId, no roles scope).
     * Returns only the Vault secret path so the plaintext secret never escapes into DB/audits.
     */
    public String provisionDisabledClient(ApplicationEntity app, TenantEntity tenant) {
        Objects.requireNonNull(app, "app must not be null");
        Objects.requireNonNull(tenant, "tenant must not be null");

        String vaultPath = clientSecretPath(tenant.getSlug(), app.getClientId());
        String clientSecret = resolveOrCreateClientSecret(vaultPath, app.getClientId());

        List<String> redirectUris = parseStringList(app.getRedirectUris());
        List<String> webOrigins = deriveWebOrigins(redirectUris);

        if (!keycloakAdminGateway.clientExists(tenant.getSlug(), app.getClientId())) {
            keycloakAdminGateway.createClient(
                    tenant.getSlug(),
                    new KeycloakClientRequest(
                            app.getClientId(),
                            app.getDisplayName(),
                            clientSecret,
                            "https://" + app.getFqdn(),
                            redirectUris,
                            webOrigins,
                            app.getBackchannelLogoutUri(),
                            false,
                            app.getClientId()
                    )
            );
        }
        return vaultPath;
    }

    public List<String> parseStringList(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, STRING_LIST_TYPE);
            return parsed != null ? parsed : List.of();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize JSON string list", ex);
        }
    }

    public String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    public List<String> deriveWebOrigins(List<String> redirectUris) {
        Set<String> origins = new LinkedHashSet<>();
        for (String uri : redirectUris) {
            try {
                URI parsed = URI.create(uri);
                if (parsed.getScheme() != null && parsed.getHost() != null) {
                    String origin = parsed.getScheme() + "://" + parsed.getHost()
                            + (parsed.getPort() > 0 ? ":" + parsed.getPort() : "");
                    origins.add(origin);
                }
            } catch (IllegalArgumentException ignored) {
                // Already validated before reaching provisioning
            }
        }
        return List.copyOf(origins);
    }

    private String resolveOrCreateClientSecret(String vaultPath, String clientId) {
        Optional<Map<String, String>> existing = secretStore.getSecret(vaultPath);
        if (existing.isPresent() && StringUtils.hasText(existing.get().get("client_secret"))) {
            return existing.get().get("client_secret");
        }
        String generated = generateSecret();
        secretStore.putSecret(vaultPath, Map.of(
                "client_id", clientId,
                "client_secret", generated
        ));
        return generated;
    }

    private static String generateSecret() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
