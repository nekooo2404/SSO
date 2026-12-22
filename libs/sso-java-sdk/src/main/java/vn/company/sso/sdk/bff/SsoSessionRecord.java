package vn.company.sso.sdk.bff;

import java.time.Instant;
import java.util.Objects;

/**
 * Server-side BFF OIDC session record holding tokens outside the browser.
 */
public record SsoSessionRecord(
        String sessionId,
        String subject,
        String accessToken,
        Instant accessTokenExpiresAt,
        String refreshToken,
        Instant createdAt
) {

    public boolean isAccessTokenExpired(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return accessTokenExpiresAt == null || !now.isBefore(accessTokenExpiresAt);
    }

    public SsoSessionRecord withTokens(
            String newAccessToken,
            Instant newAccessTokenExpiresAt,
            String newRefreshToken
    ) {
        String effectiveRefreshToken = (newRefreshToken != null && !newRefreshToken.isBlank())
                ? newRefreshToken
                : this.refreshToken;
        return new SsoSessionRecord(
                this.sessionId,
                this.subject,
                newAccessToken,
                newAccessTokenExpiresAt,
                effectiveRefreshToken,
                this.createdAt
        );
    }
}
