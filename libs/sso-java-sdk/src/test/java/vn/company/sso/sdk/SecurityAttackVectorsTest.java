package vn.company.sso.sdk;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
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
import vn.company.sso.sdk.lifecycle.BackchannelLogoutVerifier;
import vn.company.sso.sdk.lifecycle.InMemoryReplayGuard;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Comprehensive adversarial security test suite covering all 13 JWT, JWKS, and
 * RFC 8962 Back-Channel Logout attack vectors against {@link OfflineJwtValidator},
 * {@link JwksCacheService}, and {@link BackchannelLogoutVerifier}.
 */
class SecurityAttackVectorsTest {

    private static final String CTY_B_ISSUER = "https://login.sso.local/realms/cty-b";
    private static final String PLATFORM_ISSUER = "https://login.sso.local/realms/platform";
    private static final String DEMO_CRM_AUD = "demo-crm";
    private static final String QSYSTEM_AUD = "qsystem-pilot";
    private static final String BACKCHANNEL_LOGOUT_EVENT =
            "http://schemas.openid.net/event/backchannel-logout";

    private static RSAKey rsaKeyK1;
    private static RSAKey attackerRsaKey;
    private static RSAKey rs384DeclaredKey;

    private MutableClock clock;
    private SsoSdkProperties properties;

