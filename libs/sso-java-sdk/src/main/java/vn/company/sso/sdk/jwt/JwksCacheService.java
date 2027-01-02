package vn.company.sso.sdk.jwt;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.company.sso.sdk.config.SsoSdkProperties;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe JWKS cache with:
 * <ul>
 *     <li>Strict trusted-issuer allowlist enforcement (never trusts JWT jku/x5u headers)</li>
 *     <li>Per-issuer single-flight JWKS refresh via {@link CompletableFuture}</li>
 *     <li>Forced-refresh cooldown and negative caching for unknown {@code kid} values</li>
 *     <li>Bounded {@code staleWindow} fallback during JWKS outage, failing closed with HTTP 503 otherwise</li>
 * </ul>
 */
public class JwksCacheService {

    private static final Logger log = LoggerFactory.getLogger(JwksCacheService.class);
    public static final int MAX_NEGATIVE_CACHE_ENTRIES = 1_000;

    private final SsoSdkProperties properties;
    private final JwksProvider jwksProvider;
    private final Clock clock;
    private final ConcurrentHashMap<String, IssuerCacheState> statesByIssuer = new ConcurrentHashMap<>();

    public JwksCacheService(SsoSdkProperties properties, JwksProvider jwksProvider) {
        this(properties, jwksProvider, Clock.systemUTC());
    }

