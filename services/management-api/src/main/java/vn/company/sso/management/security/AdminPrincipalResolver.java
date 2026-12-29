package vn.company.sso.management.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.config.SecurityProperties;
import vn.company.sso.management.exception.ForbiddenException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class AdminPrincipalResolver {

    private final AdminBindingRepository adminBindingRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final SecurityProperties securityProperties;

    @Autowired
    public AdminPrincipalResolver(
            AdminBindingRepository adminBindingRepository,
            AuditService auditService,
            ObjectMapper objectMapper,
            SecurityProperties securityProperties
    ) {
        this.adminBindingRepository = adminBindingRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.securityProperties = securityProperties != null ? securityProperties : new SecurityProperties();
    }

    public AdminPrincipalResolver(
            AdminBindingRepository adminBindingRepository,
            AuditService auditService,
            ObjectMapper objectMapper
    ) {
        this(adminBindingRepository, auditService, objectMapper, new SecurityProperties());
    }

    public AdminPrincipal resolve(Authentication authentication) {
        if (authentication == null) {
            throw new ForbiddenException("Missing authentication principal");
        }
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            return resolve(jwtAuth.getToken());
        }
        if (authentication instanceof OAuth2AuthenticationToken oauth2Auth
                && oauth2Auth.getPrincipal() instanceof OidcUser oidcUser) {
            return resolve(oidcUser);
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof Jwt jwt) {
            return resolve(jwt);
        }
        if (principal instanceof OidcUser oidcUser) {
            return resolve(oidcUser);
        }
        throw new ForbiddenException("Unsupported authentication principal");
    }

    public AdminPrincipal resolve(OidcUser oidcUser) {
        if (oidcUser == null) {
            throw new ForbiddenException("Missing OIDC user principal");
        }
        String issuer = oidcUser.getIssuer() != null
                ? oidcUser.getIssuer().toString()
                : oidcUser.getClaimAsString("iss");
        String subject = oidcUser.getSubject();
        Instant authTime = extractAuthTime(oidcUser.getClaim("auth_time"));
        String acr = extractAcr(oidcUser.getClaim("acr"));
        if (acr == null && oidcUser.getIdToken() != null) {
            acr = extractAcr(oidcUser.getIdToken().getAuthenticationContextClass());
        }
        return resolveByClaims(issuer, subject, authTime, acr);
    }

    public AdminPrincipal resolve(Jwt jwt) {
        if (jwt == null) {
            throw new ForbiddenException("Missing JWT principal");
        }
        String issuer = jwt.getIssuer() != null ? jwt.getIssuer().toString() : jwt.getClaimAsString("iss");
        String subject = jwt.getSubject();
        String tokenViolation = AdminJwtValidators.validateAdminJwt(jwt, securityProperties);
        if (tokenViolation != null) {
            recordDenied(issuer, subject, null, "ADMIN_AUTH", "ADMIN_TOKEN", subject, null, tokenViolation);
            throw new ForbiddenException("Bearer token rejected for admin API: " + tokenViolation);
        }
        Instant authTime = extractAuthTime(jwt.getClaim("auth_time"));
        String acr = extractAcr(jwt.getClaim("acr"));
        return resolveByClaims(issuer, subject, authTime, acr);
    }

    private AdminPrincipal resolveByClaims(String issuer, String subject, Instant authTime, String acr) {
        if (issuer == null || issuer.isBlank() || subject == null || subject.isBlank()) {
            recordDenied(issuer, subject, null, "ADMIN_AUTH", "ADMIN_BINDING", subject, null, "missing_iss_or_sub");
            throw new ForbiddenException("Principal missing issuer or subject claim");
        }

        Optional<AdminBindingEntity> bindingOpt =
                adminBindingRepository.findByIssuerAndSubjectAndActiveTrue(issuer, subject);
        if (bindingOpt.isEmpty()) {
            recordDenied(issuer, subject, null, "ADMIN_AUTH", "ADMIN_BINDING", subject, null, "missing_or_inactive_binding");
            throw new ForbiddenException("Admin binding not found or inactive for issuer=" + issuer + ", sub=" + subject);
        }

        AdminBindingEntity binding = bindingOpt.get();
        if (binding.getRole() == AdminRole.TENANT_ADMIN && binding.getTenantId() == null) {
            recordDenied(issuer, subject, null, "ADMIN_AUTH", "ADMIN_BINDING", binding.getId().toString(), null, "tenant_admin_missing_tenant_id");
            throw new ForbiddenException("TENANT_ADMIN binding is missing tenant_id");
        }

        return new AdminPrincipal(
                binding.getIssuer(),
                binding.getSubject(),
                binding.getEmail(),
                binding.getRole(),
                binding.getTenantId(),
                authTime,
                acr
        );
    }

    private String extractAcr(Object claim) {
        if (claim == null) {
            return null;
        }
        String text = String.valueOf(claim).trim();
        return text.isEmpty() ? null : text;
    }

    public void assertCanAccessTenant(
            AdminPrincipal principal,
            UUID targetTenantId,
            String action,
            String operationId
    ) {
        if (principal == null || !principal.canAccessTenant(targetTenantId)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("reason", "cross_tenant_access_denied");
            details.put("actor_role", principal != null ? principal.role().name() : null);
            details.put("actor_tenant_id", principal != null && principal.tenantId() != null ? principal.tenantId().toString() : null);
            details.put("target_tenant_id", targetTenantId != null ? targetTenantId.toString() : null);

            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    operationId,
                    principal != null ? principal.issuer() : null,
                    principal != null ? principal.subject() : null,
                    targetTenantId,
                    (action != null && !action.isBlank()) ? action : "TENANT_ACCESS",
                    "TENANT",
                    targetTenantId != null ? targetTenantId.toString() : null,
                    "DENIED",
                    toJson(details)
            ));
            throw new ForbiddenException("Cross-tenant access denied for target tenant " + targetTenantId);
        }
    }

    private Instant extractAuthTime(Object claim) {
        if (claim == null) {
            return null;
        }
        if (claim instanceof Instant instant) {
            return instant;
        }
        if (claim instanceof Number number) {
            return Instant.ofEpochSecond(number.longValue());
        }
        if (claim instanceof String text && !text.isBlank()) {
            try {
                return Instant.ofEpochSecond(Long.parseLong(text.trim()));
            } catch (NumberFormatException ignored) {
                try {
                    return Instant.parse(text.trim());
                } catch (Exception ignoredAgain) {
                    return null;
                }
            }
        }
        return null;
    }

    private void recordDenied(
            String issuer,
            String subject,
            UUID tenantId,
            String action,
            String targetType,
            String targetId,
            String operationId,
            String reason
    ) {
        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                operationId,
                issuer,
                subject,
                tenantId,
                action,
                targetType,
                targetId,
                "DENIED",
                toJson(Map.of("reason", reason))
        ));
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return "{\"error\":\"serialization_failed\"}";
        }
    }
}
