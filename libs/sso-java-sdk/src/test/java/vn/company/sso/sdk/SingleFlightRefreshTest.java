package vn.company.sso.sdk;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.company.sso.sdk.bff.RealActivityTracker;
import vn.company.sso.sdk.bff.RefreshOutcome;
import vn.company.sso.sdk.bff.SingleFlightRefreshCoordinator;
import vn.company.sso.sdk.bff.SsoSessionRecord;
import vn.company.sso.sdk.bff.TokenRefreshException;
import vn.company.sso.sdk.bff.TokenRefreshResult;
import vn.company.sso.sdk.bff.TokenRefresher;
import vn.company.sso.sdk.config.SsoSdkProperties;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SingleFlightRefreshTest {

    private SsoSdkProperties properties;
    private RealActivityTracker activityTracker;
    private Instant baseTime;

    @BeforeEach
    void setUp() {
        baseTime = Instant.parse("2026-12-22T09:00:00Z");
        properties = new SsoSdkProperties();
        properties.setAppIdleTimeout(Duration.ofMinutes(30));
        properties.setRefreshWindowMin(Duration.ofSeconds(30));
        properties.setRefreshWindowMax(Duration.ofSeconds(60));
        properties.setCircuitBreakerFailureThreshold(3);
        properties.setCircuitBreakerOpenDuration(Duration.ofSeconds(30));
        activityTracker = new RealActivityTracker();
    }

    @Test
    void freshSessionOutsidePreExpiryWindowReturnsUseCurrentWithoutRefreshing() {
        AtomicInteger refreshCalls = new AtomicInteger();
        TokenRefresher refresher = (sid, rt) -> {
            refreshCalls.incrementAndGet();
            return new TokenRefreshResult("new-at", baseTime.plusSeconds(600), "new-rt");
        };
        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        activityTracker.recordActivity("sess-fresh", false, baseTime);
        SsoSessionRecord session = new SsoSessionRecord(
                "sess-fresh", "sub-1", "at-1", baseTime.plusSeconds(180), "rt-1", baseTime);

        RefreshOutcome outcome = coordinator.ensureFreshSession("sess-fresh", session, baseTime);
        assertEquals(RefreshOutcome.Status.USE_CURRENT, outcome.status());
        assertEquals("at-1", outcome.session().accessToken());
        assertEquals(0, refreshCalls.get());
    }

    @Test
    void tenConcurrentThreadsInPreExpiryWindowInvokeTokenRefresherExactlyOnce() throws Exception {
        AtomicInteger refreshCalls = new AtomicInteger();
        TokenRefresher refresher = (sid, rt) -> {
            refreshCalls.incrementAndGet();
            try {
                Thread.sleep(60);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new TokenRefreshResult("at-refreshed", baseTime.plusSeconds(300), "rt-refreshed");
        };

        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        String sessionId = "sess-concurrent";
        activityTracker.recordActivity(sessionId, false, baseTime);
        // Expires in 20s -> guaranteed inside [30s, 60s] pre-expiry refresh window
        SsoSessionRecord expiringSession = new SsoSessionRecord(
                sessionId, "sub-1", "at-old", baseTime.plusSeconds(20), "rt-old", baseTime.minusSeconds(280));

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<RefreshOutcome>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return coordinator.ensureFreshSession(sessionId, expiringSession, baseTime);
            });
        }

        List<Future<RefreshOutcome>> futures = new ArrayList<>();
        for (Callable<RefreshOutcome> task : tasks) {
            futures.add(pool.submit(task));
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        for (Future<RefreshOutcome> future : futures) {
            RefreshOutcome outcome = future.get(10, TimeUnit.SECONDS);
            assertEquals(RefreshOutcome.Status.REFRESHED, outcome.status());
            assertNotNull(outcome.session());
            assertEquals("at-refreshed", outcome.session().accessToken());
            assertEquals("rt-refreshed", outcome.session().refreshToken());
        }
        pool.shutdownNow();

        assertEquals(1, refreshCalls.get(), "10 concurrent threads must issue exactly 1 refresh call");
    }

    @Test
    void backgroundPollingDoesNotExtendAppIdleTimeoutAndLocksAfter30Minutes() {
        AtomicInteger refreshCalls = new AtomicInteger();
        TokenRefresher refresher = (sid, rt) -> {
            refreshCalls.incrementAndGet();
            return new TokenRefreshResult("at-new", baseTime.plus(Duration.ofMinutes(35)), "rt-new");
        };
        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        String sessionId = "sess-idle";
        // Real user activity at t=0
        activityTracker.recordActivity(sessionId, false, baseTime);
        // Background polling at t=10m, 20m, 29m must NOT extend lastActivity
        activityTracker.recordActivity(sessionId, true, baseTime.plus(Duration.ofMinutes(10)));
        activityTracker.recordActivity(sessionId, true, baseTime.plus(Duration.ofMinutes(20)));
        activityTracker.recordActivity(sessionId, true, baseTime.plus(Duration.ofMinutes(29)));

        assertFalse(activityTracker.isIdleExpired(sessionId, Duration.ofMinutes(30), baseTime.plus(Duration.ofMinutes(29))));
        assertTrue(activityTracker.isIdleExpired(sessionId, Duration.ofMinutes(30), baseTime.plus(Duration.ofMinutes(30)).plusSeconds(1)));

        Instant afterIdle = baseTime.plus(Duration.ofMinutes(30)).plusSeconds(1);
        SsoSessionRecord session = new SsoSessionRecord(
                sessionId, "sub-1", "at-1", afterIdle.plusSeconds(15), "rt-1", baseTime);

        RefreshOutcome outcome = coordinator.ensureFreshSession(sessionId, session, afterIdle);
        assertEquals(RefreshOutcome.Status.IDLE_LOCKED, outcome.status());
        assertEquals(0, refreshCalls.get(), "Idle-locked session must never refresh in background");

        // Verify real user activity DOES extend idle timeout
        String activeSessionId = "sess-active";
        activityTracker.recordActivity(activeSessionId, false, baseTime);
        activityTracker.recordActivity(activeSessionId, false, baseTime.plus(Duration.ofMinutes(20)));
        assertFalse(activityTracker.isIdleExpired(activeSessionId, Duration.ofMinutes(30), baseTime.plus(Duration.ofMinutes(45))));
    }

    @Test
    void permanentInvalidGrantRevokesSessionAndReturnsReauthRequiredWithoutBlindRetry() {
        AtomicInteger refreshCalls = new AtomicInteger();
        List<String> revokedCallbacks = new ArrayList<>();
        TokenRefresher refresher = (sid, rt) -> {
            refreshCalls.incrementAndGet();
            throw TokenRefreshException.invalidGrant("Refresh token expired or revoked");
        };
        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher, revokedCallbacks::add);

        String sessionId = "sess-revoked";
        activityTracker.recordActivity(sessionId, false, baseTime);
        SsoSessionRecord session = new SsoSessionRecord(
                sessionId, "sub-1", "at-old", baseTime.plusSeconds(15), "rt-dead", baseTime.minus(Duration.ofMinutes(5)));

        RefreshOutcome first = coordinator.ensureFreshSession(sessionId, session, baseTime);
        assertEquals(RefreshOutcome.Status.REAUTH_REQUIRED, first.status());
        assertEquals(1, refreshCalls.get());
        assertTrue(coordinator.isSessionRevoked(sessionId));
        assertEquals(List.of(sessionId), revokedCallbacks);

        // Second attempt must NOT blindly retry TokenRefresher
        RefreshOutcome second = coordinator.ensureFreshSession(sessionId, session, baseTime.plusSeconds(2));
        assertEquals(RefreshOutcome.Status.REAUTH_REQUIRED, second.status());
        assertEquals(1, refreshCalls.get(), "Permanent invalid_grant must not blindly retry");
    }

    @Test
    void transient503PreservesUnexpiredTokenFails503WhenExpiredAndOpensCircuitBreaker() {
        AtomicInteger refreshCalls = new AtomicInteger();
        AtomicBoolean healthy = new AtomicBoolean(false);
        TokenRefresher refresher = (sid, rt) -> {
            int attempt = refreshCalls.incrementAndGet();
            if (!healthy.get()) {
                int status = attempt == 3 ? 429 : 503;
                throw TokenRefreshException.transientError(status, "temporarily_unavailable", "SSO overloaded");
            }
            return new TokenRefreshResult("at-recovered", baseTime.plusSeconds(600), "rt-recovered");
        };
        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        String sid = "sess-transient";
        activityTracker.recordActivity(sid, false, baseTime);

        // Failure 1: unexpired access token -> preserves old token (USE_CURRENT)
        SsoSessionRecord unexpired = new SsoSessionRecord(
                sid, "sub-1", "at-still-valid", baseTime.plusSeconds(20), "rt-1", baseTime.minus(Duration.ofMinutes(4)));
        RefreshOutcome out1 = coordinator.ensureFreshSession(sid, unexpired, baseTime);
        assertEquals(RefreshOutcome.Status.USE_CURRENT, out1.status());
        assertEquals("at-still-valid", out1.session().accessToken());
        assertEquals(1, refreshCalls.get());

        // Failure 2: expired access token -> returns TEMPORARILY_UNAVAILABLE_503
        SsoSessionRecord expired = new SsoSessionRecord(
                sid, "sub-1", "at-expired", baseTime.minusSeconds(5), "rt-1", baseTime.minus(Duration.ofMinutes(5)));
        RefreshOutcome out2 = coordinator.ensureFreshSession(sid, expired, baseTime);
        assertEquals(RefreshOutcome.Status.TEMPORARILY_UNAVAILABLE_503, out2.status());
        assertEquals(2, refreshCalls.get());

        // Failure 3: reaches threshold (3) -> opens circuit breaker
        RefreshOutcome out3 = coordinator.ensureFreshSession(sid, expired, baseTime);
        assertEquals(RefreshOutcome.Status.TEMPORARILY_UNAVAILABLE_503, out3.status());
        assertEquals(3, refreshCalls.get());
        assertTrue(coordinator.isCircuitOpen(baseTime.plusSeconds(1)));

        // While circuit is OPEN: zero calls to TokenRefresher; unexpired -> USE_CURRENT, expired -> 503
        Instant duringOpen = baseTime.plusSeconds(5);
        RefreshOutcome out4 = coordinator.ensureFreshSession(sid, unexpired, duringOpen);
        assertEquals(RefreshOutcome.Status.USE_CURRENT, out4.status());
        assertEquals(3, refreshCalls.get());

        RefreshOutcome out5 = coordinator.ensureFreshSession(sid, expired, duringOpen);
        assertEquals(RefreshOutcome.Status.TEMPORARILY_UNAVAILABLE_503, out5.status());
        assertEquals(3, refreshCalls.get());

        // After open duration (30s) and SSO recovers -> half-open probe succeeds and closes circuit
        healthy.set(true);
        Instant afterOpen = baseTime.plusSeconds(31);
        activityTracker.recordActivity(sid, false, afterOpen);
        RefreshOutcome out6 = coordinator.ensureFreshSession(sid, expired, afterOpen);
        assertEquals(RefreshOutcome.Status.REFRESHED, out6.status());
        assertEquals("at-recovered", out6.session().accessToken());
        assertEquals(4, refreshCalls.get());
        assertFalse(coordinator.isCircuitOpen(afterOpen));
    }

    @Test
    void expiredAndIdleLockedSessionsAreEvictedFromRefreshCacheAndActivityTracker() {
        AtomicInteger refreshCalls = new AtomicInteger();
        TokenRefresher refresher = (sid, rt) -> {
            int n = refreshCalls.incrementAndGet();
            return new TokenRefreshResult("at-new-" + n, baseTime.plusSeconds(120), "rt-new-" + n);
        };
        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        // 1. Idle-locked session immediately evicts cached refreshed tokens, jitter entry, and activity tracker entry
        String idleSid = "sess-idle-evict";
        activityTracker.recordActivity(idleSid, false, baseTime);
        SsoSessionRecord expiring = new SsoSessionRecord(
                idleSid, "sub-1", "at-old", baseTime.plusSeconds(15), "rt-old", baseTime);
        RefreshOutcome refreshed = coordinator.ensureFreshSession(idleSid, expiring, baseTime);
        assertEquals(RefreshOutcome.Status.REFRESHED, refreshed.status());
        assertEquals(1, coordinator.getCachedRefreshedCount());
        assertEquals(1, activityTracker.trackedSessionCount());

        Instant afterIdle = baseTime.plus(Duration.ofMinutes(31));
        RefreshOutcome locked = coordinator.ensureFreshSession(idleSid, refreshed.session(), afterIdle);
        assertEquals(RefreshOutcome.Status.IDLE_LOCKED, locked.status());
        assertEquals(0, coordinator.getCachedRefreshedCount(), "Idle-locked session must evict cached tokens");
        assertEquals(0, coordinator.getTrackedJitterCount(), "Idle-locked session must evict jitter entry");
        assertEquals(0, activityTracker.trackedSessionCount(), "Idle-locked session must evict tracker entry");

        // 2. Expired refreshed token snapshots and abandoned idle sessions are pruned cleanly
        String expSid = "sess-exp-evict";
        activityTracker.recordActivity(expSid, false, baseTime);
        SsoSessionRecord expSession = new SsoSessionRecord(
                expSid, "sub-2", "at-old-2", baseTime.plusSeconds(10), "rt-old-2", baseTime);
        RefreshOutcome refreshed2 = coordinator.ensureFreshSession(expSid, expSession, baseTime);
        assertEquals(RefreshOutcome.Status.REFRESHED, refreshed2.status());
        assertEquals(1, coordinator.getCachedRefreshedCount());

        // Advance past refreshed access token expiry (120s) while still within 30m idle
        coordinator.pruneExpiredState(baseTime.plusSeconds(121));
        assertEquals(0, coordinator.getCachedRefreshedCount(), "Expired raw access/refresh tokens must be pruned");
        assertEquals(1, activityTracker.trackedSessionCount(), "Active session within idle window stays tracked");

        // Advance past 30m idle -> tracker and jitter entries pruned as well
        coordinator.pruneExpiredState(baseTime.plus(Duration.ofMinutes(31)));
        assertEquals(0, activityTracker.trackedSessionCount());
        assertEquals(0, coordinator.getTrackedJitterCount());
    }

    @Test
    void halfOpenCircuitBreakerPermitsOnlyOneConcurrentProbe() throws Exception {
        AtomicInteger refreshCalls = new AtomicInteger();
        AtomicBoolean failRefresh = new AtomicBoolean(true);
        CountDownLatch probeEntered = new CountDownLatch(1);
        CountDownLatch releaseProbe = new CountDownLatch(1);
        AtomicBoolean holdNextCall = new AtomicBoolean(false);

        TokenRefresher refresher = (sid, rt) -> {
            refreshCalls.incrementAndGet();
            if (holdNextCall.get()) {
                probeEntered.countDown();
                try {
                    releaseProbe.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failRefresh.get()) {
                throw TokenRefreshException.transientError(503, "temporarily_unavailable", "SSO down");
            }
            return new TokenRefreshResult("at-recovered-" + sid, baseTime.plusSeconds(600), "rt-recovered-" + sid);
        };
        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        // Trip circuit breaker with 3 consecutive failures
        for (int i = 0; i < 3; i++) {
            String tripSid = "sess-trip-" + i;
            activityTracker.recordActivity(tripSid, false, baseTime);
            SsoSessionRecord expired = new SsoSessionRecord(
                    tripSid, "sub-trip-" + i, "at-exp", baseTime.minusSeconds(5), "rt-" + i, baseTime.minusSeconds(300));
            RefreshOutcome out = coordinator.ensureFreshSession(tripSid, expired, baseTime);
            assertEquals(RefreshOutcome.Status.TEMPORARILY_UNAVAILABLE_503, out.status());
        }
        assertTrue(coordinator.isCircuitOpen(baseTime.plusSeconds(1)));
        assertEquals(3, refreshCalls.get());

        // Advance past circuitOpenUntil (30s) -> half-open state; launch 10 concurrent distinct sessions
        Instant halfOpenTime = baseTime.plusSeconds(31);
        failRefresh.set(false);
        holdNextCall.set(true);

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<RefreshOutcome>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                String sid = "sess-halfopen-" + idx;
                activityTracker.recordActivity(sid, false, halfOpenTime);
                SsoSessionRecord expiring = new SsoSessionRecord(
                        sid, "sub-" + idx, "at-old-" + idx, halfOpenTime.plusSeconds(15), "rt-" + idx, baseTime);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return coordinator.ensureFreshSession(sid, expiring, halfOpenTime);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            // Wait until the single half-open probe enters refresher, then give other threads time to degrade
            assertTrue(probeEntered.await(5, TimeUnit.SECONDS));
            Thread.sleep(60);
            assertEquals(4, refreshCalls.get(), "Half-open breaker must allow strictly 1 concurrent probe");

            releaseProbe.countDown();

            int refreshedCount = 0;
            int degradedCount = 0;
            for (Future<RefreshOutcome> f : futures) {
                RefreshOutcome outcome = f.get(10, TimeUnit.SECONDS);
                if (outcome.status() == RefreshOutcome.Status.REFRESHED) {
                    refreshedCount++;
                } else if (outcome.status() == RefreshOutcome.Status.USE_CURRENT) {
                    degradedCount++;
                }
            }
            assertEquals(1, refreshedCount, "Exactly 1 probe caller should refresh");
            assertEquals(threads - 1, degradedCount, "Remaining concurrent callers should degrade via USE_CURRENT");
            assertEquals(4, refreshCalls.get(), "Total upstream calls must be 3 trip + 1 half-open probe");
            assertFalse(coordinator.isCircuitOpen(halfOpenTime), "Successful probe must close circuit breaker");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void halfOpenProbeFailureExtendsCircuitAndReleasesGateForNextRecoveryProbe() {
        AtomicInteger refreshCalls = new AtomicInteger();
        AtomicBoolean failRefresh = new AtomicBoolean(true);

        TokenRefresher refresher = (sid, rt) -> {
            refreshCalls.incrementAndGet();
            if (failRefresh.get()) {
                throw TokenRefreshException.transientError(503, "temporarily_unavailable", "SSO still down");
            }
            return new TokenRefreshResult("at-recovered", baseTime.plusSeconds(600), "rt-recovered");
        };
        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        // 1. Trip breaker with 3 failures at t=0 -> open until t=30s
        for (int i = 0; i < 3; i++) {
            String sid = "sess-fail-trip-" + i;
            activityTracker.recordActivity(sid, false, baseTime);
            SsoSessionRecord expired = new SsoSessionRecord(
                    sid, "sub-" + i, "at-exp", baseTime.minusSeconds(5), "rt-" + i, baseTime.minusSeconds(300));
            assertEquals(RefreshOutcome.Status.TEMPORARILY_UNAVAILABLE_503,
                    coordinator.ensureFreshSession(sid, expired, baseTime).status());
        }
        assertTrue(coordinator.isCircuitOpen(baseTime.plusSeconds(1)));
        assertEquals(3, refreshCalls.get());

        // 2. Half-open probe at t=31s fails transiently -> extends circuitOpenUntil to t=61s and releases probe gate
        Instant firstHalfOpen = baseTime.plusSeconds(31);
        String probeSid = "sess-fail-probe-1";
        activityTracker.recordActivity(probeSid, false, firstHalfOpen);
        SsoSessionRecord probeExpired = new SsoSessionRecord(
                probeSid, "sub-p1", "at-exp", firstHalfOpen.minusSeconds(5), "rt-p1", baseTime);
        RefreshOutcome failedProbe = coordinator.ensureFreshSession(probeSid, probeExpired, firstHalfOpen);
        assertEquals(RefreshOutcome.Status.TEMPORARILY_UNAVAILABLE_503, failedProbe.status());
        assertEquals(4, refreshCalls.get());
        assertTrue(coordinator.isCircuitOpen(firstHalfOpen.plusSeconds(1)),
                "Failed half-open probe must re-open circuit for another open duration");

        // 3. Inside extended open window (t=45s) -> zero upstream calls
        Instant duringExtendedOpen = baseTime.plusSeconds(45);
        activityTracker.recordActivity("sess-during-ext", false, duringExtendedOpen);
        SsoSessionRecord extExpired = new SsoSessionRecord(
                "sess-during-ext", "sub-ext", "at-exp", duringExtendedOpen.minusSeconds(5), "rt-ext", baseTime);
        assertEquals(RefreshOutcome.Status.TEMPORARILY_UNAVAILABLE_503,
                coordinator.ensureFreshSession("sess-during-ext", extExpired, duringExtendedOpen).status());
        assertEquals(4, refreshCalls.get());

        // 4. After extended open duration elapses (t=62s) and upstream recovers -> next half-open probe succeeds and closes breaker
        failRefresh.set(false);
        Instant secondHalfOpen = baseTime.plusSeconds(62);
        activityTracker.recordActivity("sess-recover-2", false, secondHalfOpen);
        SsoSessionRecord recoverExpired = new SsoSessionRecord(
                "sess-recover-2", "sub-r2", "at-exp", secondHalfOpen.minusSeconds(5), "rt-r2", baseTime);
        RefreshOutcome recovered = coordinator.ensureFreshSession("sess-recover-2", recoverExpired, secondHalfOpen);
        assertEquals(RefreshOutcome.Status.REFRESHED, recovered.status());
        assertEquals("at-recovered", recovered.session().accessToken());
        assertEquals(5, refreshCalls.get());
        assertFalse(coordinator.isCircuitOpen(secondHalfOpen));
    }

    @Test
    void nullAccessTokenExpiresAtRejectedInTokenRefreshResult() {
        assertThrows(NullPointerException.class,
                () -> new TokenRefreshResult("at-1", null, "rt-1"));
    }
}
