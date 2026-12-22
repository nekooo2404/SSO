package vn.company.sso.management.security;

import org.springframework.stereotype.Component;
import vn.company.sso.management.secret.SecretStore;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Component
public class HrmHmacVerifier {

    public static final String HRM_SECRET_PATH = "sso/hrm/hmac";
    public static final String SIGNING_KEY_FIELD = "signing_key";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final SecretStore secretStore;

    public HrmHmacVerifier(SecretStore secretStore) {
        this.secretStore = Objects.requireNonNull(secretStore, "secretStore must not be null");
    }

    public boolean verify(byte[] rawBody, String signatureHeader) {
        if (rawBody == null || signatureHeader == null || signatureHeader.isBlank()) {
            return false;
        }
        String signingKey = secretStore.getSecret(HRM_SECRET_PATH)
                .map(data -> data.get(SIGNING_KEY_FIELD))
                .orElse(null);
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
