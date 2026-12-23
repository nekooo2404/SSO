package vn.company.sso.sdk;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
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
import vn.company.sso.sdk.config.SsoSdkProperties;
import vn.company.sso.sdk.jwt.JwksCacheService;
import vn.company.sso.sdk.jwt.JwksProvider;
import vn.company.sso.sdk.jwt.JwtValidationException;
import vn.company.sso.sdk.jwt.OfflineJwtValidator;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OfflineJwtValidatorTest {

    private static final String TRUSTED_ISSUER = "https://login.sso.local/realms/cty-b";
    private static final String CRM_AUDIENCE = "demo-crm";

    private static RSAKey rsaKeyK1;
    private static RSAKey rsaKeyK2;
    private static RSAKey forgedRsaKey;
    private static ECKey ecKeyE1;

    private MutableClock clock;
    private SsoSdkProperties properties;

    @BeforeAll
    static void generateKeys() throws Exception {
        rsaKeyK1 = new RSAKeyGenerator(2048).keyID("K1").keyUse(KeyUse.SIGNATURE).generate();
        rsaKeyK2 = new RSAKeyGenerator(2048).keyID("K2").keyUse(KeyUse.SIGNATURE).generate();
        forgedRsaKey = new RSAKeyGenerator(2048).keyID("K1").keyUse(KeyUse.SIGNATURE).generate();
        ecKeyE1 = new ECKeyGenerator(Curve.P_256).keyID("E1").keyUse(KeyUse.SIGNATURE).generate();
    }

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-22T08:00:00Z"));
        properties = new SsoSdkProperties();
        properties.setTrustedIssuers(Set.of(TRUSTED_ISSUER));
        properties.setExpectedAudience(CRM_AUDIENCE);
        properties.setClockSkew(Duration.ofSeconds(30));
        properties.setJwksCacheTtl(Duration.ofMinutes(30));
        properties.setJwksStaleWindow(Duration.ofMinutes(30));
        properties.setJwksForceRefreshCooldown(Duration.ofSeconds(30));
        properties.setJwksNegativeCacheTtl(Duration.ofSeconds(60));
    }

    @Test
    void validRs256AccessTokenValidatesOfflineWithZeroExtraJwksCalls() throws Exception {
        AtomicInteger fetchCount = new AtomicInteger();
        JwksProvider provider = issuer -> {
            fetchCount.incrementAndGet();
            return new JWKSet(rsaKeyK1.toPublicJWK());
        };
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);

        Instant now = clock.instant();
        String jwt = signRsaToken(rsaKeyK1, new JWTClaimsSet.Builder()
                .issuer(TRUSTED_ISSUER)
                .subject("sub-nv-001")
                .audience(List.of(CRM_AUDIENCE, "account"))
                .issueTime(Date.from(now.minusSeconds(10)))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .jwtID("jti-12345")
                .claim("sid", "sid-abc")
                .claim("typ", "Bearer")
                .claim("auth_time", now.minusSeconds(60).getEpochSecond())
                .build());

        VerifiedPrincipal principal = validator.validateAccessToken("Bearer " + jwt);
        assertEquals(TRUSTED_ISSUER, principal.issuer());
        assertEquals("sub-nv-001", principal.subject());
        assertEquals("sid-abc", principal.sessionId());
        assertTrue(principal.audiences().contains(CRM_AUDIENCE));
        assertEquals("jti-12345", principal.jti());
        assertEquals(now.minusSeconds(10), principal.issuedAt());
        assertEquals(now.plusSeconds(300), principal.expiresAt());
        assertEquals(now.minusSeconds(60), principal.authTime());
        assertEquals(1, fetchCount.get());

        // 5 subsequent validations must make 0 extra JWKS calls
        for (int i = 0; i < 5; i++) {
            VerifiedPrincipal next = validator.validateAccessToken(jwt);
            assertEquals("sub-nv-001", next.subject());
        }
        assertEquals(1, fetchCount.get());
    }

    @Test
    void validEs256AccessTokenValidatesOffline() throws Exception {
        JwksProvider provider = issuer -> new JWKSet(ecKeyE1.toPublicJWK());
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);

        Instant now = clock.instant();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256).keyID("E1").build();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(TRUSTED_ISSUER)
                .subject("sub-ec-001")
                .audience(CRM_AUDIENCE)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .jwtID("jti-ec-1")
                .claim("sid", "sid-ec")
                .build();
        SignedJWT signedJWT = new SignedJWT(header, claims);
        signedJWT.sign(new ECDSASigner(ecKeyE1));

        VerifiedPrincipal principal = validator.validateAccessToken("Bearer " + signedJWT.serialize());
        assertEquals("sub-ec-001", principal.subject());
        assertEquals("sid-ec", principal.sessionId());
    }

    @Test
    void rejectsWrongAudUntrustedIssAlgNoneForgedExpiredFutureNbfAndIdTokensWith401() throws Exception {
        AtomicInteger fetchCount = new AtomicInteger();
        JwksProvider provider = issuer -> {
            fetchCount.incrementAndGet();
            return new JWKSet(rsaKeyK1.toPublicJWK());
        };
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);
        Instant now = clock.instant();

        // 1. Wrong aud (QSystem token sent to demo-crm)
        String wrongAudJwt = signRsaToken(rsaKeyK1, baseClaims(now).audience("qsystem").build());
        JwtValidationException wrongAudEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(wrongAudJwt));
        assertEquals(401, wrongAudEx.getHttpStatus());

        // 2. Untrusted issuer
        String untrustedIssJwt = signRsaToken(rsaKeyK1, baseClaims(now)
                .issuer("https://evil.example/realms/fake").build());
        JwtValidationException untrustedIssEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(untrustedIssJwt));
        assertEquals(401, untrustedIssEx.getHttpStatus());
        assertEquals(0, fetchCount.get(), "Untrusted issuer must never trigger JWKS fetch");

        // 3. alg=none
        PlainJWT plainJwt = new PlainJWT(new PlainHeader.Builder().build(), baseClaims(now).build());
        JwtValidationException algNoneEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(plainJwt.serialize()));
        assertEquals(401, algNoneEx.getHttpStatus());

        // 4. Disallowed algorithm HS256
        SignedJWT hs256Jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("K1").build(),
                baseClaims(now).build());
        hs256Jwt.sign(new MACSigner("01234567890123456789012345678901"));
        JwtValidationException hs256Ex = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(hs256Jwt.serialize()));
        assertEquals(401, hs256Ex.getHttpStatus());

        // 5. Forged signature (signed with different RSA key claiming kid=K1)
        String forgedJwt = signRsaToken(forgedRsaKey, baseClaims(now).build());
        JwtValidationException forgedEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(forgedJwt));
        assertEquals(401, forgedEx.getHttpStatus());

        // 6. Expired exp (beyond 30s skew)
        String expiredJwt = signRsaToken(rsaKeyK1, baseClaims(now)
                .expirationTime(Date.from(now.minusSeconds(31))).build());
        JwtValidationException expiredEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(expiredJwt));
        assertEquals(401, expiredEx.getHttpStatus());

        // 7. Future nbf (beyond 30s skew)
        String futureNbfJwt = signRsaToken(rsaKeyK1, baseClaims(now)
                .notBeforeTime(Date.from(now.plusSeconds(31))).build());
        JwtValidationException futureNbfEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(futureNbfJwt));
        assertEquals(401, futureNbfEx.getHttpStatus());

        // 8. ID Token with nonce claim
        String idTokenWithNonce = signRsaToken(rsaKeyK1, baseClaims(now)
                .claim("nonce", "random-nonce-123").build());
        JwtValidationException nonceEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(idTokenWithNonce));
        assertEquals(401, nonceEx.getHttpStatus());

        // 9. ID Token with body typ=ID
        String idTokenWithBodyTyp = signRsaToken(rsaKeyK1, baseClaims(now)
                .claim("typ", "ID").build());
        JwtValidationException bodyTypEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(idTokenWithBodyTyp));
        assertEquals(401, bodyTypEx.getHttpStatus());

        // 10. ID Token with header typ=ID
        JWSHeader idHeader = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID("K1")
                .type(new JOSEObjectType("ID"))
                .build();
        SignedJWT idHeaderJwt = new SignedJWT(idHeader, baseClaims(now).build());
        idHeaderJwt.sign(new RSASSASigner(rsaKeyK1));
        JwtValidationException headerTypEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(idHeaderJwt.serialize()));
        assertEquals(401, headerTypEx.getHttpStatus());

        // 11. Untrusted jku header must never be trusted
        JWSHeader jkuHeader = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID("K1")
                .jwkURL(URI.create("https://attacker.evil/jwks.json"))
                .build();
        SignedJWT jkuJwt = new SignedJWT(jkuHeader, baseClaims(now).build());
        jkuJwt.sign(new RSASSASigner(forgedRsaKey));
        JwtValidationException jkuEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(jkuJwt.serialize()));
        assertEquals(401, jkuEx.getHttpStatus());
    }

    @Test
    void rejectsBackchannelLogoutTokensAsBearerAccessTokensWith401() throws Exception {
        JwksProvider provider = issuer -> new JWKSet(rsaKeyK1.toPublicJWK());
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);
        Instant now = clock.instant();

        // 1. Standard RFC 8962 logout_token with header typ=logout+jwt and events claim
        JWSHeader logoutHeader = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID("K1")
                .type(new JOSEObjectType("logout+jwt"))
                .build();
        JWTClaimsSet logoutClaims = new JWTClaimsSet.Builder()
                .issuer(TRUSTED_ISSUER)
                .subject("sub-nv-001")
                .audience(CRM_AUDIENCE)
                .issueTime(Date.from(now.minusSeconds(2)))
                .expirationTime(Date.from(now.plusSeconds(120)))
                .jwtID("bcl-jti-1")
                .claim("sid", "sid-bcl-1")
                .claim("events", Map.of("http://schemas.openid.net/event/backchannel-logout", Map.of()))
                .build();
        SignedJWT logoutJwt = new SignedJWT(logoutHeader, logoutClaims);
        logoutJwt.sign(new RSASSASigner(rsaKeyK1));
        JwtValidationException headerEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + logoutJwt.serialize()));
        assertEquals(401, headerEx.getHttpStatus());
        assertEquals("LOGOUT_TOKEN_NOT_ALLOWED", headerEx.getErrorCode());

        // 2. Logout token with standard JWT header typ but RFC 8962 events claim in payload
        String eventsOnlyLogoutJwt = signRsaToken(rsaKeyK1, logoutClaims);
        JwtValidationException eventsEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + eventsOnlyLogoutJwt));
        assertEquals(401, eventsEx.getHttpStatus());
        assertEquals("LOGOUT_TOKEN_NOT_ALLOWED", eventsEx.getErrorCode());

        // 3. Token with body typ=logout+jwt (case-insensitive)
        String bodyTypLogoutJwt = signRsaToken(rsaKeyK1, baseClaims(now)
                .claim("typ", "LOGOUT+JWT")
                .build());
        JwtValidationException bodyEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + bodyTypLogoutJwt));
        assertEquals(401, bodyEx.getHttpStatus());
        assertEquals("LOGOUT_TOKEN_NOT_ALLOWED", bodyEx.getErrorCode());
    }

    @Test
    void keyRotationRefreshesSingleFlightAndConcurrentUnknownKidFloodIsThrottled() throws Exception {
        AtomicInteger fetchCount = new AtomicInteger();
        AtomicReference<JWKSet> currentJwks = new AtomicReference<>(new JWKSet(rsaKeyK1.toPublicJWK()));
        JwksProvider provider = issuer -> {
            fetchCount.incrementAndGet();
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return currentJwks.get();
        };

        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);
        Instant now = clock.instant();

        // Warm cache with K1
        String k1Jwt = signRsaToken(rsaKeyK1, baseClaims(now).build());
        assertEquals("sub-nv-001", validator.validateAccessToken(k1Jwt).subject());
        assertEquals(1, fetchCount.get());

        // Rotate keys: K1 + K2
        currentJwks.set(new JWKSet(List.of(rsaKeyK1.toPublicJWK(), rsaKeyK2.toPublicJWK())));
        String k2Jwt = signRsaToken(rsaKeyK2, baseClaims(now).build());
        assertEquals("sub-nv-001", validator.validateAccessToken(k2Jwt).subject());
        assertEquals(2, fetchCount.get());
        // Old key K1 remains usable during overlap without extra fetch
        assertEquals("sub-nv-001", validator.validateAccessToken(k1Jwt).subject());
        assertEquals(2, fetchCount.get());

        // Advance past forced-refresh cooldown (30s)
        clock.advance(Duration.ofSeconds(31));
        Instant floodNow = clock.instant();
        RSAKey unknownKey = new RSAKeyGenerator(2048).keyID("K99").keyUse(KeyUse.SIGNATURE).generate();
        String unknownKidJwt = signRsaToken(unknownKey, baseClaims(floodNow).build());

        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                JwtValidationException ex = assertThrows(JwtValidationException.class,
                        () -> validator.validateAccessToken(unknownKidJwt));
                return ex.getHttpStatus();
            });
        }

        List<Future<Integer>> futures = new ArrayList<>();
        for (Callable<Integer> task : tasks) {
            futures.add(pool.submit(task));
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        for (Future<Integer> future : futures) {
            assertEquals(401, future.get(10, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        // 20 concurrent unknown kid=K99 requests must trigger AT MOST 1 JWKS fetch
        assertEquals(3, fetchCount.get());

        // Advance past 30s cooldown, still within 60s negative cache -> 0 extra fetches
        clock.advance(Duration.ofSeconds(35));
        String unknownKidLaterJwt = signRsaToken(unknownKey, baseClaims(clock.instant()).build());
        JwtValidationException negCachedEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(unknownKidLaterJwt));
        assertEquals(401, negCachedEx.getHttpStatus());
        assertEquals(3, fetchCount.get(), "Negative cache must suppress repeat unknown kid fetch");
    }

    @Test
    void jwksOutageAllowsStaleCachedKeyStillRejectsExpiredJwtAndFailsClosed503() throws Exception {
        AtomicBoolean jwksDown = new AtomicBoolean(false);
        JwksProvider provider = issuer -> {
            if (jwksDown.get()) {
                throw new IOException("Simulated JWKS endpoint outage");
            }
            return new JWKSet(rsaKeyK1.toPublicJWK());
        };
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);

        Instant t0 = clock.instant();
        // Warm cache at t=0 (TTL=30m -> expires at t=30m, staleWindow=30m -> stale until t=60m)
        String initialK1Jwt = signRsaToken(rsaKeyK1, baseClaims(t0)
                .expirationTime(Date.from(t0.plus(Duration.ofMinutes(40)))).build());
        assertNotNull(validator.validateAccessToken(initialK1Jwt));

        // Simulate JWKS outage
        jwksDown.set(true);

        // Advance to t=35m (past 30m TTL, within 30m staleWindow)
        clock.advance(Duration.ofMinutes(35));

        // Cached K1 with unexpired JWT succeeds within staleWindow
        VerifiedPrincipal stalePrincipal = validator.validateAccessToken(initialK1Jwt);
        assertEquals("sub-nv-001", stalePrincipal.subject());

        // Cached K1 with EXPIRED JWT must STILL fail with 401 (staleWindow never extends exp!)
        String expiredK1Jwt = signRsaToken(rsaKeyK1, baseClaims(t0)
                .expirationTime(Date.from(t0.plus(Duration.ofMinutes(34)))).build());
        JwtValidationException expiredEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(expiredK1Jwt));
        assertEquals(401, expiredEx.getHttpStatus());

        // Uncached K2 during JWKS outage fails closed with 503
        String uncachedK2Jwt = signRsaToken(rsaKeyK2, baseClaims(clock.instant())
                .expirationTime(Date.from(clock.instant().plus(Duration.ofMinutes(20)))).build());
        JwtValidationException uncachedEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(uncachedK2Jwt));
        assertEquals(503, uncachedEx.getHttpStatus());

        // Advance to t=65m (past staleWindow of 30m + 30m = 60m)
        clock.advance(Duration.ofMinutes(30));
        String longLivedK1Jwt = signRsaToken(rsaKeyK1, baseClaims(clock.instant())
                .expirationTime(Date.from(clock.instant().plus(Duration.ofMinutes(60)))).build());
        JwtValidationException staleExpiredEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken(longLivedK1Jwt));
        assertEquals(503, staleExpiredEx.getHttpStatus());
    }

    @Test
    void httpJwksProviderSupportsOidcDiscoveryAndFallbackAndRejectsCrossOriginJwksUri() throws Exception {
        String jwksJson = new JWKSet(rsaKeyK1.toPublicJWK()).toString();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + port;

        // Realm 1: OIDC discovery returns same-origin jwks_uri
        server.createContext("/realms/discovery/.well-known/openid-configuration", exchange -> {
            byte[] body = ("{\"jwks_uri\":\"" + baseUrl + "/realms/discovery/custom-jwks\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/realms/discovery/custom-jwks", exchange -> {
            byte[] body = jwksJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        // Realm 2: OIDC discovery returns cross-origin attacker jwks_uri -> must fall back to same-origin certs
        server.createContext("/realms/fallback/.well-known/openid-configuration", exchange -> {
            byte[] body = "{\"jwks_uri\":\"https://attacker.evil/jwks.json\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/realms/fallback/protocol/openid-connect/certs", exchange -> {
            byte[] body = jwksJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        server.start();
        try {
            JwksProvider httpProvider = JwksProvider.http(Duration.ofSeconds(5));
            JWKSet discovered = httpProvider.fetchJwks(baseUrl + "/realms/discovery");
            assertNotNull(discovered.getKeyByKeyId("K1"));

            JWKSet fallback = httpProvider.fetchJwks(baseUrl + "/realms/fallback");
            assertNotNull(fallback.getKeyByKeyId("K1"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void coldStartJwksOutageRespectsFailedRefreshCooldownAndFailsClosed503() throws Exception {
        AtomicInteger fetchCount = new AtomicInteger();
        AtomicBoolean jwksDown = new AtomicBoolean(true);
        JwksProvider provider = issuer -> {
            fetchCount.incrementAndGet();
            if (jwksDown.get()) {
                throw new IOException("Cold-start IdP outage");
            }
            return new JWKSet(rsaKeyK1.toPublicJWK());
        };
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);

        String k1Jwt = signRsaToken(rsaKeyK1, baseClaims(clock.instant()).build());

        // Multiple requests during cold-start outage within 30s cooldown must invoke fetchJwks ONLY ONCE
        for (int i = 0; i < 5; i++) {
            JwtValidationException ex = assertThrows(JwtValidationException.class,
                    () -> validator.validateAccessToken(k1Jwt));
            assertEquals(503, ex.getHttpStatus());
            clock.advance(Duration.ofSeconds(2));
        }
        assertEquals(1, fetchCount.get(), "Cold-start outage must enforce failed-refresh cooldown");

        // After cooldown elapses and IdP recovers, validation succeeds on next attempt
        clock.advance(Duration.ofSeconds(25));
        jwksDown.set(false);
        VerifiedPrincipal principal = validator.validateAccessToken(k1Jwt);
        assertEquals("sub-nv-001", principal.subject());
        assertEquals(2, fetchCount.get());
    }

    @Test
    void singleFlightWaitersDoNotHangWhenJwksProviderThrowsError() throws Exception {
        CountDownLatch leaderEntered = new CountDownLatch(1);
        CountDownLatch releaseLeader = new CountDownLatch(1);
        JwksProvider throwingProvider = issuer -> {
            leaderEntered.countDown();
            try {
                releaseLeader.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new AssertionError("Simulated fatal Error in JwksProvider");
        };
        JwksCacheService cacheService = new JwksCacheService(properties, throwingProvider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);

        String k1Jwt = signRsaToken(rsaKeyK1, baseClaims(clock.instant()).build());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Throwable> leaderFuture = pool.submit(() -> {
                try {
                    validator.validateAccessToken(k1Jwt);
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            assertTrue(leaderEntered.await(5, TimeUnit.SECONDS));

            Future<Throwable> waiterFuture = pool.submit(() -> {
                try {
                    validator.validateAccessToken(k1Jwt);
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });

            // Give waiter a moment to join inFlight, then release leader to throw Error
            Thread.sleep(50);
            releaseLeader.countDown();

            Throwable leaderErr = leaderFuture.get(5, TimeUnit.SECONDS);
            Throwable waiterErr = waiterFuture.get(5, TimeUnit.SECONDS);

            assertTrue(leaderErr instanceof AssertionError);
            assertTrue(waiterErr instanceof JwtValidationException);
            assertEquals(503, ((JwtValidationException) waiterErr).getHttpStatus());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void httpJwksProviderRetriesDiscoveryAfterTransientFailureAndHandlesHostEdgeCases() throws Exception {
        String k1Json = new JWKSet(rsaKeyK1.toPublicJWK()).toString();
        String k2Json = new JWKSet(rsaKeyK2.toPublicJWK()).toString();
        AtomicInteger discoveryCalls = new AtomicInteger();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + port;

        server.createContext("/realms/transient/.well-known/openid-configuration", exchange -> {
            int attempt = discoveryCalls.incrementAndGet();
            if (attempt == 1) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            byte[] body = ("{\"jwks_uri\":\"" + baseUrl + "/realms/transient/custom-keys\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/realms/transient/protocol/openid-connect/certs", exchange -> {
            byte[] body = k1Json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/realms/transient/custom-keys", exchange -> {
            byte[] body = k2Json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        server.start();
        try {
            JwksProvider httpProvider = JwksProvider.http(Duration.ofSeconds(5));
            String issuer = baseUrl + "/realms/transient";

            // Attempt 1: discovery fails transiently -> uses fallback certs (K1) without permanently caching fallback
            JWKSet first = httpProvider.fetchJwks(issuer);
            assertNotNull(first.getKeyByKeyId("K1"));
            assertEquals(1, discoveryCalls.get());

            // Attempt 2: discovery recovers -> discovers custom-keys (K2) and caches it
            JWKSet second = httpProvider.fetchJwks(issuer);
            assertNotNull(second.getKeyByKeyId("K2"));
            assertEquals(2, discoveryCalls.get());

            // Attempt 3: uses cached discovered URI -> no additional discovery call
            JWKSet third = httpProvider.fetchJwks(issuer);
            assertNotNull(third.getKeyByKeyId("K2"));
            assertEquals(2, discoveryCalls.get());
        } finally {
            server.stop(0);
        }

        // Verify isSameOrigin handles case-insensitive scheme/host and null-host URIs safely
        assertTrue(JwksProvider.HttpJwksProvider.isSameOrigin(
                URI.create("https://login.sso.local/realms/cty-b"),
                URI.create("HTTPS://LOGIN.SSO.LOCAL:443/realms/cty-b/certs")));
        assertFalse(JwksProvider.HttpJwksProvider.isSameOrigin(
                URI.create("https://login.sso.local/realms/cty-b"),
                URI.create("http:///protocol/openid-connect/certs")));
        assertFalse(JwksProvider.HttpJwksProvider.isSameOrigin(
                URI.create("https://login.sso.local/realms/cty-b"),
                URI.create("file:///etc/passwd")));
        assertFalse(JwksProvider.HttpJwksProvider.isSameOrigin(
                URI.create("http:///no-host"),
                URI.create("http:///no-host")));
    }

    @Test
    void unknownKidNegativeCacheBoundedAt1000Entries() throws Exception {
        properties.setJwksForceRefreshCooldown(Duration.ZERO);
        properties.setJwksNegativeCacheTtl(Duration.ofMinutes(10));
        JwksProvider provider = issuer -> new JWKSet(rsaKeyK1.toPublicJWK());
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);

        // Warm cache with K1
        assertNotNull(cacheService.resolveKey(TRUSTED_ISSUER, "K1"));

        // Flood 1,500 distinct unknown kids; negative cache must stay strictly <= 1,000
        for (int i = 0; i < 1_500; i++) {
            String unknownKid = "unknown-kid-" + i;
            JwtValidationException ex = assertThrows(JwtValidationException.class,
                    () -> cacheService.resolveKey(TRUSTED_ISSUER, unknownKid));
            assertEquals(401, ex.getHttpStatus());
            assertEquals("UNKNOWN_KID", ex.getErrorCode());
            clock.advance(Duration.ofMillis(1));
        }

        assertEquals(JwksCacheService.MAX_NEGATIVE_CACHE_ENTRIES, cacheService.getNegativeCacheSize(TRUSTED_ISSUER));
        assertTrue(cacheService.getNegativeCacheSize(TRUSTED_ISSUER) <= 1_000);
    }

    @Test
    void jwkAlgMismatchRejectedWith401() throws Exception {
        RSAKey rs512DeclaredKey = new RSAKeyGenerator(2048)
                .keyID("K-RS512")
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS512)
                .generate();
        JwksProvider provider = issuer -> new JWKSet(rs512DeclaredKey.toPublicJWK());
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);

        // Sign a JWT with header alg=RS256 referencing a JWK that explicitly declares alg=RS512
        String jwt = signRsaToken(rs512DeclaredKey, baseClaims(clock.instant()).build());
        JwtValidationException ex = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + jwt));
        assertEquals(401, ex.getHttpStatus());
        assertEquals("ALG_MISMATCH", ex.getErrorCode());
    }

    private JWTClaimsSet.Builder baseClaims(Instant now) {
        return new JWTClaimsSet.Builder()
                .issuer(TRUSTED_ISSUER)
                .subject("sub-nv-001")
                .audience(CRM_AUDIENCE)
                .issueTime(Date.from(now.minusSeconds(5)))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .jwtID("jti-base")
                .claim("sid", "sid-base")
                .claim("typ", "Bearer");
    }

    private String signRsaToken(RSAKey key, JWTClaimsSet claims) throws Exception {
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(key.getKeyID())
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
