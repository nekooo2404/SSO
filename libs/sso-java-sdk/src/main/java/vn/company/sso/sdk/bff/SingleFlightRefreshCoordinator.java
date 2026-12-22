package vn.company.sso.sdk.bff;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.company.sso.sdk.config.SsoSdkProperties;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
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
 * </ul>
 */
public class SingleFlightRefreshCoordinator {

    private static final Logger log = LoggerFactory.getLogger(SingleFlightRefreshCoordinator.class);

    private final SsoSdkProperties properties;
    private final RealActivityTracker activityTracker;
    private final TokenRefresher tokenRefresher;
    private final Consumer<String> onSessionRevoked;

    private final ConcurrentHashMap<String, CompletableFuture<RefreshOutcome>> inFlightRefreshes =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Duration> jitterLeadTimeBySession = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, RefreshedEntry> latestRefreshedBySession = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> revokedSessions = new ConcurrentHashMap<>();

    private final Object circuitLock = new Object();
    private int consecutiveTransientFailures;
    private Instant circuitOpenUntil;

    public SingleFlightRefreshCoordinator(
            SsoSdkProperties properties,
            RealActivityTracker activityTracker,
            TokenRefresher tokenRefresher
    ) {
        this(properties, activityTracker, tokenRefresher, sid -> {});
    }

    public SingleFlightRefreshCoordinator(
            SsoSdkProperties properties,
            RealActivityTracker activityTracker,
            TokenRefresher tokenRefresher,
            Consumer<String> onSessionRevoked
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.activityTracker = Objects.requireNonNull(activityTracker, "activityTracker must not be null");
        this.tokenRefresher = Objects.requireNonNull(tokenRefresher, "tokenRefresher must not be null");
        this.onSessionRevoked = onSessionRevoked != null ? onSessionRevoked : sid -> {};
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

        // 1. Never blindly retry a session already revoked by permanent invalid_grant
        if (revokedSessions.containsKey(sessionId)) {
            return RefreshOutcome.reauthRequired("Session was permanently revoked after invalid_grant");
        }

        // 2. Enforce App Idle timeout strictly from real user activity
        if (isSessionIdleExpired(sessionId, session, now)) {
            return RefreshOutcome.idleLocked("Session exceeded App Idle timeout of "
                    + properties.getAppIdleTimeout().toSeconds() + "s");
        }

        // 3. Check if another thread just finished refreshing this exact access token snapshot
        RefreshedEntry recent = latestRefreshedBySession.get(sessionId);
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

        try {
            // Re-check after winning leadership in case a previous leader completed right before putIfAbsent
            if (revokedSessions.containsKey(sessionId)) {
                RefreshOutcome outcome = RefreshOutcome.reauthRequired(
                        "Session was permanently revoked after invalid_grant");
                created.complete(outcome);
                return outcome;
            }
            RefreshedEntry afterLockRecent = latestRefreshedBySession.get(sessionId);
            if (afterLockRecent != null
                    && Objects.equals(afterLockRecent.previousAccessToken, session.accessToken())
                    && !needsRefresh(afterLockRecent.newSession, sessionId, now)) {
                RefreshOutcome outcome = RefreshOutcome.refreshed(afterLockRecent.newSession);
                created.complete(outcome);
                return outcome;
            }

            RefreshOutcome outcome = executeRefresh(sessionId, session, now);
            created.complete(outcome);
            return outcome;
        } catch (Throwable t) {
            RefreshOutcome fallback = handleTransientFailure(session, now,
                    t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            created.complete(fallback);
            return fallback;
        } finally {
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
            latestRefreshedBySession.put(sessionId, new RefreshedEntry(session.accessToken(), updated));
            return RefreshOutcome.refreshed(updated);
        } catch (TokenRefreshException e) {
            if (e.isPermanent()) {
                log.info("Permanent refresh error ({}) for session {}, revoking local session",
                        e.getErrorCode(), sessionId);
                revokeLocalSession(sessionId, now);
                return RefreshOutcome.reauthRequired(e.getMessage());
            }
            log.warn("Transient refresh error (HTTP {}, {}) for session {}: {}",
                    e.getHttpStatus(), e.getErrorCode(), sessionId, e.getMessage());
            return handleTransientFailure(session, now, e.getMessage());
        }
    }

    private void revokeLocalSession(String sessionId, Instant now) {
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

    private void resetCircuitBreaker() {
        synchronized (circuitLock) {
            consecutiveTransientFailures = 0;
            circuitOpenUntil = null;
        }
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
        Duration leadTime = jitterLeadTimeBySession.computeIfAbsent(sessionId, sid -> computeJitteredLeadTime());
        Instant refreshTriggerAt = session.accessTokenExpiresAt().minus(leadTime);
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
}
