package vn.company.sso.management.security;

import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.util.StringUtils;
import vn.company.sso.management.config.SecurityProperties;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.tenant.LogicalRealmProvisioner;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantService;
import vn.company.sso.management.tenant.TenantStatus;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public class DynamicOidcClientRegistrationRepository implements ClientRegistrationRepository {

    public static final String PLATFORM_REGISTRATION_ID = "platform";
    public static final String ADMIN_PORTAL_CLIENT_ID = "admin-portal";
    public static final String PLATFORM_SECRET_PATH = "sso/platform/admin-portal";

    private final SecurityProperties securityProperties;
    private final TenantRepository tenantRepository;
    private final SecretStore secretStore;

    public DynamicOidcClientRegistrationRepository(
            SecurityProperties securityProperties,
            TenantRepository tenantRepository,
            SecretStore secretStore
    ) {
        this.securityProperties = Objects.requireNonNull(securityProperties, "securityProperties must not be null");
        this.tenantRepository = Objects.requireNonNull(tenantRepository, "tenantRepository must not be null");
        this.secretStore = Objects.requireNonNull(secretStore, "secretStore must not be null");
    }

    @Override
    public ClientRegistration findByRegistrationId(String registrationId) {
        if (!StringUtils.hasText(registrationId)) {
            return null;
        }
        String normalized = registrationId.trim();
        if (PLATFORM_REGISTRATION_ID.equals(normalized)) {
            String issuer = stripTrailingSlashes(securityProperties.getPlatformIssuer());
            return buildRegistration(PLATFORM_REGISTRATION_ID, "Platform Admin Portal", issuer, PLATFORM_SECRET_PATH);
        }

        Optional<TenantEntity> tenantOpt = Optional.empty();
        if (TenantService.SLUG_PATTERN.matcher(normalized).matches()) {
            tenantOpt = tenantRepository.findBySlug(normalized);
        }
        if (tenantOpt.isEmpty()) {
            try {
                UUID tenantUuid = UUID.fromString(normalized);
                tenantOpt = tenantRepository.findById(tenantUuid);
            } catch (IllegalArgumentException ignored) {
                // Not a UUID
            }
        }
        if (tenantOpt.isEmpty() || tenantOpt.get().getStatus() != TenantStatus.ACTIVE) {
            return null;
        }

        TenantEntity tenant = tenantOpt.get();
        String canonicalRegistrationId = tenant.getSlug();
        String issuer = stripTrailingSlashes(tenant.getIssuerUrl());
        String secretPath = StringUtils.hasText(tenant.getVaultSecretPath())
                ? tenant.getVaultSecretPath()
                : LogicalRealmProvisioner.adminPortalSecretPath(canonicalRegistrationId);
        return buildRegistration(canonicalRegistrationId, tenant.getDisplayName() + " Admin Portal", issuer, secretPath);
    }

    private ClientRegistration buildRegistration(
            String registrationId,
            String clientName,
            String issuer,
            String secretPath
    ) {
        if (!StringUtils.hasText(issuer)) {
            return null;
        }
        Optional<Map<String, String>> secretOpt = secretStore.getSecret(secretPath);
        String clientSecret = secretOpt.map(m -> m.get("client_secret")).orElse(null);
        if (!StringUtils.hasText(clientSecret)) {
            return null;
        }

        return ClientRegistration.withRegistrationId(registrationId)
                .clientId(ADMIN_PORTAL_CLIENT_ID)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .scope("openid", "profile", "email", "acr")
                .authorizationUri(issuer + "/protocol/openid-connect/auth")
                .tokenUri(issuer + "/protocol/openid-connect/token")
                .userInfoUri(issuer + "/protocol/openid-connect/userinfo")
                .jwkSetUri(issuer + "/protocol/openid-connect/certs")
                .issuerUri(issuer)
                .providerConfigurationMetadata(Map.of(
                        "end_session_endpoint", issuer + "/protocol/openid-connect/logout"
                ))
                .userNameAttributeName("sub")
                .clientName(clientName)
                .build();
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
}
