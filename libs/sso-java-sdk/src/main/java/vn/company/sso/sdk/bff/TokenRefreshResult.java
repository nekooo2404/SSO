package vn.company.sso.sdk.bff;

import java.time.Instant;
import java.util.Objects;

/**
 * Result of a successful OAuth2 {@code grant_type=refresh_token} call to SSO {@code /token}.
 */
public record TokenRefreshResult(
        String accessToken,
        Instant accessTokenExpiresAt,
        String refreshToken
) {
    public TokenRefreshResult {
        Objects.requireNonNull(accessTokenExpiresAt, "accessTokenExpiresAt must not be null");
    }
}
