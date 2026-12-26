package vn.company.sso.management.identity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QSystemHrmReconciliationTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private HrmProperties hrmProperties;

    @Autowired
    private QSystemHrmReconciliationService reconciliationService;

    @Autowired
    private UserAdminService userAdminService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private IdentityRecordRepository identityRecordRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @MockitoBean
    private QSystemHrmGateway qSystemHrmGateway;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private TenantEntity tenant;
    private AdminPrincipal globalAdmin;
    private String originalTenantSlug;
    private boolean originalEnabled;
    private boolean originalAuthoritativeOnly;

    @BeforeEach
    void setUp() {
        reset(qSystemHrmGateway, keycloakAdminGateway, secretStore);
        when(secretStore.getSecret(anyString())).thenReturn(Optional.empty());

        originalTenantSlug = hrmProperties.getQsystem().getTenantSlug();
        originalEnabled = hrmProperties.getQsystem().isEnabled();
        originalAuthoritativeOnly = hrmProperties.isAuthoritativeOnly();

        String slug = "qts-hrm-" + UUID.randomUUID().toString().substring(0, 8);
        Instant now = Instant.now();
        tenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                "QTS HRM Tenant",
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/" + slug,
                "https://login.sso.local",
                "secret/data/sso/tenants/" + slug,
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));

        hrmProperties.getQsystem().setTenantSlug(slug);
        hrmProperties.getQsystem().setEnabled(true);
        hrmProperties.setAuthoritativeOnly(true);

        String adminSub = "ga-hrm-" + UUID.randomUUID().toString().substring(0, 8);
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(),
                PLATFORM_ISS,
                adminSub,
                "superadmin@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN,
                null,
                true,
                now
        ));
        globalAdmin = new AdminPrincipal(PLATFORM_ISS, adminSub, "superadmin@qtsgroup.vn", AdminRole.GLOBAL_ADMIN, null, now);
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        hrmProperties.getQsystem().setTenantSlug(originalTenantSlug);
        hrmProperties.getQsystem().setEnabled(originalEnabled);
        hrmProperties.setAuthoritativeOnly(originalAuthoritativeOnly);
    }

    @Test
    void authoritativeOnlyBlocksManualLocalCreateAndProfileEdit() {
        assertThatThrownBy(() -> userAdminService.createLocalUser(
                globalAdmin,
                new UserAdminService.CreateLocalUserCmd(tenant.getId(), "MANUAL-001", "manual@qtsgroup.vn", "Manual", "User")
        ))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("HRM_AUTHORITATIVE_MODE");

        IdentityRecordEntity localUser = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "LEGACY-LOCAL-01",
                tenant.getIssuerUrl(),
                "sub-legacy-local",
                "legacy@qtsgroup.vn",
                "Legacy Local",
                IdentitySource.LOCAL,
                1L,
                IdentityStatus.ACTIVE,
                false,
                Instant.now(),
                Instant.now()
        ));

        assertThatThrownBy(() -> userAdminService.updateUser(
                globalAdmin,
                localUser.getId(),
                new UserAdminService.UpdateUserCmd("changed@qtsgroup.vn", null, null, null, localUser.getVersion())
        ))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("HRM_AUTHORITATIVE_MODE");

        verifyNoInteractions(keycloakAdminGateway);
    }

    @Test
    void reconcileCreatesUpdatesDisablesReEnablesAndDisablesOrphansWhileProtectingAdminBindings() throws Exception {
        Instant now = Instant.now();
        // Existing active HRM user whose email/name changed in QSystem
        IdentityRecordEntity existingUpdated = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(), tenant.getId(), "NV-002", tenant.getIssuerUrl(), "kc-sub-002",
                "old.b@qtsgroup.vn", "Old Name B", IdentitySource.HRM, 10L, IdentityStatus.ACTIVE, false, now, now
        ));
        // Existing active HRM user who was suspended in QSystem
        IdentityRecordEntity existingToDisable = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(), tenant.getId(), "NV-003", tenant.getIssuerUrl(), "kc-sub-003",
                "c@qtsgroup.vn", "Le Van C", IdentitySource.HRM, 10L, IdentityStatus.ACTIVE, false, now, now
        ));
        // Existing disabled HRM user who was reactivated in QSystem
        IdentityRecordEntity existingToEnable = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(), tenant.getId(), "NV-004", tenant.getIssuerUrl(), "kc-sub-004",
                "d@qtsgroup.vn", "Pham Thi D", IdentitySource.HRM, 10L, IdentityStatus.DISABLED, false, now, now
        ));
        // Orphaned HRM user no longer in QSystem -> should be disabled
        IdentityRecordEntity orphanUser = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(), tenant.getId(), "NV-ORPHAN", tenant.getIssuerUrl(), "kc-sub-orphan",
                "orphan@qtsgroup.vn", "Orphan User", IdentitySource.HRM, 5L, IdentityStatus.ACTIVE, false, now, now
        ));
        // Active tenant admin NOT in QSystem -> must NOT be locked out
        IdentityRecordEntity protectedAdmin = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(), tenant.getId(), "NV-ADMIN", tenant.getIssuerUrl(), "kc-sub-admin",
                "tenant-admin@qtsgroup.vn", "Tenant Admin", IdentitySource.HRM, 1L, IdentityStatus.ACTIVE, false, now, now
        ));
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), tenant.getIssuerUrl(), "kc-sub-admin", "tenant-admin@qtsgroup.vn",
                AdminRole.TENANT_ADMIN, tenant.getId(), true, now
        ));

        when(keycloakAdminGateway.createUser(eq(tenant.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn("kc-sub-new-001");

        when(qSystemHrmGateway.fetchEmployees(tenant.getSlug())).thenReturn(List.of(
                new QSystemHrmGateway.QSystemEmployeeRecord(
                        "u-001", "NV-001", "new.a@qtsgroup.vn", "Nguyen Van A", "ACTIVE", false, 100L, null, null
                ),
                new QSystemHrmGateway.QSystemEmployeeRecord(
                        "u-002", "NV-002", "new.b@qtsgroup.vn", "Tran Thi B", "ACTIVE", false, 101L,
                        tenant.getIssuerUrl(), existingUpdated.getSubject()
                ),
                new QSystemHrmGateway.QSystemEmployeeRecord(
                        "u-003", "NV-003", "c@qtsgroup.vn", "Le Van C", "SUSPENDED", false, 102L,
                        tenant.getIssuerUrl(), existingToDisable.getSubject()
                ),
                new QSystemHrmGateway.QSystemEmployeeRecord(
                        "u-004", "NV-004", "d@qtsgroup.vn", "Pham Thi D", "ACTIVE", false, 103L,
                        tenant.getIssuerUrl(), existingToEnable.getSubject()
                )
        ));

        mockMvc.perform(post("/api/v1/admin/hrm/sync")
                        .contentType(MediaType.APPLICATION_JSON)
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(globalAdmin.subject())
                                .claim("auth_time", Instant.now().minusSeconds(10).getEpochSecond()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authoritativeOnly").value(true))
                .andExpect(jsonPath("$.qsystemEnabled").value(true))
                .andExpect(jsonPath("$.lastSyncOutcome").value("SUCCESS"))
                .andExpect(jsonPath("$.lastStats.totalHrmUsers").value(4))
                .andExpect(jsonPath("$.lastStats.created").value(1))
                .andExpect(jsonPath("$.lastStats.updated").value(1))
                .andExpect(jsonPath("$.lastStats.disabled").value(2))
                .andExpect(jsonPath("$.lastStats.enabled").value(1))
                .andExpect(jsonPath("$.lastStats.linked").value(1))
                .andExpect(jsonPath("$.lastStats.failed").value(0));

        // Verify newly created user notified back to QSystem for sso_identity_links
        ArgumentCaptor<QSystemHrmGateway.QSystemIdentityLinkPayload> linkCaptor =
                ArgumentCaptor.forClass(QSystemHrmGateway.QSystemIdentityLinkPayload.class);
        verify(qSystemHrmGateway).notifyIdentityLink(linkCaptor.capture());
        assertThat(linkCaptor.getValue().userId()).isEqualTo("u-001");
        assertThat(linkCaptor.getValue().subject()).isEqualTo("kc-sub-new-001");

        assertThat(identityRecordRepository.findByTenantIdAndEmployeeCode(tenant.getId(), "NV-001"))
                .get().extracting(IdentityRecordEntity::getStatus).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(identityRecordRepository.findById(existingUpdated.getId()))
                .get().extracting(IdentityRecordEntity::getEmail, IdentityRecordEntity::getFullName)
                .containsExactly("new.b@qtsgroup.vn", "Tran Thi B");
        assertThat(identityRecordRepository.findById(existingToDisable.getId()))
                .get().extracting(IdentityRecordEntity::getStatus).isEqualTo(IdentityStatus.DISABLED);
        assertThat(identityRecordRepository.findById(existingToEnable.getId()))
                .get().extracting(IdentityRecordEntity::getStatus).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(identityRecordRepository.findById(orphanUser.getId()))
                .get().extracting(IdentityRecordEntity::getStatus).isEqualTo(IdentityStatus.DISABLED);
        assertThat(identityRecordRepository.findById(protectedAdmin.getId()))
                .get().extracting(IdentityRecordEntity::getStatus).isEqualTo(IdentityStatus.ACTIVE);

        // Status endpoint reflects latest sync snapshot
        mockMvc.perform(get("/api/v1/admin/hrm/status")
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(globalAdmin.subject()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastSyncTrigger").value("MANUAL"))
                .andExpect(jsonPath("$.lastSyncOutcome").value("SUCCESS"));
    }
}
