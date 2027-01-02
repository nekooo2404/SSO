package vn.company.sso.sdk.lifecycle;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.company.sso.sdk.config.SsoSdkProperties;
import vn.company.sso.sdk.jwt.JwksCacheService;
import vn.company.sso.sdk.jwt.JwtValidationException;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * RFC 8962 OpenID Connect Back-Channel Logout Token verifier.
 * <ul>
 *     <li>Verifies RS256/ES256 signature via {@link JwksCacheService} (strict trusted issuer allowlist).</li>
 *     <li>Validates {@code iss}, {@code aud}, {@code events["http://schemas.openid.net/event/backchannel-logout"]},
 *         absence of {@code nonce}, presence of {@code sub} or {@code sid}, {@code iat}/{@code exp} sanity,
 *         and {@code jti} replay protection via {@link ReplayGuard}.</li>
 *     <li>Returns HTTP 400 on malformed/invalid/replayed logout tokens and HTTP 503 on JWKS outage.</li>
 *     <li>Logout verification strictly terminates sessions and NEVER deletes local business grants.</li>
 * </ul>
 */
public class BackchannelLogoutVerifier {

    private static final Logger log = LoggerFactory.getLogger(BackchannelLogoutVerifier.class);
    public static final String BACKCHANNEL_LOGOUT_EVENT =
            "http://schemas.openid.net/event/backchannel-logout";

    private final SsoSdkProperties properties;
    private final JwksCacheService jwksCacheService;
    private final ReplayGuard replayGuard;
    private final String expectedClientId;
    private final Clock clock;

    public BackchannelLogoutVerifier(
            SsoSdkProperties properties,
            JwksCacheService jwksCacheService,
            ReplayGuard replayGuard
    ) {
        this(properties, jwksCacheService, replayGuard,
                Objects.requireNonNull(properties, "properties must not be null").getExpectedAudience(),
                Clock.systemUTC());
    }

    public BackchannelLogoutVerifier(
            SsoSdkProperties properties,
            JwksCacheService jwksCacheService,
            ReplayGuard replayGuard,
            Clock clock
    ) {
        this(properties, jwksCacheService, replayGuard,
                Objects.requireNonNull(properties, "properties must not be null").getExpectedAudience(),
                clock);
    }

