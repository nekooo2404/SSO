package vn.company.sso.management.entitlement;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import vn.company.sso.management.entitlement.EntitlementDtos.CreateCoreHrmEmployeeRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.ProvisionCompanyOwnerRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.SetTemporaryPasswordRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.TenantGovernanceOverview;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.IdentitySource;
import vn.company.sso.management.identity.IdentityStatus;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakOperationException;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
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

        AdminPrincipal companyOwner = new AdminPrincipal(
                tenant.getIssuerUrl(),
                "kc-sub-owner-2",
                "owner@" + slug + ".vn",
                AdminRole.TENANT_ADMIN,
                tenant.getId(),
                now,
                "urn:qts:loa:2"
        );

        // Weak password rejected before calling Keycloak
        assertThatThrownBy(() -> entitlementService.setEmployeeTemporaryPassword(
                companyOwner,
                tenant.getId(),
                employee.getId(),
                new SetTemporaryPasswordRequest("weak123")
        )).isInstanceOf(IllegalArgumentException.class);

        // Platform Superadmin shadow account cannot have a tenant temporary password set
        assertThatThrownBy(() -> entitlementService.setEmployeeTemporaryPassword(
                companyOwner,
                tenant.getId(),
                superShadow.getId(),
                new SetTemporaryPasswordRequest("ValidTemp@2026!")
        )).isInstanceOf(ForbiddenException.class);

        // Global Admin cannot set temporary password on internal non-owner employee
        assertThatThrownBy(() -> entitlementService.setEmployeeTemporaryPassword(
                globalAdmin,
                tenant.getId(),
                employee.getId(),
                new SetTemporaryPasswordRequest("ValidTemp@2026!")
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        // Valid password by Company Owner succeeds and applies in Keycloak
        when(keycloakAdminGateway.getUserRequiredActions(slug, "kc-sub-nv002"))
                .thenReturn(Optional.of(List.of("UPDATE_PASSWORD")));
        TenantGovernanceOverview updated = entitlementService.setEmployeeTemporaryPassword(
                companyOwner,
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

    @Test
    void provisionGuardsDuplicateEmailOrCodeHonorsMfaPolicyAndTranslatesKeycloak409() {
        String slug = "guard-" + UUID.randomUUID().toString().substring(0, 8);
        Instant now = Instant.now();
        TenantEntity tenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                "Guard Corp",
                IsolationMode.LOGICAL_REALM,
                "https://sso.qtsgroup.vn/realms/" + slug,
                "https://sso.qtsgroup.vn",
                "sso/tenants/" + slug,
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));

        AdminPrincipal companyOwner = new AdminPrincipal(
                tenant.getIssuerUrl(),
                "kc-sub-owner-guard",
                "owner@" + slug + ".vn",
                AdminRole.TENANT_ADMIN,
                tenant.getId(),
                now,
                "urn:qts:loa:2"
        );

        // 1. Regular employee in RISK_BASED tenant gets ONLY UPDATE_PASSWORD (no forced TOTP wall)
        when(keycloakAdminGateway.createUser(eq(slug), org.mockito.ArgumentMatchers.any(KeycloakUserRequest.class)))
                .thenReturn("kc-sub-new-1");
        when(keycloakAdminGateway.getUserRequiredActions(slug, "kc-sub-new-1"))
                .thenReturn(Optional.of(List.of("UPDATE_PASSWORD")));

        entitlementService.createCoreHrmEmployee(
                companyOwner,
                tenant.getId(),
                new CreateCoreHrmEmployeeRequest(
                        "NV-100",
                        "linh@" + slug + ".vn",
                        "Linh",
                        "Nguyen",
                        null,
                        "StrongTemp@2026!"
                )
        );

        org.mockito.ArgumentCaptor<KeycloakUserRequest> reqCaptor =
                org.mockito.ArgumentCaptor.forClass(KeycloakUserRequest.class);
        verify(keycloakAdminGateway).createUser(eq(slug), reqCaptor.capture());
        assertThat(reqCaptor.getValue().requiredActions()).containsExactly("UPDATE_PASSWORD");
        verify(keycloakAdminGateway).setTemporaryPassword(eq(slug), eq("kc-sub-new-1"), eq("StrongTemp@2026!"));

        // 2. Duplicate employeeCode (case-insensitive) rejected cleanly BEFORE Keycloak
        assertThatThrownBy(() -> entitlementService.createCoreHrmEmployee(
                companyOwner,
                tenant.getId(),
                new CreateCoreHrmEmployeeRequest("nv-100", "other@" + slug + ".vn", "Khac", "Tran", null, "StrongTemp@2026!")
        )).isInstanceOf(ConflictException.class)
                .hasMessageContaining("Mã nhân sự");

        // 3. Duplicate email (case-insensitive) rejected cleanly BEFORE Keycloak
        assertThatThrownBy(() -> entitlementService.createCoreHrmEmployee(
                companyOwner,
                tenant.getId(),
                new CreateCoreHrmEmployeeRequest("NV-101", "LINH@" + slug + ".vn", "Khac", "Tran", null, "StrongTemp@2026!")
        )).isInstanceOf(ConflictException.class)
                .hasMessageContaining("Email");

        // 4. Orphaned Keycloak HTTP 409 translates cleanly into Vietnamese ConflictException
        when(keycloakAdminGateway.createUser(eq(slug), org.mockito.ArgumentMatchers.any(KeycloakUserRequest.class)))
                .thenThrow(new KeycloakOperationException("Keycloak operation createUser failed with HTTP 409", 409, false));
        assertThatThrownBy(() -> entitlementService.createCoreHrmEmployee(
                companyOwner,
                tenant.getId(),
                new CreateCoreHrmEmployeeRequest("NV-102", "orphan@" + slug + ".vn", "An", "Le", null, "StrongTemp@2026!")
        )).isInstanceOf(ConflictException.class)
                .hasMessageContaining("hệ thống xác thực");

        // 5. Assigning temporary password to a DISABLED employee reactivates DB status to ACTIVE
        IdentityRecordEntity disabledEmp = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "NV-103",
                tenant.getIssuerUrl(),
                "kc-sub-disabled",
                "disabled@" + slug + ".vn",
                "Disabled User",
                IdentitySource.LOCAL,
                1L,
                IdentityStatus.DISABLED,
                false,
                now,
                now
        ));
        when(keycloakAdminGateway.getUserRequiredActions(slug, "kc-sub-disabled"))
                .thenReturn(Optional.of(List.of("UPDATE_PASSWORD")));
        entitlementService.setEmployeeTemporaryPassword(
                companyOwner,
                tenant.getId(),
                disabledEmp.getId(),
                new SetTemporaryPasswordRequest("Reactivate@2026!")
        );
        IdentityRecordEntity reloaded = identityRecordRepository.findById(disabledEmp.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(reloaded.isTempPasswordPending()).isTrue();
    }
}
