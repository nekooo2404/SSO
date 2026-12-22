package vn.company.sso.sdk.jwt;

import java.time.Instant;
import java.util.List;

/**
 * Immutable identity claims extracted from an offline-verified Access Token.
 * Downstream authorization MUST key local users by (issuer, subject) rather than mutable email.
 */
public record VerifiedPrincipal(
        String issuer,
        String subject,
        String sessionId,
        List<String> audiences,
        Instant issuedAt,
        Instant expiresAt,
        String jti,
        Instant authTime
) {
    public VerifiedPrincipal {
        audiences = audiences == null ? List.of() : List.copyOf(audiences);
    }
}
