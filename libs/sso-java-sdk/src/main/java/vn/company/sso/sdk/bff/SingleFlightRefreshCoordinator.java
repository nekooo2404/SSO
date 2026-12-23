package vn.company.sso.sdk.bff;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.company.sso.sdk.config.SsoSdkProperties;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Coordinates BFF Access Token refreshes with:
 * <ul>
 *     <li>App Idle enforcement (default 30m) driven strictly by {@link RealActivityTracker}</li>
 *     <li>Per-session single-flight {@link CompletableFuture} deduplicating concurrent tabs/requests</li>
 *     <li>Bounded jitter inside the configured pre-expiry refresh window (default 30–60s)</li>
 *     <li>Permanent {@code invalid_grant} session revocation without blind retry</li>
 *     <li>Transient {@code 429}/{@code 5xx}/timeout degradation preserving unexpired access tokens
 *     and tripping a circuit breaker after consecutive failures</li>
 *     <li>Bounded per-session state with immediate eviction of expired/idle-locked tokens and opportunistic TTL pruning</li>
 * </ul>
 */
public class SingleFlightRefreshCoordinator {

    private static final Logger log = LoggerFactory.getLogger(SingleFlightRefreshCoordinator.class);
    private static final int DEFAULT_MAX_CACHED_SESSIONS = 10_000;
    private static final int OPPORTUNISTIC_PRUNE_INTERVAL = 64;
    private static final Duration DEFAULT_REVOKED_RETENTION = Duration.ofHours(24);

    private final SsoSdkProperties properties;
    private final RealActivityTracker activityTracker;
    private final TokenRefresher tokenRefresher;
    private final Consumer<String> onSessionRevoked;
    private final int maxCachedSessions;
    private final Duration revokedRetention;

    private final ConcurrentHashMap<String, CompletableFuture<RefreshOutcome>> inFlightRefreshes =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, JitterEntry> jitterLeadTimeBySession = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, RefreshedEntry> latestRefreshedBySession = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> revokedSessions = new ConcurrentHashMap<>();
    private final AtomicInteger operationCounter = new AtomicInteger();

    private final Object circuitLock = new Object();
    private int consecutiveTransientFailures;
    private Instant circuitOpenUntil;
    private Object activeHalfOpenProbe;

    public SingleFlightRefreshCoordinator(
            SsoSdkProperties properties,
            RealActivityTracker activityTracker,
            TokenRefresher tokenRefresher
    ) {
        this(properties, activityTracker, tokenRefresher, sid -> {}, DEFAULT_MAX_CACHED_SESSIONS);
    }

    public SingleFlightRefreshCoordinator(
            SsoSdkProperties properties,
            RealActivityTracker activityTracker,
            TokenRefresher tokenRefresher,
            Consumer<String> onSessionRevoked
    ) {
        this(properties, activityTracker, tokenRefresher, onSessionRevoked, DEFAULT_MAX_CACHED_SESSIONS);
    }

    public SingleFlightRefreshCoordinator(
            SsoSdkProperties properties,
            RealActivityTracker activityTracker,
            TokenRefresher tokenRefresher,
            Consumer<String> onSessionRevoked,
            int maxCachedSessions
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.activityTracker = Objects.requireNonNull(activityTracker, "activityTracker must not be null");
        this.tokenRefresher = Objects.requireNonNull(tokenRefresher, "tokenRefresher must not be null");
        this.onSessionRevoked = onSessionRevoked != null ? onSessionRevoked : sid -> {};
        if (maxCachedSessions <= 0) {
            throw new IllegalArgumentException("maxCachedSessions must be > 0");
        }
        this.maxCachedSessions = maxCachedSessions;
        this.revokedRetention = properties.getAppIdleTimeout().compareTo(DEFAULT_REVOKED_RETENTION) > 0
                ? properties.getAppIdleTimeout()
                : DEFAULT_REVOKED_RETENTION;
    }

