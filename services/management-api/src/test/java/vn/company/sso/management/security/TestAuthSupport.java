package vn.company.sso.management.security;

import jakarta.servlet.http.Cookie;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;

/**
 * Shared test builders for Admin API scoped Bearer JWTs and Portal BFF OIDC sessions.
 */
public final class TestAuthSupport {

    public static final String ADMIN_AUDIENCE = "sso-management-admin-api";
    public static final String ADMIN_SCOPE = "sso:admin";
    public static final String LOA1_ACR = "urn:qts:loa:1";
    public static final String LOA2_ACR = "urn:qts:loa:2";

    private TestAuthSupport() {
    }

    public static JwtRequestPostProcessor adminJwt(String issuer, String subject) {
        return adminJwt(issuer, subject, Instant.now().minusSeconds(30).getEpochSecond(), null, LOA2_ACR);
    }

    public static JwtRequestPostProcessor adminJwt(String issuer, String subject, long authTimeEpoch) {
        return adminJwt(issuer, subject, authTimeEpoch, null, LOA2_ACR);
    }

    public static JwtRequestPostProcessor adminJwt(String issuer, String subject, String email) {
        return adminJwt(issuer, subject, Instant.now().minusSeconds(30).getEpochSecond(), email, LOA2_ACR);
    }

    public static JwtRequestPostProcessor adminJwt(String issuer, String subject, long authTimeEpoch, String email) {
        return adminJwt(issuer, subject, authTimeEpoch, email, LOA2_ACR);
    }

    public static JwtRequestPostProcessor adminJwt(String issuer, String subject, long authTimeEpoch, String email, String acr) {
        return jwt()
                .authorities(new SimpleGrantedAuthority("SCOPE_" + ADMIN_SCOPE))
                .jwt(j -> {
                    j.issuer(issuer)
                            .subject(subject)
                            .audience(List.of(ADMIN_AUDIENCE))
                            .claim("scope", "openid " + ADMIN_SCOPE)
                            .claim("typ", "Bearer")
                            .claim("auth_time", authTimeEpoch);
                    if (acr != null) {
                        j.claim("acr", acr);
                    }
                    if (email != null) {
                        j.claim("email", email);
                    }
                });
    }

    public static OidcLoginRequestPostProcessor portalSession(String issuer, String subject, String email) {
        return portalSession(issuer, subject, email, Instant.now().minusSeconds(30), LOA2_ACR);
    }

    public static OidcLoginRequestPostProcessor portalSession(String issuer, String subject, String email, Instant authTime) {
        return portalSession(issuer, subject, email, authTime, LOA2_ACR);
    }

    public static OidcLoginRequestPostProcessor portalSession(String issuer, String subject, String email, Instant authTime, String acr) {
        OidcIdToken.Builder builder = OidcIdToken.withTokenValue("test-id-token-" + subject)
                .issuer(issuer)
                .subject(subject)
                .issuedAt(authTime != null ? authTime : Instant.now().minusSeconds(30))
                .expiresAt((authTime != null ? authTime : Instant.now()).plusSeconds(300));
        if (authTime != null) {
            builder.claim("auth_time", authTime.getEpochSecond());
        }
        if (acr != null) {
            builder.claim("acr", acr);
        }
        if (email != null) {
            builder.claim("email", email);
        }
        OidcUser oidcUser = new DefaultOidcUser(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                builder.build(),
                "sub"
        );
        return oidcLogin().oidcUser(oidcUser);
    }

    /**
     * Real double-submit Cookie CSRF post-processor (XSRF-TOKEN cookie + X-XSRF-TOKEN header)
     * that exercises CookieCsrfTokenRepository without mutating CsrfFilter across cached Spring contexts.
     */
    public static RequestPostProcessor cookieCsrf() {
        String token = "xsrf-" + UUID.randomUUID();
        return request -> {
            Cookie[] existing = request.getCookies();
            Cookie xsrfCookie = new Cookie("XSRF-TOKEN", token);
            if (existing == null || existing.length == 0) {
                request.setCookies(xsrfCookie);
            } else {
                Cookie[] merged = new Cookie[existing.length + 1];
                System.arraycopy(existing, 0, merged, 0, existing.length);
                merged[existing.length] = xsrfCookie;
                request.setCookies(merged);
            }
            request.addHeader("X-XSRF-TOKEN", token);
            return request;
        };
    }
}
