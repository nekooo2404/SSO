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
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

@Component
public class HrmHmacVerifier {

    public static final String HRM_SECRET_PATH = "sso/hrm/hmac";
    public static final String SIGNING_KEY_FIELD = "signing_key";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final SecretStore secretStore;
    private final TenantRepository tenantRepository;
    private final TenantHrmConfigRepository tenantHrmConfigRepository;

    @Autowired
    public HrmHmacVerifier(
            SecretStore secretStore,
            TenantRepository tenantRepository,
            TenantHrmConfigRepository tenantHrmConfigRepository
    ) {
        this.secretStore = Objects.requireNonNull(secretStore, "secretStore must not be null");
        this.tenantRepository = tenantRepository;
        this.tenantHrmConfigRepository = tenantHrmConfigRepository;
    }

    public HrmHmacVerifier(SecretStore secretStore) {
        this(secretStore, null, null);
    }

    public static String tenantHmacSecretPath(String tenantSlug) {
        return "sso/tenants/" + tenantSlug.trim() + "/hrm-hmac";
    }

    public boolean verify(byte[] rawBody, String signatureHeader) {
        return verifyForTenant(rawBody, signatureHeader, null);
    }

    public boolean verifyForTenant(byte[] rawBody, String signatureHeader, String tenantSlug) {
        if (rawBody == null || signatureHeader == null || signatureHeader.isBlank()) {
            return false;
        }
        String signingKey = resolveSigningKey(tenantSlug);
        if (signingKey == null || signingKey.isBlank()) {
            return false;
        }

        byte[] expectedMac = computeHmac(signingKey, rawBody);
        String candidate = stripSha256Prefix(signatureHeader.trim());
        if (candidate.isEmpty()) {
            return false;
        }

        String expectedHex = HexFormat.of().formatHex(expectedMac);
        String expectedBase64 = Base64.getEncoder().encodeToString(expectedMac);

        boolean hexMatch = MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                candidate.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)
        );
        boolean base64Match = MessageDigest.isEqual(
                expectedBase64.getBytes(StandardCharsets.UTF_8),
                candidate.getBytes(StandardCharsets.UTF_8)
        );
        return hexMatch || base64Match;
    }

    private String resolveSigningKey(String tenantSlug) {
        if (StringUtils.hasText(tenantSlug)) {
            String trimmedSlug = tenantSlug.trim();
            // 1. Check explicit per-tenant config path if present in DB
            if (tenantRepository != null && tenantHrmConfigRepository != null) {
                Optional<String> configuredPath = tenantRepository.findBySlug(trimmedSlug)
                        .flatMap(t -> tenantHrmConfigRepository.findByTenantId(t.getId()))
                        .map(TenantHrmConfigEntity::getHmacSecretPath)
                        .filter(StringUtils::hasText);
                if (configuredPath.isPresent()) {
                    String path = configuredPath.get().trim();
                    Optional<String> perTenantKey = readKey(path);
                    if (perTenantKey.isPresent()) {
                        return perTenantKey.get();
                    }
                    // If a non-global tenant-specific secret path was explicitly configured, do NOT downgrade to global key
                    if (!HRM_SECRET_PATH.equals(path)) {
                        return null;
                    }
                }
            }
            // 2. Check convention path sso/tenants/{slug}/hrm-hmac (strictly isolated if present)
            if (trimmedSlug.matches("^[a-z0-9][a-z0-9-]{1,62}$")) {
                Optional<String> conventionKey = readKey(tenantHmacSecretPath(trimmedSlug));
                if (conventionKey.isPresent()) {
                    return conventionKey.get();
                }
            }
        }
        // 3. Fallback to legacy global HRM HMAC key
        return readKey(HRM_SECRET_PATH).orElse(null);
    }

    private Optional<String> readKey(String secretPath) {
        return secretStore.getSecret(secretPath)
                .map(data -> data.get(SIGNING_KEY_FIELD))
                .filter(StringUtils::hasText);
    }

    private byte[] computeHmac(String signingKey, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(signingKey.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return mac.doFinal(rawBody);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", e);
        }
    }

    private String stripSha256Prefix(String value) {
        if (value.length() > 7 && value.regionMatches(true, 0, "sha256=", 0, 7)) {
            return value.substring(7).trim();
        }
        return value;
    }
}
