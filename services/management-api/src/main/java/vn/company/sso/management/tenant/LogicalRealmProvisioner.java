package vn.company.sso.management.tenant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vn.company.sso.management.app.AppClientProvisioningHelper;
import vn.company.sso.management.app.ApplicationEntity;
import vn.company.sso.management.app.ApplicationRepository;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.IdentitySource;
import vn.company.sso.management.identity.IdentityStatus;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.TenantCredentials;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LogicalRealmProvisioner implements TenantProvisioner {

    private static final String TEMPLATE_PATH = "keycloak/tenant-realm-template.json";
    private static final Pattern PLACEHOLDER_PATTERN =
            Pattern.compile("\\{\\{(TENANT_SLUG|TENANT_DISPLAY_NAME|ADMIN_PORTAL_SECRET|PORTAL_BASE_URL|ADMIN_API_AUDIENCE|ADMIN_API_SCOPE|WEBAUTHN_RP_ID|WEBAUTHN_RP_ENTITY_NAME|SMTP_HOST|SMTP_PORT|SMTP_FROM|SMTP_SSL|SMTP_STARTTLS|SMTP_AUTH|SMTP_USER|SMTP_PASSWORD)\\}\\}");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final KeycloakAdminGateway keycloakAdminGateway;
    private final SecretStore secretStore;
    private final TenantCredentials tenantCredentials;
    private final TenantRealmProfileProperties realmProfile;
    private final AdminBindingRepository adminBindingRepository;
    private final ApplicationRepository applicationRepository;
    private final IdentityRecordRepository identityRecordRepository;
    private final ObjectMapper objectMapper;
    private final String realmTemplate;

    @org.springframework.beans.factory.annotation.Autowired
    public LogicalRealmProvisioner(
            KeycloakAdminGateway keycloakAdminGateway,
            SecretStore secretStore,
            TenantCredentials tenantCredentials,
            TenantRealmProfileProperties realmProfile,
            AdminBindingRepository adminBindingRepository,
            ApplicationRepository applicationRepository,
            IdentityRecordRepository identityRecordRepository,
            ObjectMapper objectMapper
    ) {
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.secretStore = Objects.requireNonNull(secretStore);
        this.tenantCredentials = Objects.requireNonNull(tenantCredentials);
        this.realmProfile = Objects.requireNonNull(realmProfile);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.applicationRepository = Objects.requireNonNull(applicationRepository);
        this.identityRecordRepository = identityRecordRepository;
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.realmTemplate = loadTemplate();
    }

    public LogicalRealmProvisioner(
            KeycloakAdminGateway keycloakAdminGateway,
            SecretStore secretStore,
            AdminBindingRepository adminBindingRepository,
            ApplicationRepository applicationRepository,
            ObjectMapper objectMapper
    ) {
        this(
                keycloakAdminGateway,
                secretStore,
                new TenantCredentials(secretStore),
                new TenantRealmProfileProperties(),
                adminBindingRepository,
                applicationRepository,
                null,
                objectMapper
        );
    }

    @Override
    public IsolationMode supportedMode() {
        return IsolationMode.LOGICAL_REALM;
    }

    @Override
    public void provision(
            TenantEntity tenant,
            String initialAdminUsername,
            String initialAdminEmail,
            String operationId
    ) {
        provision(tenant, initialAdminUsername, initialAdminEmail, null, operationId);
    }

    @Override
    public void provision(
            TenantEntity tenant,
            String initialAdminUsername,
            String initialAdminEmail,
            String initialAdminFullName,
            String operationId
    ) {
        Objects.requireNonNull(tenant, "tenant must not be null");

        String slug = tenant.getSlug();
        String vaultPath = adminPortalSecretPath(slug);
        tenant.setVaultSecretPath(vaultPath);

        String adminPortalSecret = resolveOrCreateAdminPortalSecret(vaultPath);

        if (!keycloakAdminGateway.realmExists(slug)) {
            String renderedRealmJson = renderRealmTemplate(slug, tenant.getDisplayName(), adminPortalSecret);
            keycloakAdminGateway.createRealmFromJson(renderedRealmJson);
        }

        keycloakAdminGateway.detachDefaultRolesScope(slug);

        if (StringUtils.hasText(initialAdminUsername)
                && StringUtils.hasText(initialAdminEmail)
                && adminBindingRepository.countByTenantIdAndRoleAndActiveTrue(tenant.getId(), AdminRole.TENANT_ADMIN) == 0) {
            String trimmedUsername = initialAdminUsername.trim();
            String trimmedEmail = initialAdminEmail.trim().toLowerCase(java.util.Locale.ROOT);
            String[] nameParts = splitVietnameseFullName(initialAdminFullName, trimmedUsername);
            String firstName = nameParts[0];
            String lastName = nameParts[1];
            String fullName = StringUtils.hasText(initialAdminFullName)
                    ? initialAdminFullName.trim()
                    : (lastName + " " + firstName).trim();

            String userId = keycloakAdminGateway.createUser(
                    slug,
                    new KeycloakUserRequest(
                            trimmedUsername,
                            trimmedEmail,
                            firstName,
                            lastName,
                            true,
                            List.of("UPDATE_PASSWORD", "CONFIGURE_TOTP")
                    )
            );
            Instant now = Instant.now();
            AdminBindingEntity binding = new AdminBindingEntity(
                    UUID.randomUUID(),
                    tenant.getIssuerUrl(),
                    userId,
                    trimmedEmail,
                    AdminRole.TENANT_ADMIN,
                    tenant.getId(),
                    true,
                    now
            );
            binding.setCompanyOwner(true);
            adminBindingRepository.saveAndFlush(binding);

            if (identityRecordRepository != null
                    && identityRecordRepository.findByIssuerAndSubject(tenant.getIssuerUrl(), userId).isEmpty()) {
                identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                        UUID.randomUUID(),
                        tenant.getId(),
                        "OWNER-001",
                        tenant.getIssuerUrl(),
                        userId,
                        trimmedEmail,
                        fullName,
                        IdentitySource.LOCAL,
                        1L,
                        IdentityStatus.ACTIVE,
                        false,
                        now,
                        now
                ));
            }
        }
    }

    private static String[] splitVietnameseFullName(String rawFullName, String fallbackUsername) {
        if (!StringUtils.hasText(rawFullName)) {
            return new String[]{fallbackUsername, "Admin"};
        }
        String[] tokens = rawFullName.trim().split("\\s+");
        if (tokens.length == 1) {
            return new String[]{tokens[0], tokens[0]};
        }
        String firstName = tokens[tokens.length - 1];
        StringBuilder lastBuilder = new StringBuilder();
        for (int i = 0; i < tokens.length - 1; i++) {
            if (i > 0) {
                lastBuilder.append(' ');
            }
            lastBuilder.append(tokens[i]);
        }
        return new String[]{firstName, lastBuilder.toString()};
    }

    @Override
    public void disable(TenantEntity tenant) {
        Objects.requireNonNull(tenant, "tenant must not be null");
        keycloakAdminGateway.setRealmEnabled(tenant.getSlug(), false);
    }

    @Override
    public void rename(TenantEntity tenant, String oldSlug, String newSlug) {
        Objects.requireNonNull(tenant, "tenant must not be null");
        keycloakAdminGateway.renameRealm(oldSlug, newSlug);
    }

    @Override
    public void decommission(TenantEntity tenant) {
        Objects.requireNonNull(tenant, "tenant must not be null");
        keycloakAdminGateway.deleteRealm(tenant.getSlug());
        List<ApplicationEntity> apps = applicationRepository.findByTenantIdOrderByCreatedAtDesc(tenant.getId());
        List<String> appVaultPaths = apps.stream()
                .map(app -> StringUtils.hasText(app.getVaultSecretPath())
                        ? app.getVaultSecretPath()
                        : AppClientProvisioningHelper.clientSecretPath(tenant.getSlug(), app.getClientId()))
                .toList();
        String vaultPath = StringUtils.hasText(tenant.getVaultSecretPath())
                ? tenant.getVaultSecretPath()
                : adminPortalSecretPath(tenant.getSlug());
        tenantCredentials.destroyAllTenantSecrets(tenant.getSlug(), vaultPath, appVaultPaths);
    }

    public static String adminPortalSecretPath(String slug) {
        return "sso/tenants/" + slug + "/clients/admin-portal";
    }

    private String resolveOrCreateAdminPortalSecret(String vaultPath) {
        Optional<Map<String, String>> existing = secretStore.getSecret(vaultPath);
        if (existing.isPresent() && StringUtils.hasText(existing.get().get("client_secret"))) {
            return existing.get().get("client_secret");
        }
        String generated = generateSecret();
        secretStore.putSecret(vaultPath, Map.of(
                "client_id", "admin-portal",
                "client_secret", generated
        ));
        return generated;
    }

    private String renderRealmTemplate(String slug, String displayName, String adminPortalSecret) {
        String normalizedPortalBaseUrl = normalizePortalBaseUrl(realmProfile.getPortalBaseUrl());
        String adminApiAudience = StringUtils.hasText(realmProfile.getAdminApiAudience())
                ? realmProfile.getAdminApiAudience().trim()
                : "sso-management-admin-api";
        String adminApiScope = StringUtils.hasText(realmProfile.getAdminApiScope())
                ? realmProfile.getAdminApiScope().trim()
                : "sso:admin";

        Map<String, String> values = new LinkedHashMap<>();
        values.put("TENANT_SLUG", escapeJsonValue(slug));
        values.put("TENANT_DISPLAY_NAME", escapeJsonValue(displayName));
        values.put("ADMIN_PORTAL_SECRET", escapeJsonValue(adminPortalSecret));
        values.put("PORTAL_BASE_URL", escapeJsonValue(normalizedPortalBaseUrl));
        values.put("ADMIN_API_AUDIENCE", escapeJsonValue(adminApiAudience));
        values.put("ADMIN_API_SCOPE", escapeJsonValue(adminApiScope));
        values.put("WEBAUTHN_RP_ID", escapeJsonValue(realmProfile.getWebauthnRpId()));
        values.put("WEBAUTHN_RP_ENTITY_NAME", escapeJsonValue(realmProfile.getWebauthnRpEntityName()));
        values.put("SMTP_HOST", escapeJsonValue(realmProfile.getSmtpHost()));
        values.put("SMTP_PORT", escapeJsonValue(String.valueOf(realmProfile.getSmtpPort())));
        values.put("SMTP_FROM", escapeJsonValue(realmProfile.getSmtpFrom()));
        values.put("SMTP_SSL", escapeJsonValue(String.valueOf(realmProfile.isSmtpSsl())));
        values.put("SMTP_STARTTLS", escapeJsonValue(String.valueOf(realmProfile.isSmtpStarttls())));
        values.put("SMTP_AUTH", escapeJsonValue(String.valueOf(realmProfile.isSmtpAuth())));
        values.put("SMTP_USER", escapeJsonValue(realmProfile.getSmtpUser() != null ? realmProfile.getSmtpUser() : ""));
        values.put("SMTP_PASSWORD", escapeJsonValue(realmProfile.getSmtpPassword() != null ? realmProfile.getSmtpPassword() : ""));

        Matcher templateTokens = Pattern.compile("\\{\\{([A-Z0-9_]+)\\}\\}").matcher(realmTemplate);
        while (templateTokens.find()) {
            String token = templateTokens.group(1);
            if (!values.containsKey(token)) {
                throw new IllegalStateException("Tenant realm template contains unmapped placeholder: {{" + token + "}}");
            }
        }

        Matcher matcher = PLACEHOLDER_PATTERN.matcher(realmTemplate);
        StringBuilder renderedBuilder = new StringBuilder(realmTemplate.length() + 128);
        while (matcher.find()) {
            String replacement = values.get(matcher.group(1));
            matcher.appendReplacement(renderedBuilder, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(renderedBuilder);
        String rendered = renderedBuilder.toString();
        try {
            objectMapper.readTree(rendered);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Rendered tenant realm template is invalid JSON", e);
        }
        return rendered;
    }

    private static String normalizePortalBaseUrl(String raw) {
        String value = StringUtils.hasText(raw) ? raw.trim() : "https://admin.sso.local";
        if (!(value.startsWith("https://") || value.startsWith("http://"))) {
            throw new IllegalArgumentException("portalBaseUrl must use http:// or https://");
        }
        if (value.contains("*")) {
            throw new IllegalArgumentException("portalBaseUrl must not contain wildcards");
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private String escapeJsonValue(String value) {
        try {
            String quoted = objectMapper.writeValueAsString(value == null ? "" : value);
            return quoted.substring(1, quoted.length() - 1);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to JSON-escape template value", e);
        }
    }

    private static String generateSecret() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String loadTemplate() {
        ClassPathResource resource = new ClassPathResource(TEMPLATE_PATH);
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load classpath resource " + TEMPLATE_PATH, e);
        }
    }
}
