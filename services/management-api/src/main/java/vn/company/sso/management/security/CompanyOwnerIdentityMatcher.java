package vn.company.sso.management.security;

import vn.company.sso.management.identity.IdentityRecordEntity;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Single source of truth for identifying tenant identity records that correspond to a
 * Company Owner (tenant-level administrator binding).
 *
 * <p>Platform-level admins ({@link AdminRole#GLOBAL_ADMIN}, {@link AdminRole#SECURITY_APPROVER})
 * may only view and manage Company Owners; internal company employees remain strictly private
 * to each company's own Owner.
 */
public final class CompanyOwnerIdentityMatcher {

    private CompanyOwnerIdentityMatcher() {
    }

    public static boolean isCompanyOwnerIdentity(
            IdentityRecordEntity identity,
            List<AdminBindingEntity> activeTenantAdminBindings,
            List<AdminBindingEntity> activeGlobalAdmins
    ) {
        if (identity == null || identity.getTenantId() == null) {
            return false;
        }
        if (GlobalAdminIdentityMatcher.isGlobalAdminIdentity(identity, activeGlobalAdmins)) {
            return false;
        }
        if (activeTenantAdminBindings == null || activeTenantAdminBindings.isEmpty()) {
            return false;
        }

        UUID tenantId = identity.getTenantId();
        boolean tenantHasExplicitOwner = false;
        for (AdminBindingEntity binding : activeTenantAdminBindings) {
            if (isActiveTenantAdminForTenant(binding, tenantId) && binding.isCompanyOwner()) {
                tenantHasExplicitOwner = true;
                break;
            }
        }

        for (AdminBindingEntity binding : activeTenantAdminBindings) {
            if (!isActiveTenantAdminForTenant(binding, tenantId)) {
                continue;
            }
            if (tenantHasExplicitOwner && !binding.isCompanyOwner()) {
                continue;
            }
            if (Objects.equals(binding.getIssuer(), identity.getIssuer())
                    && Objects.equals(binding.getSubject(), identity.getSubject())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isActiveTenantAdminForTenant(AdminBindingEntity binding, UUID tenantId) {
        return binding != null
                && binding.isActive()
                && binding.getRole() == AdminRole.TENANT_ADMIN
                && Objects.equals(binding.getTenantId(), tenantId);
    }
}