    public BackchannelLogoutVerifier(
            SsoSdkProperties properties,
            JwksCacheService jwksCacheService,
            ReplayGuard replayGuard,
            String expectedClientId,
            Clock clock
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.jwksCacheService = Objects.requireNonNull(jwksCacheService, "jwksCacheService must not be null");
        this.replayGuard = Objects.requireNonNull(replayGuard, "replayGuard must not be null");
        this.expectedClientId = expectedClientId == null ? null : expectedClientId.trim();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Verifies an RFC 8962 Back-Channel Logout Token.
     *
     * @throws JwtValidationException with HTTP 400 on invalid/replayed logout token, or HTTP 503 on JWKS outage
     */
    public BackchannelLogoutClaims verify(String logoutToken) {
        if (logoutToken == null || logoutToken.isBlank()) {
            throw new JwtValidationException(400, "MISSING_LOGOUT_TOKEN", "logout_token parameter is missing");
        }

        SignedJWT signedJwt = parseSignedJwt(logoutToken.trim());
        JWSHeader header = signedJwt.getHeader();

        // 1. Strict asymmetric algorithm allowlist (RS256/ES256 only; never alg=none)
        JWSAlgorithm algorithm = header.getAlgorithm();
        if (algorithm == null
                || "none".equalsIgnoreCase(algorithm.getName())
                || !SsoSdkProperties.HARD_ALLOWED_ALGORITHMS.contains(algorithm.getName())
                || !properties.getAllowedAlgorithms().contains(algorithm.getName())) {
            throw new JwtValidationException(400, "DISALLOWED_ALGORITHM",
                    "Logout token algorithm is not permitted: " + algorithm);
        }

        if (header.getJWKURL() != null || header.getX509CertURL() != null) {
            log.warn("Ignoring untrusted jku/x5u header in incoming back-channel logout token");
        }

        JWTClaimsSet claims;
        try {
            claims = signedJwt.getJWTClaimsSet();
        } catch (ParseException e) {
            throw new JwtValidationException(400, "MALFORMED_CLAIMS", "Failed to parse logout token claims", e);
        }

        // 2. RFC 8962: nonce MUST NOT be present (prevents ID token confusion)
        if (claims.getClaims().containsKey("nonce")) {
            throw new JwtValidationException(400, "NONCE_NOT_ALLOWED",
                    "Back-channel logout token must not contain a nonce claim");
        }

        // 3. RFC 8962: events MUST contain {"http://schemas.openid.net/event/backchannel-logout": {}}
        if (!hasValidLogoutEvent(claims)) {
            throw new JwtValidationException(400, "INVALID_LOGOUT_EVENTS",
                    "Back-channel logout token is missing required events claim");
        }

        // 4. Verify trusted issuer allowlist
        String issuer = claims.getIssuer();
        if (issuer == null || issuer.isBlank() || !properties.getTrustedIssuers().contains(issuer)) {
            throw new JwtValidationException(400, "UNTRUSTED_ISSUER",
                    "Logout token issuer is not trusted: " + issuer);
        }

        // 5. Verify audience contains expected clientId
        String targetClientId = (expectedClientId != null && !expectedClientId.isBlank())
                ? expectedClientId
                : properties.getExpectedAudience();
        List<String> audiences = claims.getAudience();
        if (targetClientId == null || targetClientId.isBlank()
                || audiences == null || !audiences.contains(targetClientId)) {
            throw new JwtValidationException(400, "INVALID_AUDIENCE",
                    "Logout token audience does not contain expected clientId");
        }

        // 6. RFC 8962: at least one of sub or sid MUST be present
        String subject = blankToNull(claims.getSubject());
        String sessionId = extractStringClaim(claims, "sid");
        if (subject == null && sessionId == null) {
            throw new JwtValidationException(400, "MISSING_SUBJECT_AND_SID",
                    "Back-channel logout token must contain sub or sid claim");
        }

        // 7. RFC 8962: jti MUST be present for replay protection
        String jti = blankToNull(claims.getJWTID());
        if (jti == null) {
            throw new JwtValidationException(400, "MISSING_JTI",
                    "Back-channel logout token is missing required jti claim");
        }

        // 8. Validate iat (required) and exp (optional per RFC 8962) with clock skew
        Instant now = clock.instant();
        Duration skew = properties.getClockSkew();
        Duration maxAge = properties.getLogoutTokenMaxAge();

        Date iatDate = claims.getIssueTime();
        if (iatDate == null) {
            throw new JwtValidationException(400, "MISSING_IAT",
                    "Back-channel logout token is missing required iat claim");
        }
        Instant issuedAt = iatDate.toInstant();
        if (issuedAt.isAfter(now.plus(skew))) {
            throw new JwtValidationException(400, "INVALID_IAT",
                    "Back-channel logout token iat claim is in the future");
        }
        if (!now.isBefore(issuedAt.plus(maxAge).plus(skew))) {
            throw new JwtValidationException(400, "LOGOUT_TOKEN_TOO_OLD",
                    "Back-channel logout token iat exceeds maximum allowed age");
        }

        Instant expiresAt = null;
        Date expDate = claims.getExpirationTime();
        if (expDate != null) {
            expiresAt = expDate.toInstant();
            if (expiresAt.isBefore(issuedAt)) {
                throw new JwtValidationException(400, "INVALID_EXP",
                        "Back-channel logout token exp precedes iat");
            }
            if (!now.isBefore(expiresAt.plus(skew))) {
                throw new JwtValidationException(400, "LOGOUT_TOKEN_EXPIRED",
                        "Back-channel logout token has expired");
            }
        }

        // 9. Resolve signing key via trusted issuer JWKS cache (preserve 503 on outage, translate 401 -> 400)
        JWK signingKey;
        try {
            signingKey = jwksCacheService.resolveKey(issuer, header.getKeyID());
        } catch (JwtValidationException ex) {
            if (ex.getHttpStatus() == 503) {
                throw ex;
            }
            throw new JwtValidationException(400, ex.getErrorCode(), ex.getMessage(), ex);
        }

        // 10. Verify JWK alg compatibility & cryptographic signature BEFORE consuming jti so forged tokens cannot pollute ReplayGuard
        if (signingKey.getAlgorithm() != null && !algorithm.equals(signingKey.getAlgorithm())) {
            throw new JwtValidationException(400, "ALGORITHM_MISMATCH",
                    "Logout token alg " + algorithm.getName() + " does not match JWK alg " + signingKey.getAlgorithm().getName());
        }
        verifySignature(signedJwt, algorithm, signingKey);

        // 11. Enforce jti replay protection
        Instant candidateExpiry = (expiresAt != null ? expiresAt : issuedAt.plus(maxAge)).plus(skew);
        Instant replayExpiresAt = candidateExpiry.isAfter(now) ? candidateExpiry : now.plusSeconds(1);
        if (!replayGuard.tryConsume(jti, replayExpiresAt)) {
            throw new JwtValidationException(400, "LOGOUT_TOKEN_REPLAY",
                    "Back-channel logout token jti has already been processed");
        }

        return new BackchannelLogoutClaims(issuer, subject, sessionId, jti, issuedAt);
    }

    private static SignedJWT parseSignedJwt(String rawToken) {
        try {
            JWT parsed = JWTParser.parse(rawToken);
            if (!(parsed instanceof SignedJWT signedJwt)) {
                throw new JwtValidationException(400, "UNSUPPORTED_TOKEN_TYPE",
                        "Back-channel logout token must be a signed JWS");
            }
            return signedJwt;
        } catch (ParseException e) {
            throw new JwtValidationException(400, "MALFORMED_TOKEN", "Malformed back-channel logout token", e);
        }
    }

    private static boolean hasValidLogoutEvent(JWTClaimsSet claims) {
        Object eventsObj = claims.getClaim("events");
        if (!(eventsObj instanceof Map<?, ?> eventsMap)) {
            return false;
        }
        if (!eventsMap.containsKey(BACKCHANNEL_LOGOUT_EVENT)) {
            return false;
        }
        Object eventBody = eventsMap.get(BACKCHANNEL_LOGOUT_EVENT);
        return eventBody instanceof Map<?, ?>;
    }

    private static void verifySignature(SignedJWT signedJwt, JWSAlgorithm algorithm, JWK jwk) {
        try {
            JWSVerifier verifier;
            if (JWSAlgorithm.RS256.equals(algorithm) && jwk instanceof RSAKey rsaKey) {
                verifier = new RSASSAVerifier(rsaKey.toRSAPublicKey());
            } else if (JWSAlgorithm.ES256.equals(algorithm) && jwk instanceof ECKey ecKey) {
                verifier = new ECDSAVerifier(ecKey.toECPublicKey());
            } else {
                throw new JwtValidationException(400, "KEY_ALGORITHM_MISMATCH",
                        "Resolved JWK type " + jwk.getKeyType() + " does not match logout token alg " + algorithm);
            }
            if (!signedJwt.verify(verifier)) {
                throw new JwtValidationException(400, "INVALID_SIGNATURE",
                        "Back-channel logout token signature verification failed");
            }
        } catch (JwtValidationException e) {
            throw e;
        } catch (JOSEException e) {
            throw new JwtValidationException(400, "INVALID_SIGNATURE",
                    "Back-channel logout token signature verification error", e);
        }
    }

    private static String extractStringClaim(JWTClaimsSet claims, String name) {
        Object value = claims.getClaim(name);
        return value instanceof String s ? blankToNull(s) : null;
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
