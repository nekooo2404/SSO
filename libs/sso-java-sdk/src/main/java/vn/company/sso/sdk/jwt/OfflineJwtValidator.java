package vn.company.sso.sdk.jwt;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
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

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Objects;

/**
 * Strictly offline Access Token validator using cached JWKS keys only.
 * Never calls SSO introspection, UserInfo, or Admin API on request paths, and never trusts
 * {@code jku}/{@code x5u} headers inside JWTs.
 */
public class OfflineJwtValidator {

    private static final Logger log = LoggerFactory.getLogger(OfflineJwtValidator.class);

    private final SsoSdkProperties properties;
    private final JwksCacheService jwksCacheService;
    private final Clock clock;

    public OfflineJwtValidator(SsoSdkProperties properties, JwksCacheService jwksCacheService) {
        this(properties, jwksCacheService, Clock.systemUTC());
    }

    public OfflineJwtValidator(SsoSdkProperties properties, JwksCacheService jwksCacheService, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.jwksCacheService = Objects.requireNonNull(jwksCacheService, "jwksCacheService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Validates an OAuth2/OIDC Access Token offline.
     *
     * @param bearerToken raw JWT or {@code "Bearer <jwt>"} header value
     * @return immutable {@link VerifiedPrincipal}
     * @throws JwtValidationException 401 on invalid/rejected token, 503 on JWKS outage fail-closed
     */
    public VerifiedPrincipal validateAccessToken(String bearerToken) {
        String rawToken = stripBearerPrefix(bearerToken);
        SignedJWT signedJwt = parseSignedJwt(rawToken);
        JWSHeader header = signedJwt.getHeader();

        // 1. Enforce strict asymmetric algorithm allowlist (RS256, ES256 only; never alg=none)
        JWSAlgorithm algorithm = header.getAlgorithm();
        if (algorithm == null
                || "none".equalsIgnoreCase(algorithm.getName())
                || !SsoSdkProperties.HARD_ALLOWED_ALGORITHMS.contains(algorithm.getName())
                || !properties.getAllowedAlgorithms().contains(algorithm.getName())) {
            throw new JwtValidationException(401, "DISALLOWED_ALGORITHM",
                    "JWT algorithm is not permitted: " + algorithm);
        }

        // Ignore/warn on untrusted header key-location parameters (never dereferenced)
        if (header.getJWKURL() != null || header.getX509CertURL() != null) {
            log.warn("Ignoring untrusted jku/x5u header in incoming JWT");
        }

        // 2. Reject ID Tokens and Back-Channel Logout Tokens presented via header typ
        JOSEObjectType headerTyp = header.getType();
        if (headerTyp != null) {
            if ("ID".equalsIgnoreCase(headerTyp.getType())) {
                throw new JwtValidationException(401, "ID_TOKEN_NOT_ALLOWED",
                        "ID Tokens are not accepted as API Bearer Access Tokens");
            }
            if ("logout+jwt".equalsIgnoreCase(headerTyp.getType())) {
                throw new JwtValidationException(401, "LOGOUT_TOKEN_NOT_ALLOWED",
                        "Back-Channel Logout tokens (typ=logout+jwt) are not accepted as API Bearer Access Tokens");
            }
        }

        JWTClaimsSet claims;
        try {
            claims = signedJwt.getJWTClaimsSet();
        } catch (ParseException e) {
            throw new JwtValidationException(401, "MALFORMED_CLAIMS", "Failed to parse JWT claims", e);
        }

        // 3. Reject ID Tokens and Logout Tokens presented via body typ, OIDC nonce, or RFC 8417/8962 events claim
        Object bodyTyp = claims.getClaim("typ");
        if (bodyTyp instanceof String typStr) {
            if ("ID".equalsIgnoreCase(typStr)) {
                throw new JwtValidationException(401, "ID_TOKEN_NOT_ALLOWED",
                        "ID Tokens (typ=ID) are not accepted as API Bearer Access Tokens");
            }
            if ("logout+jwt".equalsIgnoreCase(typStr)) {
                throw new JwtValidationException(401, "LOGOUT_TOKEN_NOT_ALLOWED",
                        "Back-Channel Logout tokens (typ=logout+jwt) are not accepted as API Bearer Access Tokens");
            }
        }
        if (claims.getClaims().containsKey("nonce")) {
            throw new JwtValidationException(401, "ID_TOKEN_NOT_ALLOWED",
                    "Tokens containing OIDC nonce claim are not accepted as API Bearer Access Tokens");
        }
        if (claims.getClaims().containsKey("events")) {
            throw new JwtValidationException(401, "LOGOUT_TOKEN_NOT_ALLOWED",
                    "Tokens containing OIDC/RFC 8417 events claim are not accepted as API Bearer Access Tokens");
        }

        // 4. Verify trusted issuer
        String issuer = claims.getIssuer();
        if (issuer == null || issuer.isBlank() || !properties.getTrustedIssuers().contains(issuer)) {
            throw new JwtValidationException(401, "UNTRUSTED_ISSUER",
                    "JWT issuer is not trusted: " + issuer);
        }

        // 5. Verify required audience isolation
        String expectedAudience = properties.getExpectedAudience();
        List<String> audiences = claims.getAudience();
        if (expectedAudience == null || expectedAudience.isBlank()
                || audiences == null || !audiences.contains(expectedAudience)) {
            throw new JwtValidationException(401, "INVALID_AUDIENCE",
                    "JWT audience does not include expected audience: " + expectedAudience);
        }

        // 6. Verify subject presence
        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new JwtValidationException(401, "MISSING_SUBJECT", "JWT is missing required sub claim");
        }

        // 7. Verify time validity (exp required, nbf optional) with bounded clock skew
        Instant now = clock.instant();
        Duration skew = properties.getClockSkew();
        Date expDate = claims.getExpirationTime();
        if (expDate == null) {
            throw new JwtValidationException(401, "MISSING_EXP", "JWT is missing required exp claim");
        }
        Instant expiresAt = expDate.toInstant();
        if (!now.isBefore(expiresAt.plus(skew))) {
            throw new JwtValidationException(401, "TOKEN_EXPIRED", "JWT has expired");
        }
        Date nbfDate = claims.getNotBeforeTime();
        if (nbfDate != null) {
            Instant notBefore = nbfDate.toInstant();
            if (notBefore.isAfter(now.plus(skew))) {
                throw new JwtValidationException(401, "TOKEN_NOT_YET_VALID", "JWT nbf claim is in the future");
            }
        }

        // 8. Resolve signing key strictly from trusted issuer JWKS cache
        JWK signingKey = jwksCacheService.resolveKey(issuer, header.getKeyID());

        // 9. Enforce JWK algorithm match when JWK declares an explicit alg
        if (signingKey.getAlgorithm() != null && !signingKey.getAlgorithm().equals(header.getAlgorithm())) {
            throw new JwtValidationException(401, "ALG_MISMATCH",
                    "JWT header algorithm " + header.getAlgorithm()
                            + " does not match JWK algorithm " + signingKey.getAlgorithm());
        }

        // 10. Verify cryptographic signature
        verifySignature(signedJwt, algorithm, signingKey);

        Instant issuedAt = claims.getIssueTime() != null ? claims.getIssueTime().toInstant() : null;
        Instant authTime = extractAuthTime(claims);
        String sessionId = extractStringClaim(claims, "sid");

        return new VerifiedPrincipal(
                issuer,
                subject,
                sessionId,
                audiences,
                issuedAt,
                expiresAt,
                claims.getJWTID(),
                authTime
        );
    }

    private static String stripBearerPrefix(String bearerToken) {
        if (bearerToken == null || bearerToken.isBlank()) {
            throw new JwtValidationException(401, "MISSING_TOKEN", "Authorization bearer token is missing");
        }
        String trimmed = bearerToken.trim();
        if (trimmed.length() >= 7 && trimmed.substring(0, 7).equalsIgnoreCase("Bearer ")) {
            trimmed = trimmed.substring(7).trim();
        }
        if (trimmed.isEmpty()) {
            throw new JwtValidationException(401, "MISSING_TOKEN", "Authorization bearer token is empty");
        }
        return trimmed;
    }

    private static SignedJWT parseSignedJwt(String rawToken) {
        try {
            JWT parsed = JWTParser.parse(rawToken);
            if (!(parsed instanceof SignedJWT signedJwt)) {
                throw new JwtValidationException(401, "UNSUPPORTED_TOKEN_TYPE",
                        "Only signed JWS tokens are accepted (alg=none and encrypted tokens are rejected)");
            }
            return signedJwt;
        } catch (ParseException e) {
            throw new JwtValidationException(401, "MALFORMED_TOKEN", "Malformed JWT token", e);
        }
    }

    private static void verifySignature(SignedJWT signedJwt, JWSAlgorithm algorithm, JWK jwk) {
        try {
            JWSVerifier verifier;
            if (JWSAlgorithm.RS256.equals(algorithm) && jwk instanceof RSAKey rsaKey) {
                verifier = new RSASSAVerifier(rsaKey.toRSAPublicKey());
            } else if (JWSAlgorithm.ES256.equals(algorithm) && jwk instanceof ECKey ecKey) {
                verifier = new ECDSAVerifier(ecKey.toECPublicKey());
            } else {
                throw new JwtValidationException(401, "KEY_ALGORITHM_MISMATCH",
                        "Resolved JWK type " + jwk.getKeyType() + " does not match JWT alg " + algorithm);
            }
            if (!signedJwt.verify(verifier)) {
                throw new JwtValidationException(401, "INVALID_SIGNATURE", "JWT signature verification failed");
            }
        } catch (JwtValidationException e) {
            throw e;
        } catch (JOSEException e) {
            throw new JwtValidationException(401, "INVALID_SIGNATURE", "JWT signature verification error", e);
        }
    }

    private static String extractStringClaim(JWTClaimsSet claims, String name) {
        Object value = claims.getClaim(name);
        return value instanceof String s && !s.isBlank() ? s : null;
    }

    private static Instant extractAuthTime(JWTClaimsSet claims) {
        try {
            Date date = claims.getDateClaim("auth_time");
            return date != null ? date.toInstant() : null;
        } catch (ParseException e) {
            return null;
        }
    }
}
