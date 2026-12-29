package vn.company.sso.management.security;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.StringUtils;
import vn.company.sso.management.config.SecurityProperties;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Shared RFC 9700 / OAuth 2.0 BCP JWT validators enforced consistently across
 * both Spring Security JwtDecoders (HTTP filter layer) and AdminPrincipalResolver
 * (application defense-in-depth layer).
 */
public final class AdminJwtValidators {

    private AdminJwtValidators() {
    }

    public static OAuth2TokenValidator<Jwt> accessTokenOnlyValidator() {
        return jwt -> {
            String reason = checkAccessTokenType(jwt);
            if (reason == null) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Rejected non-access token: " + reason, null)
            );
        };
    }

    public static OAuth2TokenValidator<Jwt> audienceValidator(String requiredAudience) {
        return jwt -> {
            if (hasAudience(jwt, requiredAudience)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Missing required audience: " + requiredAudience, null)
            );
        };
    }

    public static OAuth2TokenValidator<Jwt> scopeValidator(String requiredScope) {
        return jwt -> {
            if (hasScope(jwt, requiredScope)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("insufficient_scope", "Missing required scope: " + requiredScope, null)
            );
        };
    }

    /**
     * Returns {@code null} when the JWT satisfies all admin API Bearer requirements,
     * or a stable machine-readable denial reason otherwise.
     */
    public static String validateAdminJwt(Jwt jwt, SecurityProperties securityProperties) {
        if (jwt == null) {
            return "missing_jwt";
        }
        if (securityProperties == null || !securityProperties.isAdminBearerEnabled()) {
            return "admin_bearer_disabled";
        }
        String typeFailure = checkAccessTokenType(jwt);
        if (typeFailure != null) {
            return typeFailure;
        }
        if (!hasAudience(jwt, securityProperties.getAdminAudience())) {
            return "invalid_admin_audience";
        }
        if (!hasScope(jwt, securityProperties.getAdminRequiredScope())) {
            return "missing_admin_scope";
        }
        return null;
    }

    public static String checkAccessTokenType(Jwt jwt) {
        if (jwt == null) {
            return "missing_jwt";
        }
        Map<String, Object> headers = jwt.getHeaders();
        if (headers != null) {
            Object headerTyp = headers.get("typ");
            if (headerTyp instanceof String typStr && !typStr.isBlank()) {
                if ("ID".equalsIgnoreCase(typStr) || "id+jwt".equalsIgnoreCase(typStr)) {
                    return "id_token_not_allowed";
                }
                if ("logout+jwt".equalsIgnoreCase(typStr) || "Logout".equalsIgnoreCase(typStr)) {
                    return "logout_token_not_allowed";
                }
                if (!"JWT".equalsIgnoreCase(typStr) && !"at+jwt".equalsIgnoreCase(typStr)) {
                    return "disallowed_header_typ";
                }
            }
        }

        Object bodyTyp = jwt.getClaim("typ");
        if (bodyTyp instanceof String typStr && !typStr.isBlank()) {
            if ("ID".equalsIgnoreCase(typStr)) {
                return "id_token_not_allowed";
            }
            if ("logout+jwt".equalsIgnoreCase(typStr) || "Logout".equalsIgnoreCase(typStr)) {
                return "logout_token_not_allowed";
            }
            if (!"Bearer".equalsIgnoreCase(typStr) && !"at+jwt".equalsIgnoreCase(typStr)) {
                return "disallowed_body_typ";
            }
        }

        if (jwt.getClaims().containsKey("nonce")) {
            return "id_token_nonce_not_allowed";
        }
        if (jwt.getClaims().containsKey("events")) {
            return "logout_token_events_not_allowed";
        }
        return null;
    }

    public static boolean hasAudience(Jwt jwt, String requiredAudience) {
        if (jwt == null || !StringUtils.hasText(requiredAudience)) {
            return false;
        }
        List<String> audiences = jwt.getAudience();
        return audiences != null && audiences.contains(requiredAudience);
    }

    public static boolean hasScope(Jwt jwt, String requiredScope) {
        if (jwt == null || !StringUtils.hasText(requiredScope)) {
            return false;
        }
        Object scopeClaim = jwt.getClaim("scope");
        if (scopeClaim == null) {
            scopeClaim = jwt.getClaim("scp");
        }
        if (scopeClaim instanceof String scopeStr) {
            return Arrays.asList(scopeStr.trim().split("\\s+")).contains(requiredScope);
        }
        if (scopeClaim instanceof Collection<?> scopes) {
            return scopes.contains(requiredScope);
        }
        return false;
    }
}
