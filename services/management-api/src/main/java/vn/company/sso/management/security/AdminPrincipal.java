package vn.company.sso.management.security;

import java.time.Instant;
import java.util.UUID;

public record AdminPrincipal(
        String issuer,
        String subject,
        String email,
        AdminRole role,
        UUID tenantId,
        Instant authTime,
        String acr
) {

    public AdminPrincipal(
            String issuer,
            String subject,
            String email,
            AdminRole role,
            UUID tenantId,
            Instant authTime
    ) {
        this(issuer, subject, email, role, tenantId, authTime, null);
    }

    public boolean isGlobal() {
        return role == AdminRole.GLOBAL_ADMIN || role == AdminRole.SECURITY_APPROVER;
    }

    public boolean canAccessTenant(UUID targetTenantId) {
        if (isGlobal()) {
            return true;
        }
        return tenantId != null && tenantId.equals(targetTenantId);
    }
}