    @BeforeAll
    static void generateKeys() throws Exception {
        rsaKeyK1 = new RSAKeyGenerator(2048)
                .keyID("K1")
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .generate();
        attackerRsaKey = new RSAKeyGenerator(2048)
                .keyID("K1")
                .keyUse(KeyUse.SIGNATURE)
                .generate();
        rs384DeclaredKey = new RSAKeyGenerator(2048)
                .keyID("K-RS384")
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS384)
                .generate();
    }

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-23T08:00:00Z"));
        properties = new SsoSdkProperties();
        properties.setTrustedIssuers(Set.of(CTY_B_ISSUER));
        properties.setExpectedAudience(DEMO_CRM_AUD);
        properties.setClockSkew(Duration.ofSeconds(30));
        properties.setJwksCacheTtl(Duration.ofMinutes(30));
        properties.setJwksStaleWindow(Duration.ofMinutes(30));
        properties.setJwksForceRefreshCooldown(Duration.ofSeconds(30));
        properties.setJwksNegativeCacheTtl(Duration.ofSeconds(60));
    }

    // Vector 1: alg=none unsigned JWT -> 401
    @Test
    void vector01_algNoneUnsignedJwtRejectedWith401() {
        OfflineJwtValidator validator = createValidator(issuer -> new JWKSet(rsaKeyK1.toPublicJWK()));
        PlainJWT unsignedJwt = new PlainJWT(new PlainHeader.Builder().build(), baseClaims(clock.instant()).build());

        JwtValidationException ex = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + unsignedJwt.serialize()));
        assertEquals(401, ex.getHttpStatus());
    }

    // Vector 2: HS256 symmetric algorithm confusion signed using RSA public key DER bytes -> 401
    @Test
    void vector02_hs256AlgorithmConfusionUsingRsaPublicKeyDerBytesRejectedWith401() throws Exception {
        OfflineJwtValidator validator = createValidator(issuer -> new JWKSet(rsaKeyK1.toPublicJWK()));
        byte[] rsaPublicKeyDer = rsaKeyK1.toRSAPublicKey().getEncoded();

        SignedJWT hs256ConfusionJwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("K1").build(),
                baseClaims(clock.instant()).build()
        );
        hs256ConfusionJwt.sign(new MACSigner(rsaPublicKeyDer));

        JwtValidationException ex = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + hs256ConfusionJwt.serialize()));
        assertEquals(401, ex.getHttpStatus());
        assertEquals("DISALLOWED_ALGORITHM", ex.getErrorCode());
    }

    // Vector 3: Tampered payload with original RS256 signature -> 401
    @Test
    void vector03_tamperedPayloadWithOriginalRs256SignatureRejectedWith401() throws Exception {
        OfflineJwtValidator validator = createValidator(issuer -> new JWKSet(rsaKeyK1.toPublicJWK()));
        String validToken = signRsa(rsaKeyK1, baseClaims(clock.instant()).subject("sub-victim").build());

        String[] parts = validToken.split("\\.");
        assertEquals(3, parts.length);
        String tamperedPayloadJson = baseClaims(clock.instant())
                .subject("sub-admin-escalated")
                .build()
                .toString();
        String tamperedPayloadB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(tamperedPayloadJson.getBytes(StandardCharsets.UTF_8));
        String tamperedToken = parts[0] + "." + tamperedPayloadB64 + "." + parts[2];

        JwtValidationException ex = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + tamperedToken));
        assertEquals(401, ex.getHttpStatus());
        assertEquals("INVALID_SIGNATURE", ex.getErrorCode());
    }

    // Vector 4: jku and x5u headers pointing to evil.attacker.invalid -> 401 and 0 calls to attacker host
    @Test
    void vector04_jkuAndX5uHeadersIgnoredAndNeverDereferenced() throws Exception {
        List<String> requestedIssuers = new CopyOnWriteArrayList<>();
        JwksProvider provider = issuer -> {
            requestedIssuers.add(issuer);
            return new JWKSet(rsaKeyK1.toPublicJWK());
        };
        OfflineJwtValidator validator = createValidator(provider);
        Instant now = clock.instant();

        SignedJWT jkuAttack = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID("K1")
                        .jwkURL(URI.create("https://evil.attacker.invalid/jwks.json"))
                        .build(),
                baseClaims(now).build()
        );
        jkuAttack.sign(new RSASSASigner(attackerRsaKey));

        JwtValidationException jkuEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + jkuAttack.serialize()));
        assertEquals(401, jkuEx.getHttpStatus());

        SignedJWT x5uAttack = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID("K1")
                        .x509CertURL(URI.create("https://evil.attacker.invalid/jwks.json"))
                        .build(),
                baseClaims(now).build()
        );
        x5uAttack.sign(new RSASSASigner(attackerRsaKey));

        JwtValidationException x5uEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + x5uAttack.serialize()));
        assertEquals(401, x5uEx.getHttpStatus());

        assertFalse(requestedIssuers.stream().anyMatch(u -> u.contains("evil.attacker.invalid")),
                "Validator MUST make 0 calls to evil.attacker.invalid");
        assertTrue(requestedIssuers.stream().allMatch(CTY_B_ISSUER::equals));
    }

    // Vector 5: Untrusted iss (platform when only cty-b trusted) -> 401 UNTRUSTED_ISSUER
    @Test
    void vector05_untrustedIssuerPlatformRejectedWith401UntrustedIssuer() throws Exception {
        AtomicInteger fetchCount = new AtomicInteger();
        OfflineJwtValidator validator = createValidator(issuer -> {
            fetchCount.incrementAndGet();
            return new JWKSet(rsaKeyK1.toPublicJWK());
        });

        String platformJwt = signRsa(rsaKeyK1, baseClaims(clock.instant())
                .issuer(PLATFORM_ISSUER)
                .build());

        JwtValidationException ex = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + platformJwt));
        assertEquals(401, ex.getHttpStatus());
        assertEquals("UNTRUSTED_ISSUER", ex.getErrorCode());
        assertEquals(0, fetchCount.get(), "Untrusted issuer must never trigger JWKS fetch");
    }

    // Vector 6: Cross-app aud (qsystem-pilot token sent to demo-crm) -> 401 INVALID_AUDIENCE
    @Test
    void vector06_crossAppAudienceRejectedWith401InvalidAudience() throws Exception {
        OfflineJwtValidator validator = createValidator(issuer -> new JWKSet(rsaKeyK1.toPublicJWK()));
        String qsystemToken = signRsa(rsaKeyK1, baseClaims(clock.instant())
                .audience(QSYSTEM_AUD)
                .build());

        JwtValidationException ex = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + qsystemToken));
        assertEquals(401, ex.getHttpStatus());
        assertEquals("INVALID_AUDIENCE", ex.getErrorCode());
    }

    // Vector 7: ID Token (typ=ID and nonce claim) used as Bearer -> 401
    @Test
    void vector07_idTokenRejectedAsBearerWith401() throws Exception {
        OfflineJwtValidator validator = createValidator(issuer -> new JWKSet(rsaKeyK1.toPublicJWK()));
        Instant now = clock.instant();

        SignedJWT headerTypId = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID("K1")
                        .type(new JOSEObjectType("ID"))
                        .build(),
                baseClaims(now).claim("nonce", "oidc-nonce-1").build()
        );
        headerTypId.sign(new RSASSASigner(rsaKeyK1));
        JwtValidationException headerEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + headerTypId.serialize()));
        assertEquals(401, headerEx.getHttpStatus());

        String bodyTypId = signRsa(rsaKeyK1, baseClaims(now)
                .claim("typ", "ID")
                .build());
        assertEquals(401, assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + bodyTypId)).getHttpStatus());

        String nonceOnlyToken = signRsa(rsaKeyK1, baseClaims(now)
                .claim("nonce", "oidc-nonce-only")
                .build());
        assertEquals(401, assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + nonceOnlyToken)).getHttpStatus());
    }

    // Vector 8: RFC 8962 logout_token (typ=logout+jwt and events claim) used as Bearer -> 401 LOGOUT_TOKEN_NOT_ALLOWED
    @Test
    void vector08_backchannelLogoutTokenRejectedAsBearerWith401LogoutTokenNotAllowed() throws Exception {
        OfflineJwtValidator validator = createValidator(issuer -> new JWKSet(rsaKeyK1.toPublicJWK()));
        Instant now = clock.instant();

        SignedJWT fullLogoutJwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID("K1")
                        .type(new JOSEObjectType("logout+jwt"))
                        .build(),
                baseLogoutClaims(now).jwtID("jti-bcl-bearer-1").build()
        );
        fullLogoutJwt.sign(new RSASSASigner(rsaKeyK1));

        JwtValidationException ex1 = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + fullLogoutJwt.serialize()));
        assertEquals(401, ex1.getHttpStatus());
        assertEquals("LOGOUT_TOKEN_NOT_ALLOWED", ex1.getErrorCode());

        String eventsOnlyLogout = signRsa(rsaKeyK1, baseLogoutClaims(now).jwtID("jti-bcl-bearer-2").build());
        JwtValidationException ex2 = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + eventsOnlyLogout));
        assertEquals(401, ex2.getHttpStatus());
        assertEquals("LOGOUT_TOKEN_NOT_ALLOWED", ex2.getErrorCode());
    }

    // Vector 9: Expired exp (past clock skew) and future nbf -> 401
    @Test
    void vector09_expiredExpAndFutureNbfRejectedWith401() throws Exception {
        OfflineJwtValidator validator = createValidator(issuer -> new JWKSet(rsaKeyK1.toPublicJWK()));
        Instant now = clock.instant();

        String expiredJwt = signRsa(rsaKeyK1, baseClaims(now)
                .expirationTime(Date.from(now.minusSeconds(31)))
                .build());
        JwtValidationException expEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + expiredJwt));
        assertEquals(401, expEx.getHttpStatus());
        assertEquals("TOKEN_EXPIRED", expEx.getErrorCode());

        String futureNbfJwt = signRsa(rsaKeyK1, baseClaims(now)
                .notBeforeTime(Date.from(now.plusSeconds(31)))
                .build());
        JwtValidationException nbfEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + futureNbfJwt));
        assertEquals(401, nbfEx.getHttpStatus());
        assertEquals("TOKEN_NOT_YET_VALID", nbfEx.getErrorCode());
    }

    // Vector 10: JWK alg mismatch (RS384 JWK vs RS256 JWT) -> 401 ALG_MISMATCH
    @Test
    void vector10_jwkAlgMismatchRs384VsRs256RejectedWith401AlgMismatch() throws Exception {
        OfflineJwtValidator validator = createValidator(issuer -> new JWKSet(rs384DeclaredKey.toPublicJWK()));
        String jwt = signRsa(rs384DeclaredKey, baseClaims(clock.instant()).build());

        JwtValidationException ex = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + jwt));
        assertEquals(401, ex.getHttpStatus());
        assertEquals("ALG_MISMATCH", ex.getErrorCode());
    }

    // Vector 11: 2,000 random unknown-kid flood -> all 401, jwksFetchCount <= 1, negativeCacheSize <= 1000
    @Test
    void vector11_twoThousandRandomUnknownKidFloodThrottledAndNegativeCacheBounded() throws Exception {
        AtomicInteger fetchCount = new AtomicInteger();
        JwksProvider provider = issuer -> {
            fetchCount.incrementAndGet();
            return new JWKSet(rsaKeyK1.toPublicJWK());
        };
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        OfflineJwtValidator validator = new OfflineJwtValidator(properties, cacheService, clock);

        // Warm cache with valid K1, then reset counter to measure flood impact specifically
        String warmToken = signRsa(rsaKeyK1, baseClaims(clock.instant()).build());
        assertNotNull(validator.validateAccessToken(warmToken));
        fetchCount.set(0);

        Instant now = clock.instant();
        JWTClaimsSet claims = baseClaims(now).build();
        for (int i = 0; i < 2_000; i++) {
            String randomKid = "flood-" + i + "-" + UUID.randomUUID().toString().substring(0, 8);
            SignedJWT unknownJwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(randomKid).build(),
                    claims
            );
            unknownJwt.sign(new RSASSASigner(rsaKeyK1));

            JwtValidationException ex = assertThrows(JwtValidationException.class,
                    () -> validator.validateAccessToken("Bearer " + unknownJwt.serialize()));
            assertEquals(401, ex.getHttpStatus());
        }

        assertTrue(fetchCount.get() <= 1,
                "2,000 unknown-kid flood must trigger at most 1 JWKS fetch, got " + fetchCount.get());
        assertTrue(cacheService.getNegativeCacheSize(CTY_B_ISSUER) <= 1_000,
                "Negative cache must stay bounded <= 1,000, got " + cacheService.getNegativeCacheSize(CTY_B_ISSUER));

        // Also verify negative cache upper bound when cooldown is disabled and all 2,000 distinct kids insert into negativeCache
        SsoSdkProperties zeroCooldownProps = new SsoSdkProperties();
        zeroCooldownProps.setTrustedIssuers(Set.of(CTY_B_ISSUER));
        zeroCooldownProps.setExpectedAudience(DEMO_CRM_AUD);
        zeroCooldownProps.setJwksForceRefreshCooldown(Duration.ZERO);
        zeroCooldownProps.setJwksNegativeCacheTtl(Duration.ofMinutes(10));
        JwksCacheService boundedCache = new JwksCacheService(zeroCooldownProps,
                issuer -> new JWKSet(rsaKeyK1.toPublicJWK()), clock);
        assertNotNull(boundedCache.resolveKey(CTY_B_ISSUER, "K1"));
        for (int i = 0; i < 2_000; i++) {
            String kid = "neg-bound-" + i;
            JwtValidationException ex = assertThrows(JwtValidationException.class,
                    () -> boundedCache.resolveKey(CTY_B_ISSUER, kid));
            assertEquals(401, ex.getHttpStatus());
            clock.advance(Duration.ofMillis(1));
        }
        assertTrue(boundedCache.getNegativeCacheSize(CTY_B_ISSUER) <= 1_000,
                "Negative cache must never exceed 1,000 entries");
    }

    // Vector 12: BCL forgery matrix (missing events, nonce present, wrong aud, wrong iss, expired iat, jti replay) -> all 400
    @Test
    void vector12_bclForgeryMatrixRejectedWith400() throws Exception {
        JwksCacheService jwksCache = new JwksCacheService(properties,
                issuer -> new JWKSet(rsaKeyK1.toPublicJWK()), clock);
        InMemoryReplayGuard replayGuard = new InMemoryReplayGuard(clock);
        BackchannelLogoutVerifier verifier = new BackchannelLogoutVerifier(properties, jwksCache, replayGuard, clock);
        Instant now = clock.instant();

        // 12a. Missing events
        String missingEvents = signRsa(rsaKeyK1, new JWTClaimsSet.Builder()
                .issuer(CTY_B_ISSUER)
                .audience(DEMO_CRM_AUD)
                .subject("sub-1")
                .issueTime(Date.from(now))
                .jwtID("bcl-missing-events")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(missingEvents)).getHttpStatus());

        // 12b. nonce present
        String noncePresent = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .jwtID("bcl-nonce")
                .claim("nonce", "id-token-nonce")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(noncePresent)).getHttpStatus());

        // 12c. Wrong aud
        String wrongAud = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .audience(QSYSTEM_AUD)
                .jwtID("bcl-wrong-aud")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(wrongAud)).getHttpStatus());

        // 12d. Wrong iss
        String wrongIss = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .issuer(PLATFORM_ISSUER)
                .jwtID("bcl-wrong-iss")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(wrongIss)).getHttpStatus());

        // 12e. Expired iat (older than logoutTokenMaxAge + clockSkew)
        Duration tooOld = properties.getLogoutTokenMaxAge().plus(properties.getClockSkew()).plusSeconds(5);
        String expiredIat = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .issueTime(Date.from(now.minus(tooOld)))
                .jwtID("bcl-expired-iat")
                .build());
        assertEquals(400, assertThrows(JwtValidationException.class,
                () -> verifier.verify(expiredIat)).getHttpStatus());

        // 12f. jti replay -> first succeeds, replay fails with 400
        String validLogout = signRsa(rsaKeyK1, baseLogoutClaims(now)
                .jwtID("bcl-replay-jti")
                .build());
        assertEquals("bcl-replay-jti", verifier.verify(validLogout).jti());
        JwtValidationException replayEx = assertThrows(JwtValidationException.class,
                () -> verifier.verify(validLogout));
        assertEquals(400, replayEx.getHttpStatus());
        assertEquals("LOGOUT_TOKEN_REPLAY", replayEx.getErrorCode());
    }

    // Vector 13: JWKS outage beyond staleWindow -> 503 (fail-closed)
    @Test
    void vector13_jwksOutageBeyondStaleWindowFailsClosedWith503() throws Exception {
        AtomicBoolean jwksDown = new AtomicBoolean(false);
        JwksProvider provider = issuer -> {
            if (jwksDown.get()) {
                throw new IOException("Simulated Keycloak JWKS outage");
            }
            return new JWKSet(rsaKeyK1.toPublicJWK());
        };
        OfflineJwtValidator validator = createValidator(provider);

        // Warm cache at t=0 (TTL=30m, staleWindow=30m => stale until t=60m)
        Instant t0 = clock.instant();
        String token = signRsa(rsaKeyK1, baseClaims(t0)
                .expirationTime(Date.from(t0.plus(Duration.ofHours(2))))
                .build());
        assertNotNull(validator.validateAccessToken("Bearer " + token));

        // Outage begins and time advances past TTL + staleWindow (t=65m)
        jwksDown.set(true);
        clock.advance(Duration.ofMinutes(65));

        JwtValidationException outageEx = assertThrows(JwtValidationException.class,
                () -> validator.validateAccessToken("Bearer " + token));
        assertEquals(503, outageEx.getHttpStatus());
        assertEquals("JWKS_UNAVAILABLE", outageEx.getErrorCode());
    }

    private OfflineJwtValidator createValidator(JwksProvider provider) {
        JwksCacheService cacheService = new JwksCacheService(properties, provider, clock);
        return new OfflineJwtValidator(properties, cacheService, clock);
    }

    private JWTClaimsSet.Builder baseClaims(Instant now) {
        return new JWTClaimsSet.Builder()
                .issuer(CTY_B_ISSUER)
                .subject("sub-nv-attack-001")
                .audience(DEMO_CRM_AUD)
                .issueTime(Date.from(now.minusSeconds(5)))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .jwtID("jti-" + UUID.randomUUID())
                .claim("sid", "sid-attack-1")
                .claim("typ", "Bearer");
    }

    private JWTClaimsSet.Builder baseLogoutClaims(Instant now) {
        return new JWTClaimsSet.Builder()
                .issuer(CTY_B_ISSUER)
                .audience(DEMO_CRM_AUD)
                .subject("sub-nv-attack-001")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(120)))
                .claim("sid", "sid-attack-1")
                .claim("events", Map.of(BACKCHANNEL_LOGOUT_EVENT, Map.of()));
    }

    private String signRsa(RSAKey key, JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                claims
        );
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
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
