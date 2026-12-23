package vn.company.sso.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.company.sso.sdk.authz.LocalAuthorizationService;
import vn.company.sso.sdk.authz.LocalGrantRecord;
import vn.company.sso.sdk.authz.LocalGrantSnapshot;
import vn.company.sso.sdk.authz.LocalGrantStore;
import vn.company.sso.sdk.authz.LocalUserRecord;
import vn.company.sso.sdk.config.SsoSdkProperties;
import vn.company.sso.sdk.jwt.JwksCacheService;
import vn.company.sso.sdk.jwt.JwksProvider;
import vn.company.sso.sdk.jwt.JwtValidationException;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;
import vn.company.sso.sdk.lifecycle.BackchannelLogoutClaims;
import vn.company.sso.sdk.lifecycle.BackchannelLogoutVerifier;
import vn.company.sso.sdk.lifecycle.DeliveryAckPayload;
import vn.company.sso.sdk.lifecycle.InMemoryReplayGuard;
import vn.company.sso.sdk.lifecycle.LifecycleEventEnvelope;
import vn.company.sso.sdk.lifecycle.LifecycleEventProcessor;
import vn.company.sso.sdk.lifecycle.LifecycleStateStore;
import vn.company.sso.sdk.lifecycle.ProcessOutcome;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackchannelAndLifecycleTest {

    private static final String ISSUER = "https://login.sso.local/realms/cty-b";
    private static final String CLIENT_ID = "demo-crm";
    private static final String LOGOUT_EVENT = "http://schemas.openid.net/event/backchannel-logout";

    private static RSAKey rsaKeyK1;
    private static RSAKey forgedRsaKey;
    private static ECKey ecKeyE1;

    private MutableClock clock;
    private SsoSdkProperties properties;

    @BeforeAll
    static void generateKeys() throws Exception {
        rsaKeyK1 = new RSAKeyGenerator(2048).keyID("K1").keyUse(KeyUse.SIGNATURE).generate();
        forgedRsaKey = new RSAKeyGenerator(2048).keyID("K1").keyUse(KeyUse.SIGNATURE).generate();
        ecKeyE1 = new ECKeyGenerator(Curve.P_256).keyID("E1").keyUse(KeyUse.SIGNATURE).generate();
    }

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-22T10:00:00Z"));
        properties = new SsoSdkProperties();
        properties.setTrustedIssuers(Set.of(ISSUER));
        properties.setExpectedAudience(CLIENT_ID);
        properties.setClockSkew(Duration.ofSeconds(30));
    }

    @Test
    void backchannelLogoutVerifierAcceptsValidTokensAndRejectsReplayedJtiWith400() throws Exception {
        JwksProvider provider = issuer -> new JWKSet(List.of(rsaKeyK1.toPublicJWK(), ecKeyE1.toPublicJWK()));
        JwksCacheService jwksCache = new JwksCacheService(properties, provider, clock);
        InMemoryReplayGuard replayGuard = new InMemoryReplayGuard(clock);
        BackchannelLogoutVerifier verifier = new BackchannelLogoutVerifier(properties, jwksCache, replayGuard, clock);

        Instant now = clock.instant();
        String validToken = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .jwtID("logout-jti-1")
                .subject("sub-nv-001")
                .claim("sid", "kc-sid-123")
                .build());

        BackchannelLogoutClaims verified = verifier.verify(validToken);
        assertEquals(ISSUER, verified.issuer());
        assertEquals("sub-nv-001", verified.subject());
        assertEquals("kc-sid-123", verified.sessionId());
        assertEquals("logout-jti-1", verified.jti());
        assertEquals(now, verified.issuedAt());

        // Replayed jti MUST be rejected with HTTP 400
        JwtValidationException replayEx = assertThrows(JwtValidationException.class,
                () -> verifier.verify(validToken));
        assertEquals(400, replayEx.getHttpStatus());

        // Valid ES256 logout token with sid only (sub absent, valid per RFC 8962)
        JWTClaimsSet sidOnlyClaims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(CLIENT_ID)
                .issueTime(Date.from(now))
                .jwtID("logout-jti-es256")
                .claim("sid", "kc-sid-only")
                .claim("events", Map.of(LOGOUT_EVENT, Map.of()))
                .build();
        SignedJWT es256Jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID("E1").build(), sidOnlyClaims);
        es256Jwt.sign(new ECDSASigner(ecKeyE1));

        BackchannelLogoutClaims sidOnly = verifier.verify(es256Jwt.serialize());
        assertNull(sidOnly.subject());
        assertEquals("kc-sid-only", sidOnly.sessionId());
        assertEquals("logout-jti-es256", sidOnly.jti());
    }

    @Test
    void backchannelLogoutVerifierRejectsMalformedInvalidTokensWith400AndJwksOutageWith503() throws Exception {
        AtomicBoolean jwksDown = new AtomicBoolean(false);
        JwksProvider provider = issuer -> {
            if (jwksDown.get()) {
                throw new IOException("JWKS down");
            }
            return new JWKSet(rsaKeyK1.toPublicJWK());
        };
        JwksCacheService jwksCache = new JwksCacheService(properties, provider, clock);
        InMemoryReplayGuard replayGuard = new InMemoryReplayGuard(clock);
        BackchannelLogoutVerifier verifier = new BackchannelLogoutVerifier(properties, jwksCache, replayGuard, clock);
        Instant now = clock.instant();

        // 1. Missing events claim
        String missingEvents = signRsa(rsaKeyK1, new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(CLIENT_ID)
                .subject("sub-1")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(120)))
                .jwtID("jti-no-events")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(missingEvents)).getHttpStatus());

        // 2. Contains forbidden nonce claim (ID token confusion) including explicit empty/null nonce
        String withNonce = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .jwtID("jti-nonce")
                .claim("nonce", "id-token-nonce")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(withNonce)).getHttpStatus());

        String withNullNonceJson = "{\"iss\":\"" + ISSUER + "\",\"aud\":\"" + CLIENT_ID
                + "\",\"sub\":\"sub-nv-001\",\"sid\":\"kc-sid-base\",\"jti\":\"jti-null-nonce\","
                + "\"iat\":" + now.getEpochSecond() + ",\"exp\":" + now.plusSeconds(120).getEpochSecond()
                + ",\"nonce\":null,\"events\":{\"" + LOGOUT_EVENT + "\":{}}}";
        com.nimbusds.jose.JWSObject nullNonceJws = new com.nimbusds.jose.JWSObject(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(rsaKeyK1.getKeyID()).build(),
                new com.nimbusds.jose.Payload(withNullNonceJson)
        );
        nullNonceJws.sign(new RSASSASigner(rsaKeyK1));
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(nullNonceJws.serialize())).getHttpStatus());

        // 2b. Exact iat + maxAge + skew boundary rejected as LOGOUT_TOKEN_TOO_OLD
        Duration boundaryAge = properties.getLogoutTokenMaxAge().plus(properties.getClockSkew());
        String atMaxAgeBoundary = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .issueTime(Date.from(now.minus(boundaryAge)))
                .expirationTime(Date.from(now.plusSeconds(120)))
                .jwtID("jti-iat-boundary")
                .build());
        JwtValidationException boundaryEx = assertThrows(JwtValidationException.class,
                () -> verifier.verify(atMaxAgeBoundary));
        assertEquals(400, boundaryEx.getHttpStatus());
        assertEquals("LOGOUT_TOKEN_TOO_OLD", boundaryEx.getErrorCode());

        // 3. Wrong audience
        String wrongAud = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .audience("demo-erp")
                .jwtID("jti-wrong-aud")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(wrongAud)).getHttpStatus());

        // 4. Untrusted issuer
        String untrustedIss = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .issuer("https://evil.example/realms/fake")
                .jwtID("jti-untrusted-iss")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(untrustedIss)).getHttpStatus());

        // 5. Missing both sub and sid
        String noSubNoSid = signRsa(rsaKeyK1, new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(CLIENT_ID)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(120)))
                .jwtID("jti-no-sub-sid")
                .claim("events", Map.of(LOGOUT_EVENT, Map.of()))
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(noSubNoSid)).getHttpStatus());

        // 6. alg=none
        PlainJWT plainJwt = new PlainJWT(new PlainHeader.Builder().build(), baseLogoutClaims(now)
                .jwtID("jti-plain").build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(plainJwt.serialize())).getHttpStatus());

        // 7. Expired logout token
        String expired = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .issueTime(Date.from(now.minusSeconds(120)))
                .expirationTime(Date.from(now.minusSeconds(31)))
                .jwtID("jti-expired")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(expired)).getHttpStatus());

        // 8. Forged signature MUST fail 400 AND MUST NOT burn the jti in ReplayGuard
        String forged = signRsa(forgedRsaKey, baseLogoutClaims(now).jwtID("jti-precious").build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(forged)).getHttpStatus());

        String genuineSameJti = signRsa(rsaKeyK1, baseLogoutClaims(now).jwtID("jti-precious").build());
        assertEquals("jti-precious", verifier.verify(genuineSameJti).jti());

        // 9. JWKS outage on cold cache -> 503
        jwksCache.clearCache();
        jwksDown.set(true);
        String validDuringOutage = signRsa(rsaKeyK1, baseLogoutClaims(now).jwtID("jti-outage").build());
        assertEquals(503, assertThrows(JwtValidationException.class,
                () -> verifier.verify(validDuringOutage)).getHttpStatus());
    }

    @Test
    void inMemoryReplayGuardBoundsHeapAndPrunesExpiredEntries() {
        InMemoryReplayGuard guard = new InMemoryReplayGuard(clock, 5);
        Instant t0 = clock.instant();

        for (int i = 0; i < 5; i++) {
            assertTrue(guard.tryConsume("jti-" + i, t0.plusSeconds(10)));
            assertFalse(guard.tryConsume("jti-" + i, t0.plusSeconds(10)));
        }
        assertEquals(5, guard.size());

        // Advance past expiry -> pruning frees expired entries
        clock.advance(Duration.ofSeconds(11));
        assertTrue(guard.tryConsume("jti-0", clock.instant().plusSeconds(30)));

        // Flood 20 active entries -> size remains strictly bounded at <= 5
        for (int i = 0; i < 20; i++) {
            assertTrue(guard.tryConsume("flood-" + i, clock.instant().plusSeconds(60)));
        }
        assertTrue(guard.size() <= 5, "ReplayGuard must stay bounded at maxEntries=5, was " + guard.size());

        // Concurrent replay race on the same jti -> strictly 1 winner across 16 threads
        InMemoryReplayGuard concurrentGuard = new InMemoryReplayGuard(clock, 100);
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        try {
            List<Future<Boolean>> futures = new java.util.ArrayList<>();
            Instant expiry = clock.instant().plusSeconds(60);
            for (int i = 0; i < threads; i++) {
                Callable<Boolean> task = () -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    boolean won = concurrentGuard.tryConsume("race-jti", expiry);
                    if (won) {
                        winners.incrementAndGet();
                    }
                    return won;
                };
                futures.add(pool.submit(task));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<Boolean> f : futures) {
                f.get(5, TimeUnit.SECONDS);
            }
            assertEquals(1, winners.get(), "Exactly one concurrent caller may consume a jti");
        } catch (Exception e) {
            throw new AssertionError("Concurrent replay test failed", e);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void lifecycleEventProcessorHandlesIdempotencyMonotonicVersionsCacheInvalidationAndDeliveryAck() throws Exception {
        Instant t0 = clock.instant();
        UUID tenantId = UUID.randomUUID();
        UUID appId = UUID.randomUUID();

        AtomicBoolean userActive = new AtomicBoolean(true);
        AtomicBoolean tenantActive = new AtomicBoolean(true);
        LocalGrantRecord grant = new LocalGrantRecord(
                "g-1", "crm.customer.read", t0.minusSeconds(10), t0.plusSeconds(600), false, Map.of());
        LocalGrantStore grantStore = (iss, sub) -> Optional.of(new LocalGrantSnapshot(
                new LocalUserRecord(iss, sub, "cty-b", userActive.get(), tenantActive.get(), 1L),
                List.of(grant)
        ));
        LocalAuthorizationService authz = new LocalAuthorizationService(grantStore, Duration.ofMinutes(5), clock);
        VerifiedPrincipal principal = new VerifiedPrincipal(
                ISSUER, "sub-nv-001", "sid-1", List.of(CLIENT_ID), t0, t0.plusSeconds(300), "jti-1", t0);

        // Warm authorization cache -> ALLOW (200)
        assertEquals(200, authz.authorize(principal, "crm.customer.read", Map.of()).httpStatus());

        InMemoryLifecycleStateStore stateStore = new InMemoryLifecycleStateStore();
        AtomicInteger handlerCalls = new AtomicInteger();
        LifecycleEventProcessor processor = new LifecycleEventProcessor(
                stateStore,
                event -> {
                    handlerCalls.incrementAndGet();
                    switch (event.eventType()) {
                        case "USER_DISABLED" -> userActive.set(false);
                        case "USER_ENABLED" -> userActive.set(true);
                        case "TENANT_DISABLED" -> tenantActive.set(false);
                        default -> { }
                    }
                },
                authz,
                clock
        );

        // 1. Process USER_DISABLED v12 -> PROCESSED + immediate authz cache invalidation -> 403
        LifecycleEventEnvelope disableV12 = new LifecycleEventEnvelope(
                "evt-12", tenantId, "cty-b", ISSUER, "sub-nv-001", "USER_DISABLED", 12L, "{\"reason\":\"offboard\"}");
        assertEquals(ProcessOutcome.PROCESSED, processor.process(disableV12));
        assertEquals(1, handlerCalls.get());
        assertEquals(403, authz.authorize(principal, "crm.customer.read", Map.of()).httpStatus(),
                "Authz cache MUST be invalidated immediately upon USER_DISABLED");

        // 2. Duplicate eventId -> IGNORED_DUPLICATE, handler NOT called
        assertEquals(ProcessOutcome.IGNORED_DUPLICATE, processor.process(disableV12));
        assertEquals(1, handlerCalls.get());

        // 3. Stale USER_ENABLED v11 (< v12) -> IGNORED_STALE, handler NOT called, user remains disabled!
        LifecycleEventEnvelope staleEnableV11 = new LifecycleEventEnvelope(
                "evt-11", tenantId, "cty-b", ISSUER, "sub-nv-001", "USER_ENABLED", 11L, "{}");
        assertEquals(ProcessOutcome.IGNORED_STALE, processor.process(staleEnableV11));
        assertEquals(1, handlerCalls.get());
        assertEquals(403, authz.authorize(principal, "crm.customer.read", Map.of()).httpStatus());

        // 4. Equal version v12 with new eventId -> IGNORED_STALE, handler NOT called
        LifecycleEventEnvelope equalV12 = new LifecycleEventEnvelope(
                "evt-12-other", tenantId, "cty-b", ISSUER, "sub-nv-001", "USER_ENABLED", 12L, "{}");
        assertEquals(ProcessOutcome.IGNORED_STALE, processor.process(equalV12));
        assertEquals(1, handlerCalls.get());

        // 5. Newer USER_ENABLED v13 (> v12) -> PROCESSED, handler called, cache invalidated -> 200
        LifecycleEventEnvelope enableV13 = new LifecycleEventEnvelope(
                "evt-13", tenantId, "cty-b", ISSUER, "sub-nv-001", "USER_ENABLED", 13L, "{}");
        assertEquals(ProcessOutcome.PROCESSED, processor.process(enableV13));
        assertEquals(2, handlerCalls.get());
        assertEquals(200, authz.authorize(principal, "crm.customer.read", Map.of()).httpStatus());

        // 6. Tenant-scoped TENANT_DISABLED (subject == null) -> invalidates tenant cache -> 403
        LifecycleEventEnvelope tenantDisable = new LifecycleEventEnvelope(
                "evt-tenant-1", tenantId, "cty-b", ISSUER, null, "TENANT_DISABLED", 1L, "{}");
        assertEquals(ProcessOutcome.PROCESSED, processor.process(tenantDisable));
        assertEquals(3, handlerCalls.get());
        assertEquals(403, authz.authorize(principal, "crm.customer.read", Map.of()).httpStatus());

        // 7. Verify DeliveryAckPayload matches sso-worker DeliveryAckMessage JSON schema verbatim
        DeliveryAckPayload ack = processor.buildDeliveryAck(enableV13, appId, "demo-crm");
        assertEquals("evt-13", ack.eventId());
        assertEquals(appId, ack.applicationId());
        assertEquals(clock.instant(), ack.ackedAt());
        assertEquals("demo-crm", ack.consumerAppCode());

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String json = mapper.writeValueAsString(ack);
        JsonNode root = mapper.readTree(json);
        assertEquals("evt-13", root.get("eventId").asText());
        assertEquals(appId.toString(), root.get("applicationId").asText());
        assertEquals("2026-12-22T10:00:00Z", root.get("ackedAt").asText());
        assertEquals("demo-crm", root.get("consumerAppCode").asText());
        assertEquals(4, root.size());
    }

    private JWTClaimsSet.Builder baseLogoutClaims(Instant now) {
        return new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(CLIENT_ID)
                .subject("sub-nv-001")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(120)))
                .claim("sid", "kc-sid-base")
                .claim("events", Map.of(LOGOUT_EVENT, Map.of()));
    }

    private String signRsa(RSAKey key, JWTClaimsSet claims) throws Exception {
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static final class InMemoryLifecycleStateStore implements LifecycleStateStore {
        private final Set<String> processedEventIds = ConcurrentHashMap.newKeySet();
        private final Map<String, Long> lastVersionByUser = new ConcurrentHashMap<>();

        @Override
        public boolean isEventProcessed(String eventId) {
            return processedEventIds.contains(eventId);
        }

        @Override
        public Optional<Long> getLastEventVersion(String issuer, String subject) {
            return Optional.ofNullable(lastVersionByUser.get(issuer + "|" + subject));
        }

        @Override
        public void markEventProcessed(String eventId, String issuer, String subject, long eventVersion) {
            processedEventIds.add(eventId);
            if (issuer != null && !issuer.isBlank() && subject != null && !subject.isBlank()) {
                lastVersionByUser.merge(issuer + "|" + subject, eventVersion, Math::max);
            }
        }
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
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
