package vn.company.sso.management.security;

import vn.company.sso.management.identity.IdentityRecordEntity;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Single source of truth for identifying tenant identity records that correspond to a
 * platform-level {@link AdminRole#GLOBAL_ADMIN} (Superadmin) account.
 *
 * <p>Used to hide platform Superadmin records from tenant-scoped callers (Company Owners /
 * Tenant Admins) and to block non-Global Admin mutations against them with 403 Forbidden.
 */
public final class GlobalAdminIdentityMatcher {

    private GlobalAdminIdentityMatcher() {
    }

    public static boolean isGlobalAdminIdentity(
            IdentityRecordEntity identity,
            List<AdminBindingEntity> activeGlobalAdmins
    ) {
        if (identity == null) {
            return false;
        }
        String identityEmail = identity.getEmail() != null
                ? identity.getEmail().trim().toLowerCase(Locale.ROOT)
                : "";
        String identityLocalPart = identityEmail.contains("@")
                ? identityEmail.substring(0, identityEmail.indexOf('@'))
                : identityEmail;

        if (activeGlobalAdmins != null) {
            for (AdminBindingEntity binding : activeGlobalAdmins) {
                if (binding == null) {
                    continue;
                }
                if (Objects.equals(binding.getIssuer(), identity.getIssuer())
                        && Objects.equals(binding.getSubject(), identity.getSubject())) {
                    return true;
                }
                String bindingEmail = binding.getEmail() != null
                        ? binding.getEmail().trim().toLowerCase(Locale.ROOT)
                        : "";
                if (!bindingEmail.isEmpty() && !identityEmail.isEmpty()) {
                    if (identityEmail.equals(bindingEmail)) {
                        return true;
                    }
                    // Platform bindings may store a username-only identifier (e.g. "superadmin")
                    if (!bindingEmail.contains("@") && identityLocalPart.equals(bindingEmail)) {
                        return true;
                    }
                }
            }
        }

        if ("superadmin".equals(identityLocalPart)) {
            return true;
        }
        String compactName = identity.getFullName() != null
                ? identity.getFullName().replaceAll("\\s+", "").toLowerCase(Locale.ROOT)
                : "";
        return "superadmin".equals(compactName);
    }
}
