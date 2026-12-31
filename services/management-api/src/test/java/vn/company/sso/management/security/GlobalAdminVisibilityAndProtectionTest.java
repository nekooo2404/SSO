package vn.company.sso.management.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import vn.company.sso.management.audit.AuditLogEntity;
import vn.company.sso.management.audit.AuditLogRepository;
import vn.company.sso.management.entitlement.EntitlementDtos.SetTemporaryPasswordRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.SiloEntitlementSnapshotResponse;
import vn.company.sso.management.entitlement.EntitlementDtos.TenantGovernanceOverview;
import vn.company.sso.management.entitlement.EntitlementDtos.UpdateCoreHrmEmployeeRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertTenantEntitlementRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertUserGrantRequest;
import vn.company.sso.management.entitlement.TenantEntitlementService;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.IdentitySource;
import vn.company.sso.management.identity.IdentityStatus;
import vn.company.sso.management.identity.UserAdminService;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

@SpringBootTest
@ActiveProfiles("test")
class GlobalAdminVisibilityAndProtectionTest {

    @Autowired
    private UserAdminService userAdminService;

    @Autowired
    private TenantEntitlementService entitlementService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private IdentityRecordRepository identityRecordRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @Test
    void companyOwnerCannotSeeOrMutateGlobalAdminIdentityWhileSuperadminAndSiloSnapshotStillCan() {
        String slug = "gaprot-" + UUID.randomUUID().toString().substring(0, 8);
        Instant now = Instant.now();

        TenantEntity tenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                "QTS Protected Unit",
                IsolationMode.LOGICAL_REALM,
                "https://sso.qtsgroup.vn/realms/" + slug,
                "https://sso.qtsgroup.vn",
                "sso/tenants/" + slug,
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));

        // Platform Superadmin binding + corresponding tenant identity record (mirrors QTS production setup)
        String superSub = "sub-super-" + UUID.randomUUID().toString().substring(0, 8);
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(),
                "https://sso.qtsgroup.vn/realms/platform",
                superSub,
                "superadmin",
                AdminRole.GLOBAL_ADMIN,
                null,
                true,
                now
        ));
        AdminPrincipal superadmin = new AdminPrincipal(
                "https://sso.qtsgroup.vn/realms/platform",
                superSub,
                "superadmin",
                AdminRole.GLOBAL_ADMIN,
                null,
                now,
                "urn:qts:loa:2"
        );

        IdentityRecordEntity superIdentity = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "NV-DIR-001",
                tenant.getIssuerUrl(),
                "kc-super-" + UUID.randomUUID().toString().substring(0, 8),
                "superadmin@qtsgroup.vn",
                "Super Admin",
                IdentitySource.LOCAL,
                1L,
                IdentityStatus.ACTIVE,
                false,
                now,
                now
        ));

        // Company Owner inside the same tenant
        String ownerSub = "kc-owner-" + UUID.randomUUID().toString().substring(0, 8);
        IdentityRecordEntity ownerIdentity = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "NV-001",
                tenant.getIssuerUrl(),
                ownerSub,
                "owner@" + slug + ".vn",
                "Bui Duc Hoa",
                IdentitySource.LOCAL,
                1L,
                IdentityStatus.ACTIVE,
                false,
                now,
                now
        ));
        AdminBindingEntity ownerBinding = new AdminBindingEntity(
                UUID.randomUUID(),
                tenant.getIssuerUrl(),
                ownerSub,
                ownerIdentity.getEmail(),
                AdminRole.TENANT_ADMIN,
                tenant.getId(),
                true,
                now
        );
        ownerBinding.setCompanyOwner(true);
        adminBindingRepository.saveAndFlush(ownerBinding);

        AdminPrincipal companyOwner = new AdminPrincipal(
                tenant.getIssuerUrl(),
                ownerSub,
                ownerIdentity.getEmail(),
                AdminRole.TENANT_ADMIN,
                tenant.getId(),
                now,
                "urn:qts:loa:2"
        );

        // Regular employee inside the same tenant
        IdentityRecordEntity normalEmp = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "NV-002",
                tenant.getIssuerUrl(),
                "kc-emp-" + UUID.randomUUID().toString().substring(0, 8),
                "emp@" + slug + ".vn",
                "Normal Employee",
                IdentitySource.LOCAL,
                1L,
                IdentityStatus.ACTIVE,
                false,
                now,
                now
        ));

        // Enable qsystem entitlement so grants & app-admin endpoints are active
        entitlementService.upsertTenantEntitlement(
                superadmin,
                tenant.getId(),
                "qsystem",
                new UpsertTenantEntitlementRequest("qsystem", true, List.of("qhrm"), List.of("qhrm.directory"))
        );

        // 1. Visibility: Company Owner MUST NOT see Super Admin in listUsers or getTenantOverview
        List<IdentityRecordEntity> ownerUsers = userAdminService.listUsers(companyOwner, tenant.getId());
        assertThat(ownerUsers)
                .extracting(IdentityRecordEntity::getId)
                .containsExactlyInAnyOrder(ownerIdentity.getId(), normalEmp.getId())
                .doesNotContain(superIdentity.getId());

        TenantGovernanceOverview ownerOverview = entitlementService.getTenantOverview(companyOwner, tenant.getId());
        assertThat(ownerOverview.employees())
                .extracting(e -> e.identityId())
                .containsExactlyInAnyOrder(ownerIdentity.getId(), normalEmp.getId())
                .doesNotContain(superIdentity.getId());
        assertThat(ownerOverview.commercial().activeSeats()).isEqualTo(2);

        // 2. Visibility: Platform Superadmin sees ONLY Company Owners (NEVER internal employees or superadmin shadow),
        //    while aggregate commercial.activeSeats stays accurate and System/Silo snapshots still include all employees.
        List<IdentityRecordEntity> globalUsers = userAdminService.listUsers(superadmin, tenant.getId());
        assertThat(globalUsers)
                .extracting(IdentityRecordEntity::getId)
                .containsExactly(ownerIdentity.getId())
                .doesNotContain(normalEmp.getId(), superIdentity.getId());

        List<IdentityRecordEntity> globalAllUsers = userAdminService.listUsers(superadmin, null);
        assertThat(globalAllUsers)
                .extracting(IdentityRecordEntity::getId)
                .contains(ownerIdentity.getId())
                .doesNotContain(normalEmp.getId(), superIdentity.getId());

        TenantGovernanceOverview globalOverview = entitlementService.getTenantOverview(superadmin, tenant.getId());
        assertThat(globalOverview.employees())
                .extracting(e -> e.identityId())
                .containsExactly(ownerIdentity.getId())
                .doesNotContain(normalEmp.getId(), superIdentity.getId());
        assertThat(globalOverview.commercial().activeSeats()).isEqualTo(2);

        TenantGovernanceOverview systemOverview = entitlementService.getTenantOverviewForSystem(tenant.getId());
        assertThat(systemOverview.employees())
                .extracting(e -> e.identityId())
                .contains(superIdentity.getId(), ownerIdentity.getId(), normalEmp.getId());

        // 2b. Hard 403 TENANT_EMPLOYEE_PRIVATE when Global Admin attempts to create or mutate internal company employees
        assertThatThrownBy(() -> userAdminService.createLocalUser(
                superadmin,
                new UserAdminService.CreateLocalUserCmd(tenant.getId(), "NV-999", "intrude@" + slug + ".vn", "In", "Trude")
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        assertThatThrownBy(() -> userAdminService.updateUser(
                superadmin,
                normalEmp.getId(),
                new UserAdminService.UpdateUserCmd(null, null, null, true, normalEmp.getVersion())
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        assertThatThrownBy(() -> userAdminService.revokeSessions(superadmin, normalEmp.getId()))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        assertThatThrownBy(() -> userAdminService.resetMfa(superadmin, normalEmp.getId()))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        assertThatThrownBy(() -> userAdminService.requestDelete(superadmin, normalEmp.getId(), "op-ga-del-emp"))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        assertThatThrownBy(() -> entitlementService.createCoreHrmEmployee(
                superadmin,
                tenant.getId(),
                new vn.company.sso.management.entitlement.EntitlementDtos.CreateCoreHrmEmployeeRequest(
                        "NV-998", "intrude2@" + slug + ".vn", "In", "Trude", null, null
                )
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        assertThatThrownBy(() -> entitlementService.setEmployeeTemporaryPassword(
                superadmin,
                tenant.getId(),
                normalEmp.getId(),
                new SetTemporaryPasswordRequest("TempPass@2026!")
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        assertThatThrownBy(() -> entitlementService.updateCoreHrmEmployee(
                superadmin,
                tenant.getId(),
                normalEmp.getId(),
                new UpdateCoreHrmEmployeeRequest("edited@" + slug + ".vn", "Ed", "Ited")
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        assertThatThrownBy(() -> entitlementService.upsertUserAppGrant(
                superadmin,
                tenant.getId(),
                normalEmp.getId(),
                new UpsertUserGrantRequest("qsystem", "EMPLOYEE", true, List.of("qhrm"), List.of("qhrm.directory"))
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("TENANT_EMPLOYEE_PRIVATE");

        SiloEntitlementSnapshotResponse siloSnapshot =
                entitlementService.getSiloEntitlementSnapshot(slug, "qsystem");
        assertThat(siloSnapshot.users())
                .anySatisfy(u -> {
                    assertThat(u.email()).isEqualTo("superadmin@qtsgroup.vn");
                    assertThat(u.appAdmin()).isTrue();
                    assertThat(u.appRole()).isEqualTo("DIRECTOR");
                })
                .anySatisfy(u -> assertThat(u.email()).isEqualTo(normalEmp.getEmail()));

        // 3. Hard 403 Forbidden on ALL Company Owner mutations against the GLOBAL_ADMIN identity
        assertThatThrownBy(() -> userAdminService.updateUser(
                companyOwner,
                superIdentity.getId(),
                new UserAdminService.UpdateUserCmd("hijack@evil.vn", "Evil", "Name", null, superIdentity.getVersion())
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("GLOBAL_ADMIN_PROTECTED");

        assertThatThrownBy(() -> userAdminService.updateUser(
                companyOwner,
                superIdentity.getId(),
                new UserAdminService.UpdateUserCmd(null, null, null, true, superIdentity.getVersion())
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("GLOBAL_ADMIN_PROTECTED");

        assertThatThrownBy(() -> userAdminService.revokeSessions(companyOwner, superIdentity.getId()))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("GLOBAL_ADMIN_PROTECTED");

        assertThatThrownBy(() -> userAdminService.resetMfa(companyOwner, superIdentity.getId()))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("GLOBAL_ADMIN_PROTECTED");

        assertThatThrownBy(() -> userAdminService.requestDelete(companyOwner, superIdentity.getId(), "op-del-super"))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("GLOBAL_ADMIN_PROTECTED");

        assertThatThrownBy(() -> userAdminService.finalizeDelete(companyOwner, superIdentity.getId()))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("GLOBAL_ADMIN_PROTECTED");

        assertThatThrownBy(() -> entitlementService.updateCoreHrmEmployee(
                companyOwner,
                tenant.getId(),
                superIdentity.getId(),
                new UpdateCoreHrmEmployeeRequest("hijack@evil.vn", "Evil", "Name")
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("GLOBAL_ADMIN_PROTECTED");

        assertThatThrownBy(() -> entitlementService.setEmployeeTemporaryPassword(
                companyOwner,
                tenant.getId(),
                superIdentity.getId(),
                new SetTemporaryPasswordRequest("TempPass@2026!")
        )).isInstanceOf(ForbiddenException.class);

        assertThatThrownBy(() -> entitlementService.upsertUserAppGrant(
                companyOwner,
                tenant.getId(),
                superIdentity.getId(),
                new UpsertUserGrantRequest("qsystem", "EMPLOYEE", false, List.of(), List.of())
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("GLOBAL_ADMIN_PROTECTED");

        assertThatThrownBy(() -> entitlementService.setProductAppAdmins(
                companyOwner,
                tenant.getId(),
                "qsystem",
                List.of(superIdentity.getId())
        )).isInstanceOf(ForbiddenException.class).hasMessageContaining("GLOBAL_ADMIN_PROTECTED");

        // Zero calls to Keycloak were allowed for any blocked mutation
        verifyNoInteractions(keycloakAdminGateway);

        // DENIED audit logs were recorded for the blocked attempts
        List<AuditLogEntity> deniedLogs = auditLogRepository.findByTenantIdOrderByCreatedAtDesc(tenant.getId()).stream()
                .filter(log -> "DENIED".equals(log.getOutcome())
                        && superIdentity.getId().toString().equals(log.getTargetId()))
                .toList();
        assertThat(deniedLogs.size()).isGreaterThanOrEqualTo(9);

        // 4. Company Owner CAN still manage normal employees cleanly (grant update returns overview without Super Admin)
        TenantGovernanceOverview afterNormalGrant = entitlementService.upsertUserAppGrant(
                companyOwner,
                tenant.getId(),
                normalEmp.getId(),
                new UpsertUserGrantRequest("qsystem", "EMPLOYEE", true, List.of("qhrm"), List.of("qhrm.directory"))
        );
        assertThat(afterNormalGrant.employees())
                .extracting(e -> e.identityId())
                .containsExactlyInAnyOrder(ownerIdentity.getId(), normalEmp.getId())
                .doesNotContain(superIdentity.getId());
    }
}