    public JwksCacheService(SsoSdkProperties properties, JwksProvider jwksProvider, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.jwksProvider = Objects.requireNonNull(jwksProvider, "jwksProvider must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Resolves a signature verification key for {@code (issuer, kid)}.
     *
     * @throws JwtValidationException with HTTP 401 for untrusted issuer, missing kid, or unknown kid
     *                                after a valid JWKS refresh; HTTP 503 when JWKS is unavailable and
     *                                no valid key exists within {@code staleWindow}.
     */
    public JWK resolveKey(String issuer, String kid) {
        if (issuer == null || issuer.isBlank() || !properties.getTrustedIssuers().contains(issuer)) {
            throw new JwtValidationException(401, "UNTRUSTED_ISSUER",
                    "JWT issuer is not in the configured trusted allowlist");
        }
        if (kid == null || kid.isBlank()) {
            throw new JwtValidationException(401, "MISSING_KID", "JWT header is missing required kid");
        }

        Instant now = clock.instant();
        IssuerCacheState state = statesByIssuer.computeIfAbsent(issuer, k -> new IssuerCacheState());

        // Fast path: check fresh cache or negative cache / cooldown without triggering network I/O
        CachedSnapshot snapshot = state.snapshot;
        if (snapshot != null && now.isBefore(snapshot.expiresAt)) {
            JWK cached = snapshot.keysByKid.get(kid);
            if (cached != null) {
                return cached;
            }
            if (state.isNegativelyCached(kid, now)) {
                throw new JwtValidationException(401, "UNKNOWN_KID",
                        "Unknown signing key id (negative cached): " + kid);
            }
            if (state.isForcedRefreshOnCooldown(now, properties.getJwksForceRefreshCooldown())) {
                if (state.lastRefreshFailed) {
                    throw new JwtValidationException(503, "JWKS_UNAVAILABLE",
                            "JWKS endpoint unavailable and key id is not cached: " + kid);
                }
                throw new JwtValidationException(401, "UNKNOWN_KID",
                        "Unknown signing key id (refresh cooldown active): " + kid);
            }
            return refreshAndResolve(issuer, kid, state, true);
        }

        // Cache is absent or TTL expired (including cold-start outages)
        if (state.lastRefreshFailed
                && state.isFailedRefreshOnCooldown(now, properties.getJwksForceRefreshCooldown())) {
            return resolveFromStaleOrFail503(snapshot, kid, now, "JWKS outage cooldown active");
        }

        return refreshAndResolve(issuer, kid, state, false);
    }

    public void clearCache() {
        statesByIssuer.clear();
    }

    public int getNegativeCacheSize(String issuer) {
        if (issuer == null || issuer.isBlank()) {
            return 0;
        }
        IssuerCacheState state = statesByIssuer.get(issuer);
        return state == null ? 0 : state.negativeCache.size();
    }

    private JWK refreshAndResolve(String issuer, String kid, IssuerCacheState state, boolean forcedByUnknownKid) {
        CompletableFuture<FetchOutcome> futureToAwait;
        boolean leader = false;

        synchronized (state.lock) {
            Instant now = clock.instant();
            // Double-check after acquiring lock: another thread may have just finished refreshing!
            CachedSnapshot current = state.snapshot;
            if (current != null && now.isBefore(current.expiresAt)) {
                JWK cached = current.keysByKid.get(kid);
                if (cached != null) {
                    return cached;
                }
                if (forcedByUnknownKid) {
                    if (state.isNegativelyCached(kid, now)) {
                        throw new JwtValidationException(401, "UNKNOWN_KID",
                                "Unknown signing key id (negative cached): " + kid);
                    }
                    if (state.isForcedRefreshOnCooldown(now, properties.getJwksForceRefreshCooldown())) {
                        if (state.lastRefreshFailed) {
                            throw new JwtValidationException(503, "JWKS_UNAVAILABLE",
                                    "JWKS endpoint unavailable and key id is not cached: " + kid);
                        }
                        throw new JwtValidationException(401, "UNKNOWN_KID",
                                "Unknown signing key id (refresh cooldown active): " + kid);
                    }
                }
            } else if (state.lastRefreshFailed
                    && state.isFailedRefreshOnCooldown(now, properties.getJwksForceRefreshCooldown())) {
                return resolveFromStaleOrFail503(current, kid, now, "JWKS outage cooldown active");
            }

            if (state.inFlight != null) {
                futureToAwait = state.inFlight;
            } else {
                futureToAwait = new CompletableFuture<>();
                state.inFlight = futureToAwait;
                leader = true;
            }
        }

        if (leader) {
            executeSingleFlightFetch(issuer, state, futureToAwait, forcedByUnknownKid);
        }

        FetchOutcome outcome;
        try {
            long awaitMs = Math.max(2000L, properties.getJwksHttpTimeout().toMillis() + 1500L);
            outcome = futureToAwait.get(awaitMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException ex) {
            return resolveFromStaleOrFail503(state.snapshot, kid, clock.instant(), "JWKS single-flight wait timed out");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return resolveFromStaleOrFail503(state.snapshot, kid, clock.instant(), "JWKS wait interrupted");
        } catch (java.util.concurrent.ExecutionException ex) {
            return resolveFromStaleOrFail503(state.snapshot, kid, clock.instant(),
                    ex.getCause() != null ? ex.getCause().getMessage() : "JWKS fetch execution error");
        }
        Instant afterFetch = clock.instant();

        if (outcome.success) {
            JWK resolved = outcome.snapshot.keysByKid.get(kid);
            if (resolved != null) {
                return resolved;
            }
            state.recordNegativeCache(kid, afterFetch.plus(properties.getJwksNegativeCacheTtl()), afterFetch);
            throw new JwtValidationException(401, "UNKNOWN_KID",
                    "Signing key id not found in issuer JWKS: " + kid);
        }

        // Fetch failed (JWKS outage) -> serve cached key only if within staleWindow; otherwise fail closed 503
        return resolveFromStaleOrFail503(state.snapshot, kid, afterFetch, outcome.errorMessage);
    }

    private void executeSingleFlightFetch(
            String issuer,
            IssuerCacheState state,
            CompletableFuture<FetchOutcome> future,
            boolean forcedByUnknownKid
    ) {
        FetchOutcome outcome = null;
        try {
            JWKSet jwkSet = jwksProvider.fetchJwks(issuer);
            if (jwkSet == null) {
                throw new IOException("JwksProvider returned null JWKSet for issuer " + issuer);
            }
            Instant fetchedAt = clock.instant();
            Map<String, JWK> indexed = indexSigningKeys(jwkSet);
            Instant expiresAt = fetchedAt.plus(properties.getJwksCacheTtl());
            Instant staleUntil = expiresAt.plus(properties.getJwksStaleWindow());
            CachedSnapshot newSnapshot = new CachedSnapshot(indexed, fetchedAt, expiresAt, staleUntil);

            synchronized (state.lock) {
                state.snapshot = newSnapshot;
                state.lastRefreshFailed = false;
                state.lastFailedRefreshAt = null;
                if (forcedByUnknownKid) {
                    state.lastForcedRefreshAt = fetchedAt;
                }
                state.removeFromNegativeCache(indexed.keySet());
                state.inFlight = null;
            }
            outcome = FetchOutcome.success(newSnapshot);
        } catch (Throwable t) {
            Instant failedAt = clock.instant();
            String message = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            log.warn("Failed to fetch JWKS for issuer {}: {}", issuer, message);
            synchronized (state.lock) {
                state.lastRefreshFailed = true;
                state.lastFailedRefreshAt = failedAt;
                if (forcedByUnknownKid) {
                    state.lastForcedRefreshAt = failedAt;
                }
                state.inFlight = null;
            }
            outcome = FetchOutcome.failure(message);
            if (t instanceof Error err) {
                throw err;
            }
        } finally {
            synchronized (state.lock) {
                if (state.inFlight == future) {
                    state.inFlight = null;
                }
            }
            if (!future.isDone()) {
                future.complete(outcome != null ? outcome : FetchOutcome.failure("Unexpected JWKS fetch failure"));
            }
        }
    }

    private JWK resolveFromStaleOrFail503(CachedSnapshot snapshot, String kid, Instant now, String reason) {
        if (snapshot != null && !now.isAfter(snapshot.staleUntil)) {
            JWK staleKey = snapshot.keysByKid.get(kid);
            if (staleKey != null) {
                return staleKey;
            }
        }
        throw new JwtValidationException(503, "JWKS_UNAVAILABLE",
                "JWKS endpoint unavailable and no valid cached key within stale window for kid "
                        + kid + ": " + reason);
    }

    private static Map<String, JWK> indexSigningKeys(JWKSet jwkSet) {
        Map<String, JWK> keys = new HashMap<>();
        for (JWK jwk : jwkSet.getKeys()) {
            String kid = jwk.getKeyID();
            if (kid == null || kid.isBlank()) {
                continue;
            }
            KeyUse use = jwk.getKeyUse();
            if (use != null && !KeyUse.SIGNATURE.equals(use)) {
                continue;
            }
            JWK publicJwk = jwk.toPublicJWK();
            keys.put(kid, publicJwk != null ? publicJwk : jwk);
        }
        return Collections.unmodifiableMap(keys);
    }

    private static final class CachedSnapshot {
        private final Map<String, JWK> keysByKid;
        private final Instant fetchedAt;
        private final Instant expiresAt;
        private final Instant staleUntil;

        private CachedSnapshot(Map<String, JWK> keysByKid, Instant fetchedAt, Instant expiresAt, Instant staleUntil) {
            this.keysByKid = keysByKid;
            this.fetchedAt = fetchedAt;
            this.expiresAt = expiresAt;
            this.staleUntil = staleUntil;
        }
    }

    private static final class FetchOutcome {
        private final boolean success;
        private final CachedSnapshot snapshot;
        private final String errorMessage;

        private FetchOutcome(boolean success, CachedSnapshot snapshot, String errorMessage) {
            this.success = success;
            this.snapshot = snapshot;
            this.errorMessage = errorMessage;
        }

        private static FetchOutcome success(CachedSnapshot snapshot) {
            return new FetchOutcome(true, snapshot, null);
        }

        private static FetchOutcome failure(String errorMessage) {
            return new FetchOutcome(false, null, errorMessage);
        }
    }

    private static final class IssuerCacheState {
        private final Object lock = new Object();
        private final Object negativeCacheLock = new Object();
        private volatile CachedSnapshot snapshot;
        private volatile Instant lastForcedRefreshAt;
        private volatile Instant lastFailedRefreshAt;
        private volatile boolean lastRefreshFailed;
        private CompletableFuture<FetchOutcome> inFlight;
        private final ConcurrentHashMap<String, Instant> negativeCache = new ConcurrentHashMap<>();

        private boolean isNegativelyCached(String kid, Instant now) {
            Instant expiresAt = negativeCache.get(kid);
            if (expiresAt == null) {
                return false;
            }
            if (now.isBefore(expiresAt)) {
                return true;
            }
            negativeCache.remove(kid, expiresAt);
            return false;
        }

        private void recordNegativeCache(String kid, Instant expiresAt, Instant now) {
            synchronized (negativeCacheLock) {
                if (negativeCache.containsKey(kid)) {
                    negativeCache.put(kid, expiresAt);
                    return;
                }
                if (negativeCache.size() >= MAX_NEGATIVE_CACHE_ENTRIES) {
                    // Prune expired entries first
                    for (Map.Entry<String, Instant> entry : negativeCache.entrySet()) {
                        Instant exp = entry.getValue();
                        if (exp == null || !now.isBefore(exp)) {
                            negativeCache.remove(entry.getKey(), exp);
                        }
                    }
                    // If still at capacity, evict the entry with the earliest expiry
                    while (negativeCache.size() >= MAX_NEGATIVE_CACHE_ENTRIES) {
                        String oldestKey = null;
                        Instant oldestExpiry = null;
                        for (Map.Entry<String, Instant> entry : negativeCache.entrySet()) {
                            Instant exp = entry.getValue();
                            if (exp == null) {
                                oldestKey = entry.getKey();
                                oldestExpiry = null;
                                break;
                            }
                            if (oldestExpiry == null || exp.isBefore(oldestExpiry)) {
                                oldestExpiry = exp;
                                oldestKey = entry.getKey();
                            }
                        }
                        if (oldestKey == null) {
                            break;
                        }
                        if (oldestExpiry == null) {
                            negativeCache.remove(oldestKey);
                        } else {
                            negativeCache.remove(oldestKey, oldestExpiry);
                        }
                    }
                }
                negativeCache.put(kid, expiresAt);
            }
        }

        private void removeFromNegativeCache(Set<String> presentKids) {
            if (presentKids.isEmpty() || negativeCache.isEmpty()) {
                return;
            }
            synchronized (negativeCacheLock) {
                for (String presentKid : presentKids) {
                    negativeCache.remove(presentKid);
                }
            }
        }

        private boolean isForcedRefreshOnCooldown(Instant now, java.time.Duration cooldown) {
            Instant last = lastForcedRefreshAt;
            return last != null && !cooldown.isZero() && now.isBefore(last.plus(cooldown));
        }

        private boolean isFailedRefreshOnCooldown(Instant now, java.time.Duration cooldown) {
            Instant last = lastFailedRefreshAt;
            return last != null && !cooldown.isZero() && now.isBefore(last.plus(cooldown));
        }
    }
}
