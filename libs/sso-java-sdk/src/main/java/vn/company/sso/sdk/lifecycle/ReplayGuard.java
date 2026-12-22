package vn.company.sso.sdk.lifecycle;

import java.time.Instant;

/**
 * Replay protection guard for unique token identifiers ({@code jti}), e.g. RFC 8962 Back-Channel Logout tokens.
 */
public interface ReplayGuard {

    /**
     * Attempts to consume {@code jti} until {@code expiresAt}.
     *
     * @return {@code true} on first observation (or after prior expiry), {@code false} if replayed
     */
    boolean tryConsume(String jti, Instant expiresAt);
}
