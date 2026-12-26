package vn.company.sso.management.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vn.company.sso.management.identity.TenantHrmConfigEntity;
import vn.company.sso.management.identity.TenantHrmConfigRepository;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.tenant.TenantRepository;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;

/**
 * Deep module unifying all per-tenant cryptographic credentials (HMAC signing, verification,
 * rotation, and offboard cleanup) over the SecretStore seam with strict non-downgrade isolation.
 */
@Component
public class TenantCredentials {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final SecretStore secretStore;
    private final TenantRepository tenantRepository;
    private final TenantHrmConfigRepository tenantHrmConfigRepository;

    @Autowired
    public TenantCredentials(
            SecretStore secretStore,
            TenantRepository tenantRepository,
            TenantHrmConfigRepository tenantHrmConfigRepository
    ) {
        this.secretStore = Objects.requireNonNull(secretStore, "secretStore must not be null");
        this.tenantRepository = tenantRepository;
        this.tenantHrmConfigRepository = tenantHrmConfigRepository;
    }

    public TenantCredentials(SecretStore secretStore) {
        this(secretStore, null, null);
    }

    public static String tenantHmacPath(String tenantSlug) {
        return "sso/tenants/" + tenantSlug.trim() + "/hrm-hmac";
    }

    public static String tenantSmtpSecretPath(String tenantSlug) {
        return "sso/tenants/" + tenantSlug.trim() + "/smtp";
    }

    /**
     * Signs an outbound Silo request strictly using the tenant's configured Vault key.
     * Refuses to silently downgrade to the legacy global key when an explicit tenant path is provided.
     */
    public String signOutbound(String secretPath, String canonical) {
        String effectivePath = StringUtils.hasText(secretPath)
                ? secretPath.trim()
                : HrmHmacVerifier.HRM_SECRET_PATH;
        String signingKey = secretStore.getSecret(effectivePath)
                .map(data -> data.get(HrmHmacVerifier.SIGNING_KEY_FIELD))
                .orElse(null);
        if (!StringUtils.hasText(signingKey)) {
            throw new IllegalStateException(
                    "Tenant HMAC signing key is missing in Vault at " + effectivePath + " (global fallback forbidden)"
            );
        }
        return hmacHex(signingKey, canonical.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Resolves the inbound HMAC signing key for a tenant without cross-tenant downgrade.
     */
    public String resolveInboundSigningKey(String tenantSlug) {
        if (StringUtils.hasText(tenantSlug) && tenantRepository != null && tenantHrmConfigRepository != null) {
            String normalizedSlug = tenantSlug.trim();
            var tenantOpt = tenantRepository.findBySlug(normalizedSlug);
            if (tenantOpt.isPresent()) {
                var cfgOpt = tenantHrmConfigRepository.findByTenantId(tenantOpt.get().getId());
                if (cfgOpt.isPresent() && StringUtils.hasText(cfgOpt.get().getHmacSecretPath())) {
                    String tenantPath = cfgOpt.get().getHmacSecretPath().trim();
                    return secretStore.getSecret(tenantPath)
                            .map(data -> data.get(HrmHmacVerifier.SIGNING_KEY_FIELD))
                            .filter(StringUtils::hasText)
                            .orElse(null);
                }
            }
            String conventionalPath = tenantHmacPath(normalizedSlug);
            String conventional = secretStore.getSecret(conventionalPath)
                    .map(data -> data.get(HrmHmacVerifier.SIGNING_KEY_FIELD))
                    .filter(StringUtils::hasText)
                    .orElse(null);
            if (conventional != null) {
                return conventional;
            }
        }
        return secretStore.getSecret(HrmHmacVerifier.HRM_SECRET_PATH)
                .map(data -> data.get(HrmHmacVerifier.SIGNING_KEY_FIELD))
                .filter(StringUtils::hasText)
                .orElse(null);
    }

    public String rotateHmacKey(String secretPath) {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        String newKey = HexFormat.of().formatHex(bytes);
        secretStore.putSecret(secretPath, Map.of(HrmHmacVerifier.SIGNING_KEY_FIELD, newKey));
        return newKey;
    }

    /**
     * Destroys every Vault secret belonging to a decommissioned tenant (apps, admin-portal, HRM HMAC, custom SMTP).
     */
    public void destroyAllTenantSecrets(
            String tenantSlug,
            String adminPortalVaultPath,
            Collection<String> appVaultPaths
    ) {
        if (appVaultPaths != null) {
            for (String appPath : appVaultPaths) {
                if (StringUtils.hasText(appPath)) {
                    secretStore.destroySecret(appPath);
                }
            }
        }
        if (StringUtils.hasText(adminPortalVaultPath)) {
            secretStore.destroySecret(adminPortalVaultPath);
        }
        if (StringUtils.hasText(tenantSlug)) {
            secretStore.destroySecret(tenantHmacPath(tenantSlug));
            secretStore.destroySecret(tenantSmtpSecretPath(tenantSlug));
        }
    }

    public static String hmacHex(String signingKey, byte[] payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(signingKey.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            byte[] digest = mac.doFinal(payload);
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", e);
        }
    }
}
