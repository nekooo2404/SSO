package vn.company.sso.sdk;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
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
import vn.company.sso.sdk.jwt.JwksCacheService;
import vn.company.sso.sdk.jwt.JwksProvider;
import vn.company.sso.sdk.jwt.JwtValidationException;
import vn.company.sso.sdk.jwt.OfflineJwtValidator;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverloadConcurrencyStressTest {

    private static final String TRUSTED_ISSUER = "https://login.sso.local/realms/cty-b";
    private static final String CRM_AUDIENCE = "demo-crm";

    private static RSAKey rsaKeyK1;
    private static RSAKey rsaKeyK2;
    private static RSAKey bogusSigningKey;

    private Instant baseTime;
    private SsoSdkProperties properties;
    private RealActivityTracker activityTracker;

    @BeforeAll
    static void generateKeys() throws Exception {
        rsaKeyK1 = new RSAKeyGenerator(2048).keyID("K1").keyUse(KeyUse.SIGNATURE).generate();
        rsaKeyK2 = new RSAKeyGenerator(2048).keyID("K2").keyUse(KeyUse.SIGNATURE).generate();
        bogusSigningKey = new RSAKeyGenerator(2048).keyID("BOGUS-BASE").keyUse(KeyUse.SIGNATURE).generate();
    }

    @BeforeEach
    void setUp() {
        baseTime = Instant.parse("2026-12-23T08:00:00Z");
        properties = new SsoSdkProperties();
        properties.setTrustedIssuers(Set.of(TRUSTED_ISSUER));
        properties.setExpectedAudience(CRM_AUDIENCE);
        properties.setClockSkew(Duration.ofSeconds(30));
        properties.setJwksCacheTtl(Duration.ofMinutes(30));
        properties.setJwksStaleWindow(Duration.ofMinutes(30));
        properties.setJwksForceRefreshCooldown(Duration.ofSeconds(30));
        properties.setJwksNegativeCacheTtl(Duration.ofSeconds(60));
        properties.setAppIdleTimeout(Duration.ofMinutes(30));
        properties.setRefreshWindowMin(Duration.ofSeconds(30));
        properties.setRefreshWindowMax(Duration.ofSeconds(60));
        properties.setCircuitBreakerFailureThreshold(3);
        properties.setCircuitBreakerOpenDuration(Duration.ofSeconds(30));
        activityTracker = new RealActivityTracker();
    }

    @Test
    void hundredConcurrentTabsTriggerExactlyOneUpstreamRefresh() throws Exception {
        int threads = 100;
        AtomicInteger upstreamCalls = new AtomicInteger();
        CountDownLatch leaderEntered = new CountDownLatch(1);

        TokenRefresher refresher = (sid, rt) -> {
            upstreamCalls.incrementAndGet();
            leaderEntered.countDown();
            try {
                Thread.sleep(60);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new TokenRefreshResult("at-refreshed-100", baseTime.plusSeconds(300), "rt-refreshed-100");
        };

        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        String sessionId = "sess-100-tabs";
        activityTracker.recordActivity(sessionId, false, baseTime);
        // Expires in 15s -> strictly inside [30s, 60s] pre-expiry window
        SsoSessionRecord expiring = new SsoSessionRecord(
                sessionId, "sub-100", "at-old-100", baseTime.plusSeconds(15), "rt-old-100", baseTime.minusSeconds(285));

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<RefreshOutcome>> futures = new ArrayList<>(threads);
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS), "Start latch timed out");
                    return coordinator.ensureFreshSession(sessionId, expiring, baseTime);
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "All 100 threads should become ready");
            start.countDown();
            assertTrue(leaderEntered.await(10, TimeUnit.SECONDS), "Single-flight leader should enter refresher");

            for (Future<RefreshOutcome> future : futures) {
                RefreshOutcome outcome = future.get(15, TimeUnit.SECONDS);
                assertEquals(RefreshOutcome.Status.REFRESHED, outcome.status());
                assertNotNull(outcome.session());
                assertEquals("at-refreshed-100", outcome.session().accessToken());
                assertEquals("rt-refreshed-100", outcome.session().refreshToken());
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Pool should terminate cleanly");
        }

        assertEquals(1, upstreamCalls.get(), "100 concurrent tabs must invoke upstream /token strictly once");
    }

    @Test
    void jitterSpreadsRefreshAcross1000Sessions() throws Exception {
        int sessionCount = 1_000;
        AtomicInteger upstreamCalls = new AtomicInteger();

        TokenRefresher refresher = (sid, rt) -> {
            upstreamCalls.incrementAndGet();
            return new TokenRefreshResult("at-ref-" + sid, baseTime.plusSeconds(600), "rt-ref-" + sid);
        };

        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        Set<Integer> distinctTriggerSeconds = ConcurrentHashMap.newKeySet();
        AtomicInteger below40Bucket = new AtomicInteger();
        AtomicInteger above50Bucket = new AtomicInteger();

        int workerThreads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(workerThreads);
        CountDownLatch ready = new CountDownLatch(workerThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Void>> futures = new ArrayList<>(workerThreads);
        try {
            int perWorker = sessionCount / workerThreads;
            int remainder = sessionCount % workerThreads;
            int cursor = 0;
            for (int w = 0; w < workerThreads; w++) {
                int from = cursor;
                int count = perWorker + (w < remainder ? 1 : 0);
                int to = from + count;
                cursor = to;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS), "Start latch timed out");
                    for (int i = from; i < to; i++) {
                        String sid = "sess-jitter-" + i;
                        Instant expiresAt = baseTime.plusSeconds(60);
                        activityTracker.recordActivity(sid, false, baseTime);
                        SsoSessionRecord session = new SsoSessionRecord(
                                sid, "sub-" + i, "at-init-" + i, expiresAt, "rt-init-" + i, baseTime.minusSeconds(240));

                        int triggerRemainingSec = -1;
                        // Probe second-by-second across the [30s, 60s] pre-expiry window
                        for (int offset = 0; offset <= 30; offset++) {
                            Instant probeNow = baseTime.plusSeconds(offset);
                            RefreshOutcome outcome = coordinator.ensureFreshSession(sid, session, probeNow);
                            if (outcome.status() == RefreshOutcome.Status.REFRESHED) {
                                triggerRemainingSec = 60 - offset;
                                break;
                            }
                            assertEquals(RefreshOutcome.Status.USE_CURRENT, outcome.status());
                        }
                        assertTrue(triggerRemainingSec >= 30 && triggerRemainingSec <= 60,
                                "Session " + sid + " must trigger refresh inside [30s, 60s], got " + triggerRemainingSec);
                        distinctTriggerSeconds.add(triggerRemainingSec);
                        if (triggerRemainingSec < 40) {
                            below40Bucket.incrementAndGet();
                        } else if (triggerRemainingSec > 50) {
                            above50Bucket.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS), "All worker threads should become ready");
            start.countDown();
            for (Future<Void> future : futures) {
                future.get(20, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Pool should terminate cleanly");
        }

        assertEquals(sessionCount, upstreamCalls.get(), "Each of the 1,000 sessions should refresh once");
        assertTrue(distinctTriggerSeconds.size() >= 15,
                "Expected >= 15 distinct trigger seconds across [30s, 60s], got " + distinctTriggerSeconds.size());
        assertTrue(below40Bucket.get() > 0, "Expected non-empty < 40s jitter bucket");
        assertTrue(above50Bucket.get() > 0, "Expected non-empty > 50s jitter bucket");
    }

    @Test
    void halfOpenCircuitBreakerAllowsSingleProbeUnder100Threads() throws Exception {
        int threads = 100;
        AtomicInteger upstreamCalls = new AtomicInteger();
        AtomicBoolean failRefresh = new AtomicBoolean(true);
        AtomicBoolean holdProbe = new AtomicBoolean(false);
        CountDownLatch probeEntered = new CountDownLatch(1);
        CountDownLatch releaseProbe = new CountDownLatch(1);
        CountDownLatch nonProbesDegraded = new CountDownLatch(threads - 1);

        TokenRefresher refresher = (sid, rt) -> {
            upstreamCalls.incrementAndGet();
            if (holdProbe.get()) {
                probeEntered.countDown();
                try {
                    assertTrue(releaseProbe.await(10, TimeUnit.SECONDS), "Release probe latch timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failRefresh.get()) {
                throw TokenRefreshException.transientError(503, "temporarily_unavailable", "Keycloak overloaded");
            }
            return new TokenRefreshResult("at-probe-ok-" + sid, baseTime.plusSeconds(600), "rt-probe-ok-" + sid);
        };

        SingleFlightRefreshCoordinator coordinator =
                new SingleFlightRefreshCoordinator(properties, activityTracker, refresher);

        // 1. Trip circuit breaker with 3 consecutive transient failures
        for (int i = 0; i < 3; i++) {
            String sid = "sess-cb-trip-" + i;
            activityTracker.recordActivity(sid, false, baseTime);
            SsoSessionRecord expired = new SsoSessionRecord(
                    sid, "sub-trip-" + i, "at-exp-" + i, baseTime.minusSeconds(5), "rt-" + i, baseTime.minusSeconds(300));
            RefreshOutcome out = coordinator.ensureFreshSession(sid, expired, baseTime);
            assertEquals(RefreshOutcome.Status.TEMPORARILY_UNAVAILABLE_503, out.status());
        }
        assertTrue(coordinator.isCircuitOpen(baseTime.plusSeconds(1)), "Circuit breaker must be OPEN");
        assertEquals(3, upstreamCalls.get());

        // 2. Advance past circuitOpenDuration (30s) -> half-open; launch 100 concurrent distinct sessions
        Instant halfOpenTime = baseTime.plusSeconds(31);
        failRefresh.set(false);
        holdProbe.set(true);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<RefreshOutcome>> futures = new ArrayList<>(threads);
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                String sid = "sess-cb-halfopen-" + idx;
                activityTracker.recordActivity(sid, false, halfOpenTime);
                SsoSessionRecord expiring = new SsoSessionRecord(
                        sid, "sub-ho-" + idx, "at-old-" + idx, halfOpenTime.plusSeconds(15), "rt-" + idx, baseTime);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS), "Start latch timed out");
                    RefreshOutcome outcome = coordinator.ensureFreshSession(sid, expiring, halfOpenTime);
                    if (outcome.status() == RefreshOutcome.Status.USE_CURRENT) {
                        nonProbesDegraded.countDown();
                    }
                    return outcome;
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS), "All 100 threads should become ready");
            start.countDown();

            assertTrue(probeEntered.await(10, TimeUnit.SECONDS), "Single half-open probe must enter refresher");
            assertTrue(nonProbesDegraded.await(10, TimeUnit.SECONDS), "Remaining 99 threads must degrade immediately");
            assertEquals(4, upstreamCalls.get(), "Strictly 1 probe must hit upstream while half-open");

            // Release the probe so it succeeds and closes the circuit breaker
            releaseProbe.countDown();

            int refreshedCount = 0;
            int degradedCount = 0;
            for (Future<RefreshOutcome> future : futures) {
                RefreshOutcome outcome = future.get(15, TimeUnit.SECONDS);
                if (outcome.status() == RefreshOutcome.Status.REFRESHED) {
                    refreshedCount++;
                } else if (outcome.status() == RefreshOutcome.Status.USE_CURRENT) {
                    degradedCount++;
                }
            }

            assertEquals(1, refreshedCount, "Exactly 1 probe thread should refresh");
            assertEquals(99, degradedCount, "Remaining 99 threads should degrade cleanly without throwing");
            assertEquals(4, upstreamCalls.get(), "Total upstream calls must be 3 trip + 1 half-open probe");
            assertFalse(coordinator.isCircuitOpen(halfOpenTime), "Successful half-open probe must close CB");
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Pool should terminate cleanly");
        }

        // 3. Verify normal refreshes work after CB closes
        holdProbe.set(false);
        String postSid = "sess-post-close";
        activityTracker.recordActivity(postSid, false, halfOpenTime.plusSeconds(1));
        SsoSessionRecord postExpiring = new SsoSessionRecord(
                postSid, "sub-post", "at-post-old", halfOpenTime.plusSeconds(10), "rt-post", baseTime);
        RefreshOutcome postOutcome = coordinator.ensureFreshSession(postSid, postExpiring, halfOpenTime.plusSeconds(1));
        assertEquals(RefreshOutcome.Status.REFRESHED, postOutcome.status());
        assertEquals(5, upstreamCalls.get());
    }

    @Test
    void hundredThreadJwksStormWithKeyRotationAndUnknownKidFlood() throws Exception {
        MutableClock clock = new MutableClock(baseTime);
        AtomicInteger jwksFetches = new AtomicInteger();
        AtomicReference<JWKSet> currentJwks = new AtomicReference<>(new JWKSet(rsaKeyK1.toPublicJWK()));

        JwksProvider provider = issuer -> {
            jwksFetches.incrementAndGet();
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return currentJwks.get();
        };

        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);

        // 1. Warm cache with K1 (fetch #1)
        String k1Jwt = signRsaToken(rsaKeyK1, "K1", baseClaims(clock.instant()));
        VerifiedPrincipal warmPrincipal = validator.validateAccessToken("Bearer " + k1Jwt);
        assertEquals("sub-stress-001", warmPrincipal.subject());
        assertEquals(1, jwksFetches.get());

        // 2. Rotate IdP keys to [K1, K2]
        currentJwks.set(new JWKSet(List.of(rsaKeyK1.toPublicJWK(), rsaKeyK2.toPublicJWK())));

        // Pre-build valid K2 JWT and 1,000 distinct random bogus-kid JWTs (20 per attacker thread x 50 threads)
        String k2Jwt = signRsaToken(rsaKeyK2, "K2", baseClaims(clock.instant()));
        int validThreads = 50;
        int attackerThreads = 50;
        int bogusPerAttacker = 20; // 50 * 20 = 1,000 distinct random unknown kids
        List<List<String>> attackerTokensByThread = new ArrayList<>(attackerThreads);
        for (int t = 0; t < attackerThreads; t++) {
            List<String> batch = new ArrayList<>(bogusPerAttacker);
            for (int b = 0; b < bogusPerAttacker; b++) {
                String randomKid = "bogus-kid-" + t + "-" + b + "-" + UUID.randomUUID().toString().substring(0, 8);
                batch.add(signRsaToken(bogusSigningKey, randomKid, baseClaims(clock.instant())));
            }
            attackerTokensByThread.add(batch);
        }

        int totalThreads = validThreads + attackerThreads;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger validSuccessCount = new AtomicInteger();
        AtomicInteger bogusRejected401Count = new AtomicInteger();
        AtomicInteger unexpectedErrorCount = new AtomicInteger();
        List<Future<Void>> futures = new ArrayList<>(totalThreads);

        try {
            // 50 valid threads validating rotated key K2
            for (int i = 0; i < validThreads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS), "Start latch timed out");
                    try {
                        VerifiedPrincipal principal = validator.validateAccessToken("Bearer " + k2Jwt);
                        if ("sub-stress-001".equals(principal.subject())) {
                            validSuccessCount.incrementAndGet();
                        } else {
                            unexpectedErrorCount.incrementAndGet();
                        }
                    } catch (Throwable t) {
                        unexpectedErrorCount.incrementAndGet();
                    }
                    return null;
                }));
            }

            // 50 attacker threads flooding 1,000 distinct random bogus kids
            for (int t = 0; t < attackerThreads; t++) {
                List<String> bogusBatch = attackerTokensByThread.get(t);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS), "Start latch timed out");
                    for (String bogusJwt : bogusBatch) {
                        try {
                            validator.validateAccessToken("Bearer " + bogusJwt);
                            unexpectedErrorCount.incrementAndGet();
                        } catch (JwtValidationException ex) {
                            if (ex.getHttpStatus() == 401 && "UNKNOWN_KID".equals(ex.getErrorCode())) {
                                bogusRejected401Count.incrementAndGet();
                            } else {
                                unexpectedErrorCount.incrementAndGet();
                            }
                        } catch (Throwable ex) {
                            unexpectedErrorCount.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS), "All 100 threads should become ready");
            start.countDown();

            for (Future<Void> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Pool should terminate cleanly");
        }

        assertEquals(0, unexpectedErrorCount.get(), "Zero unexpected errors allowed during JWKS rotation + storm");
        assertEquals(validThreads, validSuccessCount.get(), "100% of 50 valid K2 threads must succeed");
        assertEquals(attackerThreads * bogusPerAttacker, bogusRejected401Count.get(),
                "100% of 1,000 bogus-kid requests must be rejected with 401 UNKNOWN_KID");
        assertTrue(jwksFetches.get() <= 2,
                "Expected <= 2 total JWKS fetches (1 warm + 1 single-flight rotation), got " + jwksFetches.get());
        assertTrue(cacheService.getNegativeCacheSize(TRUSTED_ISSUER) <= 1_000,
                "Negative cache must stay bounded <= 1000, got " + cacheService.getNegativeCacheSize(TRUSTED_ISSUER));
    }

    private JWTClaimsSet baseClaims(Instant now) {
        return new JWTClaimsSet.Builder()
                .issuer(TRUSTED_ISSUER)
                .subject("sub-stress-001")
                .audience(CRM_AUDIENCE)
                .issueTime(Date.from(now.minusSeconds(5)))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .jwtID("jti-" + UUID.randomUUID())
                .claim("sid", "sid-stress-1")
                .claim("typ", "Bearer")
                .build();
    }

    private String signRsaToken(RSAKey key, String kid, JWTClaimsSet claims) throws Exception {
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(kid)
                .build();
        SignedJWT signedJWT = new SignedJWT(header, claims);
        JWSSigner signer = new RSASSASigner(key);
        signedJWT.sign(signer);
        return signedJWT.serialize();
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
