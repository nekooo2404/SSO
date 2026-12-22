package vn.company.sso.sdk.lifecycle;

import java.time.Instant;

/**
 * Verified claims extracted from an RFC 8962 OpenID Connect Back-Channel Logout Token.
 */
public record BackchannelLogoutClaims(
        String issuer,
        String subject,
        String sessionId,
        String jti,
        Instant issuedAt
) {
}
