package vn.company.sso.management.identity;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminRole;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Component
public class TenantAdminGuard {

    private final AdminBindingRepository adminBindingRepository;

    public TenantAdminGuard(AdminBindingRepository adminBindingRepository) {
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
    }

    @Transactional(readOnly = true)
    public boolean isCompanyOwner(UUID tenantId, String issuer, String subject) {
        if (tenantId == null || issuer == null || subject == null) {
            return false;
        }
        List<AdminBindingEntity> activeBindings =
                adminBindingRepository.findAllByIssuerAndSubjectAndActiveTrue(issuer, subject);
        return activeBindings.stream()
                .anyMatch(b -> b.isCompanyOwner() && tenantId.equals(b.getTenantId()));
    }

    @Transactional(readOnly = true)
    public boolean isLastActiveTenantAdmin(UUID tenantId, String issuer, String subject) {
        if (tenantId == null || issuer == null || subject == null) {
            return false;
        }
        List<AdminBindingEntity> activeBindings =
                adminBindingRepository.findAllByIssuerAndSubjectAndActiveTrue(issuer, subject);
        boolean isTenantAdmin = activeBindings.stream()
                .anyMatch(b -> b.getRole() == AdminRole.TENANT_ADMIN
                        && tenantId.equals(b.getTenantId()));
        if (!isTenantAdmin) {
            return false;
        }
        return adminBindingRepository.countOtherEffectiveActiveTenantAdmins(tenantId, issuer, subject) == 0;
    }
}