    /**
     * Evaluates session idle state and token freshness, performing at most one single-flight
     * refresh per session when inside the jittered pre-expiry window.
     */
    public RefreshOutcome ensureFreshSession(String sessionId, SsoSessionRecord session, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (sessionId == null || sessionId.isBlank() || session == null) {
            return RefreshOutcome.reauthRequired("Missing BFF session");
        }

        maybeOpportunisticPrune(now);

        // 1. Never blindly retry a session already revoked by permanent invalid_grant
        if (isSessionRevokedAt(sessionId, now)) {
            return RefreshOutcome.reauthRequired("Session was permanently revoked after invalid_grant");
        }

        // 2. Enforce App Idle timeout strictly from real user activity; evict cached tokens & tracker state
        if (isSessionIdleExpired(sessionId, session, now)) {
            evictIdleSessionState(sessionId);
            return RefreshOutcome.idleLocked("Session exceeded App Idle timeout of "
                    + properties.getAppIdleTimeout().toSeconds() + "s");
        }

        // 3. Check if another thread just finished refreshing this exact access token snapshot
        RefreshedEntry recent = getValidRecentRefresh(sessionId, now);
        if (recent != null
                && Objects.equals(recent.previousAccessToken, session.accessToken())
                && !needsRefresh(recent.newSession, sessionId, now)) {
            return RefreshOutcome.refreshed(recent.newSession);
        }

        // 4. Outside pre-expiry window -> keep current access token without calling SSO /token
        if (!needsRefresh(session, sessionId, now)) {
            return RefreshOutcome.useCurrent(session);
        }

        // 5. Missing refresh token -> use current if still valid, else force re-authentication
        if (session.refreshToken() == null || session.refreshToken().isBlank()) {
            if (!session.isAccessTokenExpired(now)) {
                return RefreshOutcome.useCurrent(session);
            }
            return RefreshOutcome.reauthRequired("Access token expired and no refresh token is available");
        }

        // 6. Circuit breaker check before issuing /token request
        if (isCircuitOpen(now)) {
            return handleTransientDegradation(session, now, "Token refresh circuit breaker is open");
        }

        // 7. Per-session single-flight CompletableFuture
        CompletableFuture<RefreshOutcome> created = new CompletableFuture<>();
        CompletableFuture<RefreshOutcome> existing = inFlightRefreshes.putIfAbsent(sessionId, created);
        if (existing != null) {
            return existing.join();
        }

        Object acquiredProbeToken = null;
        try {
            // Re-check after winning leadership in case a previous leader completed right before putIfAbsent
            if (isSessionRevokedAt(sessionId, now)) {
                RefreshOutcome outcome = RefreshOutcome.reauthRequired(
                        "Session was permanently revoked after invalid_grant");
                created.complete(outcome);
                return outcome;
            }
            RefreshedEntry afterLockRecent = getValidRecentRefresh(sessionId, now);
            if (afterLockRecent != null
                    && Objects.equals(afterLockRecent.previousAccessToken, session.accessToken())
                    && !needsRefresh(afterLockRecent.newSession, sessionId, now)) {
                RefreshOutcome outcome = RefreshOutcome.refreshed(afterLockRecent.newSession);
                created.complete(outcome);
                return outcome;
            }

            CircuitPermitResult permitResult = tryAcquireCircuitPermit(now);
            if (permitResult.permit() == CircuitPermit.DENIED) {
                RefreshOutcome degraded = handleTransientDegradation(
                        session, now, "Token refresh circuit breaker is open or half-open probe in flight");
                created.complete(degraded);
                return degraded;
            }
            acquiredProbeToken = permitResult.probeToken();

            RefreshOutcome outcome = executeRefresh(sessionId, session, now);
            created.complete(outcome);
            return outcome;
        } catch (Throwable t) {
            RefreshOutcome fallback = handleTransientFailure(session, now,
                    t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            created.complete(fallback);
            return fallback;
        } finally {
            if (acquiredProbeToken != null) {
                synchronized (circuitLock) {
                    if (activeHalfOpenProbe == acquiredProbeToken) {
                        if (circuitOpenUntil != null && !now.isBefore(circuitOpenUntil)) {
                            circuitOpenUntil = now.plus(properties.getCircuitBreakerOpenDuration());
                        }
                        activeHalfOpenProbe = null;
                    }
                }
            }
            inFlightRefreshes.remove(sessionId, created);
        }
    }

    public boolean isCircuitOpen(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        synchronized (circuitLock) {
            return circuitOpenUntil != null && now.isBefore(circuitOpenUntil);
        }
    }

    public int getConsecutiveTransientFailures() {
        synchronized (circuitLock) {
            return consecutiveTransientFailures;
        }
    }

    public boolean isSessionRevoked(String sessionId) {
        return sessionId != null && revokedSessions.containsKey(sessionId);
    }

    public void clearSessionState(String sessionId) {
        if (sessionId == null) {
            return;
        }
        revokedSessions.remove(sessionId);
        latestRefreshedBySession.remove(sessionId);
        jitterLeadTimeBySession.remove(sessionId);
        activityTracker.removeSession(sessionId);
    }

    /**
     * Prunes expired refreshed token snapshots, stale idle sessions, expired jitter entries,
     * and aged revocation tombstones to bound memory and prevent retaining expired raw tokens.
     */
    public void pruneExpiredState(Instant now) {
        Objects.requireNonNull(now, "now must not be null");

        for (Map.Entry<String, RefreshedEntry> entry : latestRefreshedBySession.entrySet()) {
            RefreshedEntry value = entry.getValue();
            if (value == null || value.newSession().isAccessTokenExpired(now)) {
                latestRefreshedBySession.remove(entry.getKey(), value);
            }
        }

        Duration idleTimeout = properties.getAppIdleTimeout();
        Instant idleCutoff = now.minus(idleTimeout);
        for (Map.Entry<String, JitterEntry> entry : jitterLeadTimeBySession.entrySet()) {
            JitterEntry value = entry.getValue();
            if (value == null || !value.lastSeenAt().isAfter(idleCutoff)) {
                jitterLeadTimeBySession.remove(entry.getKey(), value);
            }
        }

        Instant revokedCutoff = now.minus(revokedRetention);
        for (Map.Entry<String, Instant> entry : revokedSessions.entrySet()) {
            Instant revokedAt = entry.getValue();
            if (revokedAt == null || !revokedAt.isAfter(revokedCutoff)) {
                revokedSessions.remove(entry.getKey(), revokedAt);
            }
        }

        activityTracker.pruneExpired(idleTimeout, now);
        enforceCap(latestRefreshedBySession);
        enforceCap(jitterLeadTimeBySession);
        enforceCap(revokedSessions);
    }

    public int getCachedRefreshedCount() {
        return latestRefreshedBySession.size();
    }

    public int getTrackedJitterCount() {
        return jitterLeadTimeBySession.size();
    }

    public int getRevokedSessionCount() {
        return revokedSessions.size();
    }

    private RefreshOutcome executeRefresh(String sessionId, SsoSessionRecord session, Instant now) {
        try {
            TokenRefreshResult result = tokenRefresher.refresh(sessionId, session.refreshToken());
            if (result == null || result.accessToken() == null || result.accessToken().isBlank()) {
                return handleTransientFailure(session, now, "TokenRefresher returned empty access token");
            }
            resetCircuitBreaker();
            SsoSessionRecord updated = session.withTokens(
                    result.accessToken(),
                    result.accessTokenExpiresAt(),
                    result.refreshToken()
            );
            if (!updated.isAccessTokenExpired(now)) {
                if (latestRefreshedBySession.size() >= maxCachedSessions) {
                    pruneExpiredState(now);
                }
                latestRefreshedBySession.put(sessionId, new RefreshedEntry(session.accessToken(), updated));
            } else {
                latestRefreshedBySession.remove(sessionId);
            }
            return RefreshOutcome.refreshed(updated);
        } catch (TokenRefreshException e) {
            if (e.isPermanent()) {
                log.info("Permanent refresh error ({}) for session {}, revoking local session",
                        e.getErrorCode(), sessionId);
                resetCircuitBreaker();
                revokeLocalSession(sessionId, now);
                return RefreshOutcome.reauthRequired(e.getMessage());
            }
            log.warn("Transient refresh error (HTTP {}, {}) for session {}: {}",
                    e.getHttpStatus(), e.getErrorCode(), sessionId, e.getMessage());
            return handleTransientFailure(session, now, e.getMessage());
        }
    }

    private RefreshedEntry getValidRecentRefresh(String sessionId, Instant now) {
        RefreshedEntry recent = latestRefreshedBySession.get(sessionId);
        if (recent == null) {
            return null;
        }
        if (recent.newSession().isAccessTokenExpired(now)) {
            latestRefreshedBySession.remove(sessionId, recent);
            return null;
        }
        return recent;
    }

    private boolean isSessionRevokedAt(String sessionId, Instant now) {
        Instant revokedAt = revokedSessions.get(sessionId);
        if (revokedAt == null) {
            return false;
        }
        if (!revokedAt.isAfter(now.minus(revokedRetention))) {
            revokedSessions.remove(sessionId, revokedAt);
            return false;
        }
        return true;
    }

    private void evictIdleSessionState(String sessionId) {
        latestRefreshedBySession.remove(sessionId);
        jitterLeadTimeBySession.remove(sessionId);
        activityTracker.removeSession(sessionId);
    }

    private void revokeLocalSession(String sessionId, Instant now) {
        if (revokedSessions.size() >= maxCachedSessions) {
            pruneExpiredState(now);
        }
        revokedSessions.put(sessionId, now);
        latestRefreshedBySession.remove(sessionId);
        jitterLeadTimeBySession.remove(sessionId);
        activityTracker.removeSession(sessionId);
        try {
            onSessionRevoked.accept(sessionId);
        } catch (Exception ex) {
            log.warn("onSessionRevoked callback failed for session {}: {}", sessionId, ex.getMessage());
        }
    }

    private void maybeOpportunisticPrune(Instant now) {
        int count = operationCounter.incrementAndGet();
        if ((count & (OPPORTUNISTIC_PRUNE_INTERVAL - 1)) == 0
                || latestRefreshedBySession.size() > maxCachedSessions
                || jitterLeadTimeBySession.size() > maxCachedSessions
                || revokedSessions.size() > maxCachedSessions) {
            pruneExpiredState(now);
        }
    }

    private <V> void enforceCap(ConcurrentHashMap<String, V> map) {
        int excess = map.size() - maxCachedSessions;
        if (excess <= 0) {
            return;
        }
        for (String key : map.keySet()) {
            if (excess-- <= 0) {
                break;
            }
            map.remove(key);
        }
    }

    private RefreshOutcome handleTransientFailure(SsoSessionRecord session, Instant now, String reason) {
        synchronized (circuitLock) {
            consecutiveTransientFailures++;
            if (consecutiveTransientFailures >= properties.getCircuitBreakerFailureThreshold()) {
                circuitOpenUntil = now.plus(properties.getCircuitBreakerOpenDuration());
                log.warn("Token refresh circuit breaker OPENED until {} after {} consecutive failures",
                        circuitOpenUntil, consecutiveTransientFailures);
            }
        }
        return handleTransientDegradation(session, now, reason);
    }

    private RefreshOutcome handleTransientDegradation(SsoSessionRecord session, Instant now, String reason) {
        if (!session.isAccessTokenExpired(now)) {
            return RefreshOutcome.useCurrent(session);
        }
        return RefreshOutcome.temporarilyUnavailable503(reason);
    }

    private CircuitPermitResult tryAcquireCircuitPermit(Instant now) {
        synchronized (circuitLock) {
            if (circuitOpenUntil == null) {
                return new CircuitPermitResult(CircuitPermit.CLOSED, null);
            }
            if (now.isBefore(circuitOpenUntil)) {
                return new CircuitPermitResult(CircuitPermit.DENIED, null);
            }
            if (activeHalfOpenProbe != null) {
                return new CircuitPermitResult(CircuitPermit.DENIED, null);
            }
            Object probeToken = new Object();
            activeHalfOpenProbe = probeToken;
            return new CircuitPermitResult(CircuitPermit.HALF_OPEN_PROBE, probeToken);
        }
    }

    private void resetCircuitBreaker() {
        synchronized (circuitLock) {
            consecutiveTransientFailures = 0;
            circuitOpenUntil = null;
            activeHalfOpenProbe = null;
        }
    }

    private enum CircuitPermit {
        CLOSED,
        HALF_OPEN_PROBE,
        DENIED
    }

    private record CircuitPermitResult(CircuitPermit permit, Object probeToken) {
    }

    private boolean isSessionIdleExpired(String sessionId, SsoSessionRecord session, Instant now) {
        Duration idleTimeout = properties.getAppIdleTimeout();
        if (activityTracker.getLastActivity(sessionId).isPresent()) {
            return activityTracker.isIdleExpired(sessionId, idleTimeout, now);
        }
        Instant fallbackStart = session.createdAt();
        return fallbackStart != null && !now.isBefore(fallbackStart.plus(idleTimeout));
    }

    private boolean needsRefresh(SsoSessionRecord session, String sessionId, Instant now) {
        if (session.accessTokenExpiresAt() == null) {
            return true;
        }
        JitterEntry entry = jitterLeadTimeBySession.compute(sessionId, (sid, existing) -> {
            Duration leadTime = existing != null ? existing.leadTime() : computeJitteredLeadTime();
            return new JitterEntry(leadTime, now);
        });
        Instant refreshTriggerAt = session.accessTokenExpiresAt().minus(entry.leadTime());
        return !now.isBefore(refreshTriggerAt);
    }

    private Duration computeJitteredLeadTime() {
        long minMillis = properties.getRefreshWindowMin().toMillis();
        long maxMillis = Math.max(minMillis, properties.getRefreshWindowMax().toMillis());
        if (minMillis == maxMillis) {
            return Duration.ofMillis(minMillis);
        }
        long chosen = ThreadLocalRandom.current().nextLong(minMillis, maxMillis + 1);
        return Duration.ofMillis(chosen);
    }

    private record RefreshedEntry(String previousAccessToken, SsoSessionRecord newSession) {
    }

    private record JitterEntry(Duration leadTime, Instant lastSeenAt) {
    }
}
