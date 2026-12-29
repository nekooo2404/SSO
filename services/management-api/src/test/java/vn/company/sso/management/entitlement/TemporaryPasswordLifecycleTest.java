package vn.company.sso.management.entitlement;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import vn.company.sso.management.entitlement.EntitlementDtos.ProvisionCompanyOwnerRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.SetTemporaryPasswordRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.TenantGovernanceOverview;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.IdentitySource;
import vn.company.sso.management.identity.IdentityStatus;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class TemporaryPasswordLifecycleTest {

    @Autowired
    private TenantEntitlementService entitlementService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private IdentityRecordRepository identityRecordRepository;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    private final AdminPrincipal globalAdmin = new AdminPrincipal(
            "https://sso.qtsgroup.vn/realms/platform",
            "sub-superadmin",
            "superadmin",
            AdminRole.GLOBAL_ADMIN,
            null,
            Instant.now(),
            "urn:qts:loa:2"
    );

    @Test
    void provisionCompanyOwnerForExistingIdentityAppliesTemporaryPasswordAndAutoClearsAfterKeycloakUpdate() {
        String slug = "tpwd-" + UUID.randomUUID().toString().substring(0, 8);
        Instant now = Instant.now();
        TenantEntity tenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                "Temp Pwd Corp",
                IsolationMode.LOGICAL_REALM,
                "https://sso.qtsgroup.vn/realms/" + slug,
                "https://sso.qtsgroup.vn",
                "sso/tenants/" + slug,
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));

        IdentityRecordEntity existing = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "NV-001",
                tenant.getIssuerUrl(),
                "kc-sub-nv001",
                "owner@" + slug + ".vn",
                "Nguyen Van A",
                IdentitySource.LOCAL,
                1L,
                IdentityStatus.ACTIVE,
                false,
                now,
                now
        ));

        String validTempPwd = "TempPass@2026!";
        when(keycloakAdminGateway.getUserRequiredActions(slug, "kc-sub-nv001"))
                .thenReturn(Optional.of(List.of("UPDATE_PASSWORD", "CONFIGURE_TOTP")));

        // Calling provisionCompanyOwner with an existing employeeCode MUST STILL apply temporaryPassword!
        TenantGovernanceOverview afterSet = entitlementService.provisionCompanyOwner(
                globalAdmin,
                tenant.getId(),
                new ProvisionCompanyOwnerRequest(
                        "NV-001",
                        existing.getEmail(),
                        "Nguyen",
                        "Van A",
                        null,
                        validTempPwd
                )
        );

        verify(keycloakAdminGateway).setTemporaryPassword(eq(slug), eq("kc-sub-nv001"), eq(validTempPwd));
        assertThat(afterSet.companyOwner()).isNotNull();
        assertThat(afterSet.companyOwner().tempPasswordPending()).isTrue();
        assertThat(afterSet.employees()).singleElement().satisfies(emp ->
                assertThat(emp.tempPasswordPending()).isTrue()
        );

        // Simulate user logging in via QSystem and completing UPDATE_PASSWORD in Keycloak
        when(keycloakAdminGateway.getUserRequiredActions(slug, "kc-sub-nv001"))
                .thenReturn(Optional.of(List.of()));

        TenantGovernanceOverview afterLogin = entitlementService.getTenantOverview(globalAdmin, tenant.getId());
        assertThat(afterLogin.companyOwner().tempPasswordPending()).isFalse();
        assertThat(afterLogin.employees()).singleElement().satisfies(emp ->
                assertThat(emp.tempPasswordPending()).isFalse()
        );
    }

    @Test
    void setEmployeeTemporaryPasswordValidatesPolicyAndRejectsSuperadminShadow() {
        String slug = "tpwd2-" + UUID.randomUUID().toString().substring(0, 8);
        Instant now = Instant.now();
        TenantEntity tenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                "Temp Pwd Corp 2",
                IsolationMode.LOGICAL_REALM,
                "https://sso.qtsgroup.vn/realms/" + slug,
                "https://sso.qtsgroup.vn",
                "sso/tenants/" + slug,
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));

        IdentityRecordEntity employee = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "NV-002",
                tenant.getIssuerUrl(),
                "kc-sub-nv002",
                "emp@" + slug + ".vn",
                "Tran Van B",
                IdentitySource.LOCAL,
                1L,
                IdentityStatus.ACTIVE,
                false,
                now,
                now
        ));

        IdentityRecordEntity superShadow = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "NV-DIR-001",
                tenant.getIssuerUrl(),
                "kc-sub-super-shadow",
                "superadmin@" + slug + ".vn",
                "Super Admin",
                IdentitySource.LOCAL,
                1L,
                IdentityStatus.ACTIVE,
                false,
                now,
                now
        ));

        // Weak password rejected before calling Keycloak
        assertThatThrownBy(() -> entitlementService.setEmployeeTemporaryPassword(
                globalAdmin,
                tenant.getId(),
                employee.getId(),
                new SetTemporaryPasswordRequest("weak123")
        )).isInstanceOf(IllegalArgumentException.class);

        // Platform Superadmin shadow account cannot have a tenant temporary password set
        assertThatThrownBy(() -> entitlementService.setEmployeeTemporaryPassword(
                globalAdmin,
                tenant.getId(),
                superShadow.getId(),
                new SetTemporaryPasswordRequest("ValidTemp@2026!")
        )).isInstanceOf(ForbiddenException.class);

        // Valid password succeeds and applies in Keycloak
        when(keycloakAdminGateway.getUserRequiredActions(slug, "kc-sub-nv002"))
                .thenReturn(Optional.of(List.of("UPDATE_PASSWORD")));
        TenantGovernanceOverview updated = entitlementService.setEmployeeTemporaryPassword(
                globalAdmin,
                tenant.getId(),
                employee.getId(),
                new SetTemporaryPasswordRequest("ValidTemp@2026!")
        );
        verify(keycloakAdminGateway).setTemporaryPassword(eq(slug), eq("kc-sub-nv002"), eq("ValidTemp@2026!"));
        assertThat(updated.employees()).anySatisfy(emp -> {
            assertThat(emp.employeeCode()).isEqualTo("NV-002");
            assertThat(emp.tempPasswordPending()).isTrue();
        });
    }
}
