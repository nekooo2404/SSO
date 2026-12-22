package vn.company.sso.management.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.management.audit.AuditLogEntity;
import vn.company.sso.management.audit.AuditLogRepository;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.StepUpRequiredException;
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalService;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakOperationException;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
import vn.company.sso.management.outbox.EventDeliveryEntity;
import vn.company.sso.management.outbox.EventDeliveryRepository;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IdentityLifecycleTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private HrmSyncService hrmSyncService;

    @Autowired
    private UserAdminService userAdminService;

    @Autowired
    private IdentityRecordRepository identityRecordRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private EventDeliveryRepository eventDeliveryRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private TenantEntity tenantA;
    private TenantEntity tenantB;
    private AdminPrincipal tenantAAdmin1;
    private AdminPrincipal tenantAAdmin2;
    private AdminPrincipal tenantBAdmin;
    private AdminPrincipal globalAdmin;

    @BeforeEach
    void setUp() {
        reset(keycloakAdminGateway, secretStore);
        when(secretStore.getSecret(anyString())).thenReturn(Optional.empty());

        tenantA = createTenant("cty-a-" + shortId(), TenantStatus.ACTIVE);
        tenantB = createTenant("cty-b-" + shortId(), TenantStatus.ACTIVE);

        tenantAAdmin1 = createAdminPrincipal(tenantA.getIssuerUrl(), "ta-a1-" + shortId(),
                "ta-a1@cty-a.vn", AdminRole.TENANT_ADMIN, tenantA.getId());
        tenantAAdmin2 = createAdminPrincipal(tenantA.getIssuerUrl(), "ta-a2-" + shortId(),
                "ta-a2@cty-a.vn", AdminRole.TENANT_ADMIN, tenantA.getId());
        tenantBAdmin = createAdminPrincipal(tenantB.getIssuerUrl(), "ta-b1-" + shortId(),
                "ta-b1@cty-b.vn", AdminRole.TENANT_ADMIN, tenantB.getId());
        globalAdmin = createAdminPrincipal(PLATFORM_ISS, "ga-" + shortId(),
                "ga@company.vn", AdminRole.GLOBAL_ADMIN, null);
    }

    @Test
    void hrmUserCreatedCreatesKeycloakUserSendsExecuteActionsEmailPersistsHrmAndEnqueuesOutbox() {
        String kcSub = "kc-sub-" + shortId();
        String opId = "op-hrm-create-" + shortId();
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn(kcSub);

        HrmSyncResult result = hrmSyncService.processEvent(
                new HrmIdentityEventRequest(
                        opId,
                        tenantA.getSlug(),
                        "EMP-001",
                        1L,
                        HrmEventType.USER_CREATED,
                        "alice@cty-a.vn",
                        "Alice",
                        "Nguyen"
                ),
                "idem-" + opId
        );

        assertThat(result.outcome()).isEqualTo("PROCESSED");
        assertThat(result.issuer()).isEqualTo(tenantA.getIssuerUrl());
        assertThat(result.subject()).isEqualTo(kcSub);
        assertThat(result.status()).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(result.sourceVersion()).isEqualTo(1L);
        assertThat(result.outboxEventId()).isNotBlank();

        ArgumentCaptor<KeycloakUserRequest> reqCaptor = ArgumentCaptor.forClass(KeycloakUserRequest.class);
        verify(keycloakAdminGateway).createUser(eq(tenantA.getSlug()), reqCaptor.capture());
        assertThat(reqCaptor.getValue().username()).isEqualTo("EMP-001");
        assertThat(reqCaptor.getValue().email()).isEqualTo("alice@cty-a.vn");
        assertThat(reqCaptor.getValue().enabled()).isTrue();
        assertThat(reqCaptor.getValue().requiredActions())
                .containsExactly("UPDATE_PASSWORD", "CONFIGURE_TOTP");

        verify(keycloakAdminGateway).sendExecuteActionsEmail(
                eq(tenantA.getSlug()),
                eq(kcSub),
                eq(List.of("UPDATE_PASSWORD", "CONFIGURE_TOTP"))
        );

        IdentityRecordEntity saved = identityRecordRepository
                .findByTenantIdAndEmployeeCode(tenantA.getId(), "EMP-001")
                .orElseThrow();
        assertThat(saved.getIdentitySource()).isEqualTo(IdentitySource.HRM);
        assertThat(saved.getStatus()).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(saved.getIssuer()).isEqualTo(tenantA.getIssuerUrl());
        assertThat(saved.getSubject()).isEqualTo(kcSub);
        assertThat(saved.getFullName()).isEqualTo("Alice Nguyen");
        assertThat(saved.getSourceVersion()).isEqualTo(1L);

        List<OutboxEventEntity> outbox = outboxService.listOutboxEvents(tenantA.getId());
        assertThat(outbox).anySatisfy(evt -> {
            assertThat(evt.getEventType()).isEqualTo("USER_CREATED");
            assertThat(evt.getSubject()).isEqualTo(kcSub);
            assertThat(evt.getIssuer()).isEqualTo(tenantA.getIssuerUrl());
            assertThat(evt.getEventVersion()).isEqualTo(1L);
        });
    }

    @Test
    void hrmUserCreatedPersistsIdentityAndAuditsWarningWhenExecuteActionsEmailFails() {
        String kcSub = "kc-sub-smtp-" + shortId();
        String opId = "op-hrm-smtp-" + shortId();
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn(kcSub);
        doThrow(new KeycloakOperationException("SMTP server unavailable", 502, true))
                .when(keycloakAdminGateway)
                .sendExecuteActionsEmail(eq(tenantA.getSlug()), eq(kcSub), anyList());

        HrmSyncResult result = hrmSyncService.processEvent(
                new HrmIdentityEventRequest(
                        opId,
                        tenantA.getSlug(),
                        "EMP-SMTP",
                        1L,
                        HrmEventType.USER_CREATED,
                        "smtp@cty-a.vn",
                        "Smtp",
                        "User"
                ),
                "idem-" + opId
        );

        assertThat(result.outcome()).isEqualTo("PROCESSED");
        assertThat(identityRecordRepository.findByTenantIdAndEmployeeCode(tenantA.getId(), "EMP-SMTP"))
                .isPresent();
        List<AuditLogEntity> audits = auditLogRepository.findByOperationIdOrderByCreatedAtDesc(opId);
        assertThat(audits).anySatisfy(a -> assertThat(a.getOutcome()).isEqualTo("WARNING"));
    }

    @Test
    void hrmStaleOrDuplicateSourceVersionReturnsIgnoredStaleWithoutKeycloakOrDbMutation() {
        String kcSub = "kc-sub-ver-" + shortId();
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn(kcSub);

        hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-v1", tenantA.getSlug(), "EMP-VER", 1L,
                        HrmEventType.USER_CREATED, "ver@cty-a.vn", "Ver", "One"),
                "idem-v1"
        );
        hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-v3", tenantA.getSlug(), "EMP-VER", 3L,
                        HrmEventType.USER_DISABLED, null, null, null),
                "idem-v3"
        );

        reset(keycloakAdminGateway);

        // Stale USER_ENABLED with version 2 (<= 3) MUST NOT re-enable the disabled user
        HrmSyncResult staleEnable = hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-v2-stale", tenantA.getSlug(), "EMP-VER", 2L,
                        HrmEventType.USER_ENABLED, null, null, null),
                "idem-v2-stale"
        );
        assertThat(staleEnable.outcome()).isEqualTo("IGNORED_STALE");
        assertThat(staleEnable.status()).isEqualTo(IdentityStatus.DISABLED);

        // Equal sourceVersion (3 == 3) MUST also return IGNORED_STALE
        HrmSyncResult dupDisable = hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-v3-dup", tenantA.getSlug(), "EMP-VER", 3L,
                        HrmEventType.USER_DISABLED, null, null, null),
                "idem-v3-dup"
        );
        assertThat(dupDisable.outcome()).isEqualTo("IGNORED_STALE");

        verifyNoInteractions(keycloakAdminGateway);
        IdentityRecordEntity persisted = identityRecordRepository
                .findByTenantIdAndEmployeeCode(tenantA.getId(), "EMP-VER")
                .orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(IdentityStatus.DISABLED);
        assertThat(persisted.getSourceVersion()).isEqualTo(3L);
    }

    @Test
    void hrmUserUpdatedPreservesImmutableIssuerAndSubject() {
        String kcSub = "kc-sub-imm-" + shortId();
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn(kcSub);

        hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-imm-1", tenantA.getSlug(), "EMP-IMM", 1L,
                        HrmEventType.USER_CREATED, "old@cty-a.vn", "Old", "Name"),
                "idem-imm-1"
        );

        HrmSyncResult updated = hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-imm-2", tenantA.getSlug(), "EMP-IMM", 2L,
                        HrmEventType.USER_UPDATED, "new@cty-a.vn", "New", "Name"),
                "idem-imm-2"
        );

        assertThat(updated.outcome()).isEqualTo("PROCESSED");
        assertThat(updated.issuer()).isEqualTo(tenantA.getIssuerUrl());
        assertThat(updated.subject()).isEqualTo(kcSub);

        ArgumentCaptor<KeycloakUserRequest> updateReqCaptor = ArgumentCaptor.forClass(KeycloakUserRequest.class);
        verify(keycloakAdminGateway).updateUser(eq(tenantA.getSlug()), eq(kcSub), updateReqCaptor.capture());
        assertThat(updateReqCaptor.getValue().requiredActions()).isNull();

        IdentityRecordEntity record = identityRecordRepository
                .findByTenantIdAndEmployeeCode(tenantA.getId(), "EMP-IMM")
                .orElseThrow();
        assertThat(record.getEmail()).isEqualTo("new@cty-a.vn");
        assertThat(record.getFullName()).isEqualTo("New Name");
        assertThat(record.getIssuer()).isEqualTo(tenantA.getIssuerUrl());
        assertThat(record.getSubject()).isEqualTo(kcSub);
        assertThat(record.getSourceVersion()).isEqualTo(2L);

        assertThat(outboxService.listOutboxEvents(tenantA.getId()))
                .anySatisfy(evt -> {
                    assertThat(evt.getEventType()).isEqualTo("USER_UPDATED");
                    assertThat(evt.getSubject()).isEqualTo(kcSub);
                });
    }

    @Test
    void hrmUserDisabledLocksAndRevokesAndNewerUserEnabledUnlocksWithoutGrantingRoles() {
        String kcSub = "kc-sub-toggle-" + shortId();
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn(kcSub);

        hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-tog-1", tenantA.getSlug(), "EMP-TOG", 1L,
                        HrmEventType.USER_CREATED, "tog@cty-a.vn", "Toggle", "User"),
                "idem-tog-1"
        );

        HrmSyncResult disabled = hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-tog-2", tenantA.getSlug(), "EMP-TOG", 2L,
                        HrmEventType.USER_DISABLED, null, null, null),
                "idem-tog-2"
        );
        assertThat(disabled.outcome()).isEqualTo("PROCESSED");
        assertThat(disabled.status()).isEqualTo(IdentityStatus.DISABLED);
        verify(keycloakAdminGateway).setUserEnabled(tenantA.getSlug(), kcSub, false);
        verify(keycloakAdminGateway).revokeUserSessions(tenantA.getSlug(), kcSub);

        HrmSyncResult enabled = hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-tog-3", tenantA.getSlug(), "EMP-TOG", 3L,
                        HrmEventType.USER_ENABLED, null, null, null),
                "idem-tog-3"
        );
        assertThat(enabled.outcome()).isEqualTo("PROCESSED");
        assertThat(enabled.status()).isEqualTo(IdentityStatus.ACTIVE);
        verify(keycloakAdminGateway).setUserEnabled(tenantA.getSlug(), kcSub, true);

        // Unlocking must never create or modify admin bindings or grant roles
        assertThat(adminBindingRepository.findByIssuerAndSubjectAndActiveTrue(tenantA.getIssuerUrl(), kcSub))
                .isEmpty();

        List<OutboxEventEntity> outbox = outboxService.listOutboxEvents(tenantA.getId());
        assertThat(outbox).extracting(OutboxEventEntity::getEventType)
                .contains("USER_CREATED", "USER_DISABLED", "USER_ENABLED");
    }

    @Test
    void adminPatchOnHrmUserProfileThrowsForbiddenHrmSourceReadOnlyAndWritesDeniedAuditWithoutKeycloak() throws Exception {
        IdentityRecordEntity hrmUser = createHrmIdentity(tenantA, "EMP-RO", "ro@cty-a.vn", "Read Only");
        reset(keycloakAdminGateway);

        String corrId = "corr-hrm-ro-" + shortId();
        mockMvc.perform(patch("/api/v1/admin/users/{id}", hrmUser.getId())
                        .header(CorrelationIdFilter.HEADER_NAME, corrId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "hijack@cty-a.vn",
                                  "expectedVersion": %d
                                }
                                """.formatted(hrmUser.getVersion()))
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("HRM_SOURCE_READ_ONLY")));

        verifyNoInteractions(keycloakAdminGateway);

        List<AuditLogEntity> audits = auditLogRepository.findByCorrelationIdOrderByCreatedAtDesc(corrId);
        assertThat(audits).anySatisfy(a -> {
            assertThat(a.getOutcome()).isEqualTo("DENIED");
            assertThat(a.getDetailsJson()).contains("HRM_SOURCE_READ_ONLY");
            assertThat(a.getActorSub()).isEqualTo(tenantAAdmin1.subject());
        });

        // Legal hold toggle on HRM user requires fresh step-up MFA and succeeds when fresh
        AdminPrincipal staleAdmin = new AdminPrincipal(
                tenantAAdmin1.issuer(), tenantAAdmin1.subject(), tenantAAdmin1.email(),
                tenantAAdmin1.role(), tenantAAdmin1.tenantId(), Instant.now().minus(Duration.ofMinutes(30))
        );
        assertThatThrownBy(() -> userAdminService.updateUser(
                staleAdmin, hrmUser.getId(), new UserAdminService.UpdateUserCmd(null, null, null, true, hrmUser.getVersion())
        )).isInstanceOf(StepUpRequiredException.class);

        IdentityRecordEntity held = userAdminService.updateUser(
                tenantAAdmin1, hrmUser.getId(), new UserAdminService.UpdateUserCmd(null, null, null, true, hrmUser.getVersion())
        );
        assertThat(held.isLegalHold()).isTrue();
    }

    @Test
    void tenantAdminCrossTenantUserAccessThrowsForbiddenAndWritesDeniedAudit() {
        IdentityRecordEntity hrmUserInA = createHrmIdentity(tenantA, "EMP-XTEN", "xten@cty-a.vn", "Cross Tenant");
        reset(keycloakAdminGateway);

        // Even with a profile edit on HRM user & stale version, tenant scope MUST be checked FIRST
        assertThatThrownBy(() -> userAdminService.updateUser(
                tenantBAdmin,
                hrmUserInA.getId(),
                new UserAdminService.UpdateUserCmd("evil@cty-b.vn", null, null, null, 999L)
        )).isInstanceOf(ForbiddenException.class);

        assertThatThrownBy(() -> userAdminService.revokeSessions(tenantBAdmin, hrmUserInA.getId()))
                .isInstanceOf(ForbiddenException.class);

        assertThatThrownBy(() -> userAdminService.resetMfa(tenantBAdmin, hrmUserInA.getId()))
                .isInstanceOf(ForbiddenException.class);

        assertThatThrownBy(() -> userAdminService.requestDelete(tenantBAdmin, hrmUserInA.getId(), "op-xten-del"))
                .isInstanceOf(ForbiddenException.class);

        assertThatThrownBy(() -> userAdminService.listUsers(tenantBAdmin, tenantA.getId()))
                .isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(keycloakAdminGateway);

        List<AuditLogEntity> audits = auditLogRepository.findByOperationIdOrderByCreatedAtDesc("op-xten-del");
        assertThat(audits).anySatisfy(a -> {
            assertThat(a.getOutcome()).isEqualTo("DENIED");
            assertThat(a.getActorSub()).isEqualTo(tenantBAdmin.subject());
            assertThat(a.getTenantId()).isEqualTo(tenantA.getId());
        });
    }

    @Test
    void deleteRequestRejectsLastActiveTenantAdminAndLegalHoldUsers() {
        // Create a dedicated tenant with ONLY ONE active TENANT_ADMIN
        TenantEntity soloTenant = createTenant("cty-solo-" + shortId(), TenantStatus.ACTIVE);
        IdentityRecordEntity soloAdminIdentity = createHrmIdentity(soloTenant, "EMP-SOLO-ADMIN", "solo@cty-solo.vn", "Solo Admin");
        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(),
                soloAdminIdentity.getIssuer(),
                soloAdminIdentity.getSubject(),
                soloAdminIdentity.getEmail(),
                AdminRole.TENANT_ADMIN,
                soloTenant.getId(),
                true,
                Instant.now()
        ));

        // Attempting to delete the last active TENANT_ADMIN -> 409 LAST_ADMIN
        assertThatThrownBy(() -> userAdminService.requestDelete(
                globalAdmin, soloAdminIdentity.getId(), "op-last-admin-" + shortId()
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("LAST_ADMIN");

        // Regular user under legalHold=true -> 409 LEGAL_HOLD
        IdentityRecordEntity heldUser = createHrmIdentity(tenantA, "EMP-HELD", "held@cty-a.vn", "Held User");
        heldUser = userAdminService.updateUser(
                tenantAAdmin1,
                heldUser.getId(),
                new UserAdminService.UpdateUserCmd(null, null, null, true, heldUser.getVersion())
        );
        UUID heldId = heldUser.getId();

        assertThatThrownBy(() -> userAdminService.requestDelete(
                tenantAAdmin1, heldId, "op-legal-hold-" + shortId()
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("LEGAL_HOLD");

        // HRM USER_DELETED on legalHold=true user also rejects with 409
        assertThatThrownBy(() -> hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-hrm-hold", tenantA.getSlug(), "EMP-HELD", 10L,
                        HrmEventType.USER_DELETED, null, null, null),
                "idem-hrm-hold"
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("LEGAL_HOLD");
    }

    @Test
    void approvedUserDeleteSoftLocksWaitsForAppAckThenDeletesKeycloakAnonymizesPiiAndDeactivatesBindings() throws Exception {
        IdentityRecordEntity victim = createHrmIdentity(tenantA, "EMP-DEL", "victim@cty-a.vn", "Victim Employee");
        // Give victim an active TENANT_ADMIN binding (tenantA already has 2 other active TENANT_ADMINs, so deleting is allowed)
        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(),
                victim.getIssuer(),
                victim.getSubject(),
                victim.getEmail(),
                AdminRole.TENANT_ADMIN,
                tenantA.getId(),
                true,
                Instant.now()
        ));

        // Insert an ACTIVE downstream app so OutboxService creates a PENDING delivery row
        UUID appId = UUID.randomUUID();
        Timestamp nowTs = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO applications (id, tenant_id, app_code, environment, client_id, display_name, owner_email, fqdn, redirect_uris, status, version, created_at, updated_at) " +
                        "VALUES (?, ?, 'erp', 'PROD', ?, 'Demo ERP', 'owner@cty-a.vn', 'erp.cty-a.vn', '[\"https://erp.cty-a.vn/cb\"]', 'ACTIVE', 0, ?, ?)",
                appId, tenantA.getId(), tenantA.getSlug() + "-erp-prod", nowTs, nowTs
        );

        reset(keycloakAdminGateway);

        String opId = "op-user-del-" + shortId();
        UserAdminService.UserApprovalSubmission submission =
                userAdminService.requestDelete(tenantAAdmin1, victim.getId(), opId);
        assertThat(submission.approvalRequest().getStatus()).isEqualTo(ApprovalStatus.PENDING);

        // Second TENANT_ADMIN approves USER_DELETE (SoD respected)
        ApprovalRequestEntity approved = approvalService.approve(
                submission.approvalRequest().getId(),
                tenantAAdmin2,
                submission.approvalRequest().getVersion(),
                "Approved employee offboarding"
        );
        assertThat(approved.getStatus()).isEqualTo(ApprovalStatus.EXECUTED);

        // Verify soft-lock + session revoke + DELETING + USER_DISABLED outbox event
        verify(keycloakAdminGateway).setUserEnabled(tenantA.getSlug(), victim.getSubject(), false);
        verify(keycloakAdminGateway).revokeUserSessions(tenantA.getSlug(), victim.getSubject());

        IdentityRecordEntity deleting = identityRecordRepository.findById(victim.getId()).orElseThrow();
        assertThat(deleting.getStatus()).isEqualTo(IdentityStatus.DELETING);

        OutboxEventEntity disabledEvt = outboxService.listOutboxEvents(tenantA.getId()).stream()
                .filter(e -> "USER_DISABLED".equals(e.getEventType()) && victim.getSubject().equals(e.getSubject()))
                .findFirst()
                .orElseThrow();
        List<EventDeliveryEntity> deliveries = outboxService.listDeliveries(disabledEvt.getEventId());
        assertThat(deliveries).hasSize(1);
        assertThat(deliveries.get(0).getStatus()).isEqualTo("PENDING");

        // Finalize while delivery is PENDING -> stays DELETING, returns 202 PENDING_ACK, never calls deleteUser
        mockMvc.perform(post("/api/v1/admin/users/{id}/finalize-delete", victim.getId())
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_ACK"))
                .andExpect(jsonPath("$.finalized").value(false))
                .andExpect(jsonPath("$.user.status").value("DELETING"));

        verify(keycloakAdminGateway, never()).deleteUser(anyString(), anyString());

        // Mark delivery ACKED
        EventDeliveryEntity delivery = deliveries.get(0);
        delivery.setStatus("ACKED");
        delivery.setAckedAt(Instant.now());
        delivery.setUpdatedAt(Instant.now());
        eventDeliveryRepository.saveAndFlush(delivery);

        // Finalize after ACK -> deletes in Keycloak, anonymizes PII, marks DELETED, deactivates admin_bindings
        mockMvc.perform(post("/api/v1/admin/users/{id}/finalize-delete", victim.getId())
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.finalized").value(true))
                .andExpect(jsonPath("$.user.status").value("DELETED"));

        verify(keycloakAdminGateway).deleteUser(tenantA.getSlug(), victim.getSubject());

        IdentityRecordEntity deleted = identityRecordRepository.findById(victim.getId()).orElseThrow();
        assertThat(deleted.getStatus()).isEqualTo(IdentityStatus.DELETED);
        assertThat(deleted.getEmail()).doesNotContain("victim@cty-a.vn");
        assertThat(deleted.getFullName()).doesNotContain("Victim");
        assertThat(adminBindingRepository.findByIssuerAndSubjectAndActiveTrue(victim.getIssuer(), victim.getSubject()))
                .isEmpty();
    }

    @Test
    void localUserLifecycleRevokeSessionsResetMfaAndHrmControllerEndpointWorkEndToEnd() throws Exception {
        // 1. Create LOCAL user via HTTP
        String kcLocalSub = "kc-local-" + shortId();
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn(kcLocalSub);

        var createResult = mockMvc.perform(post("/api/v1/admin/users/local")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "%s",
                                  "employeeCode": "LOCAL-001",
                                  "email": "contractor@cty-a.vn",
                                  "firstName": "Local",
                                  "lastName": "Contractor"
                                }
                                """.formatted(tenantA.getId()))
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.identitySource").value("LOCAL"))
                .andExpect(jsonPath("$.subject").value(kcLocalSub))
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(createResult.getResponse().getContentAsString());
        UUID localUserId = UUID.fromString(createdJson.path("id").asText());
        long version = createdJson.path("version").asLong();

        // Duplicate employeeCode -> 409 Conflict
        mockMvc.perform(post("/api/v1/admin/users/local")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "%s",
                                  "employeeCode": "LOCAL-001",
                                  "email": "dup@cty-a.vn",
                                  "firstName": "Dup",
                                  "lastName": "User"
                                }
                                """.formatted(tenantA.getId()))
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isConflict());

        // Edit LOCAL user profile with valid expectedVersion -> 200 preserving (issuer, subject)
        mockMvc.perform(patch("/api/v1/admin/users/{id}", localUserId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "updated-contractor@cty-a.vn",
                                  "firstName": "Updated",
                                  "lastName": "Contractor",
                                  "expectedVersion": %d
                                }
                                """.formatted(version))
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("updated-contractor@cty-a.vn"))
                .andExpect(jsonPath("$.subject").value(kcLocalSub))
                .andExpect(jsonPath("$.issuer").value(tenantA.getIssuerUrl()));

        ArgumentCaptor<KeycloakUserRequest> localUpdateCaptor = ArgumentCaptor.forClass(KeycloakUserRequest.class);
        verify(keycloakAdminGateway).updateUser(eq(tenantA.getSlug()), eq(kcLocalSub), localUpdateCaptor.capture());
        assertThat(localUpdateCaptor.getValue().requiredActions()).isNull();

        // Stale expectedVersion on LOCAL user -> 409 Conflict
        mockMvc.perform(patch("/api/v1/admin/users/{id}", localUserId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "stale@cty-a.vn",
                                  "expectedVersion": %d
                                }
                                """.formatted(version))
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isConflict());

        // Revoke sessions -> 200 + SESSION_REVOKED outbox event
        mockMvc.perform(post("/api/v1/admin/users/{id}/revoke-sessions", localUserId)
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SESSION_REVOKED"));

        verify(keycloakAdminGateway, times(1)).revokeUserSessions(tenantA.getSlug(), kcLocalSub);
        assertThat(outboxService.listOutboxEvents(tenantA.getId()))
                .anySatisfy(e -> assertThat(e.getEventType()).isEqualTo("SESSION_REVOKED"));

        // Reset MFA with stale auth_time -> 403 STEP_UP_REQUIRED; with fresh auth_time -> 200
        mockMvc.perform(post("/api/v1/admin/users/{id}/reset-mfa", localUserId)
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minus(Duration.ofMinutes(30)).getEpochSecond()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("STEP_UP_REQUIRED"));

        mockMvc.perform(post("/api/v1/admin/users/{id}/reset-mfa", localUserId)
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MFA_RESET_INITIATED"));

        verify(keycloakAdminGateway).sendExecuteActionsEmail(tenantA.getSlug(), kcLocalSub, List.of("CONFIGURE_TOTP"));

        // GET /api/v1/admin/users restricted to tenantA for tenantAAdmin1
        mockMvc.perform(get("/api/v1/admin/users")
                        .with(jwt().jwt(j -> j
                                .issuer(tenantA.getIssuerUrl())
                                .subject(tenantAAdmin1.subject())
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + localUserId + "')]").exists());

        // POST /api/v1/hrm/identity-events via MockMvc with valid JWT scope + HMAC + Idempotency-Key
        String signingKey = "test-hrm-hmac-secret";
        when(secretStore.getSecret("sso/hrm/hmac")).thenReturn(Optional.of(Map.of("signing_key", signingKey)));
        String hrmKcSub = "kc-hrm-http-" + shortId();
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn(hrmKcSub);

        String hrmBody = """
                {
                  "operationId": "op-http-hrm-1",
                  "tenantSlug": "%s",
                  "employeeCode": "EMP-HTTP-1",
                  "sourceVersion": 1,
                  "eventType": "USER_CREATED",
                  "email": "http-emp@cty-a.vn",
                  "firstName": "Http",
                  "lastName": "Employee"
                }
                """.formatted(tenantA.getSlug());
        String sig = HexFormat.of().formatHex(computeHmacSha256(signingKey, hrmBody.getBytes(StandardCharsets.UTF_8)));

        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(hrmBody)
                        .header("Idempotency-Key", "idem-http-hrm-1")
                        .header("X-HRM-Signature", sig)
                        .with(jwt()
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                                .jwt(j -> j
                                        .issuer(PLATFORM_ISS)
                                        .audience(List.of("management-api"))
                                        .claim("scope", "hrm:sync"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("PROCESSED"))
                .andExpect(jsonPath("$.subject").value(hrmKcSub));

        // DevHrmSimulatorController MUST NOT be active outside @Profile("dev")
        assertThat(applicationContext.getBeansOfType(DevHrmSimulatorController.class)).isEmpty();
    }

    @Test
    void userDeleteExecutorReChecksLegalHoldAndLastAdminAtApprovalExecutionTime() {
        // Case 1: legalHold enabled AFTER delete-request submitted, BEFORE approval
        IdentityRecordEntity user = createHrmIdentity(tenantA, "EMP-TOCTOU-HOLD", "toctou-hold@cty-a.vn", "Toctou Hold");
        UserAdminService.UserApprovalSubmission sub1 =
                userAdminService.requestDelete(tenantAAdmin1, user.getId(), "op-toctou-hold-" + shortId());

        userAdminService.updateUser(
                tenantAAdmin1,
                user.getId(),
                new UserAdminService.UpdateUserCmd(null, null, null, true, user.getVersion())
        );
        reset(keycloakAdminGateway);

        assertThatThrownBy(() -> approvalService.approve(
                sub1.approvalRequest().getId(),
                tenantAAdmin2,
                sub1.approvalRequest().getVersion(),
                "Trying to approve after legalHold toggled on"
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("LEGAL_HOLD");
        verifyNoInteractions(keycloakAdminGateway);

        // Case 2: user becomes the last active TENANT_ADMIN AFTER delete-request submitted, BEFORE approval
        TenantEntity twoAdminTenant = createTenant("cty-two-" + shortId(), TenantStatus.ACTIVE);
        IdentityRecordEntity admin1Identity = createHrmIdentity(twoAdminTenant, "EMP-ADM1", "adm1@cty-two.vn", "Admin One");
        AdminBindingEntity admin1Binding = adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), admin1Identity.getIssuer(), admin1Identity.getSubject(),
                admin1Identity.getEmail(), AdminRole.TENANT_ADMIN, twoAdminTenant.getId(), true, Instant.now()
        ));
        AdminBindingEntity admin2Binding = adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), twoAdminTenant.getIssuerUrl(), "sub-adm2-" + shortId(),
                "adm2@cty-two.vn", AdminRole.TENANT_ADMIN, twoAdminTenant.getId(), true, Instant.now()
        ));

        UserAdminService.UserApprovalSubmission sub2 =
                userAdminService.requestDelete(globalAdmin, admin1Identity.getId(), "op-toctou-last-" + shortId());

        // Deactivate the second admin before approval -> admin1 is now the LAST active TENANT_ADMIN
        admin2Binding.setActive(false);
        adminBindingRepository.saveAndFlush(admin2Binding);

        AdminPrincipal secondGlobalAdmin = createAdminPrincipal(
                PLATFORM_ISS, "ga-checker-" + shortId(), "ga-checker@company.vn", AdminRole.GLOBAL_ADMIN, null
        );
        reset(keycloakAdminGateway);

        assertThatThrownBy(() -> approvalService.approve(
                sub2.approvalRequest().getId(),
                secondGlobalAdmin,
                sub2.approvalRequest().getVersion(),
                "Trying to approve after user became last TENANT_ADMIN"
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("LAST_ADMIN");
        verifyNoInteractions(keycloakAdminGateway);
        assertThat(adminBindingRepository.findById(admin1Binding.getId()).orElseThrow().isActive()).isTrue();
    }

    @Test
    void hrmSyncRejectsInactiveTenantAndAllowsHrmUserDeletedFlow() {
        TenantEntity inactiveTenant = createTenant("cty-prov-" + shortId(), TenantStatus.PROVISIONING);
        assertThatThrownBy(() -> hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-inact", inactiveTenant.getSlug(), "EMP-INACT", 1L,
                        HrmEventType.USER_CREATED, "x@cty-prov.vn", "X", "Y"),
                "idem-inact"
        )).isInstanceOf(ConflictException.class);
        verifyNoInteractions(keycloakAdminGateway);

        // HRM USER_DELETED on non-held user -> disables, revokes sessions, sets DELETING, enqueues USER_DISABLED
        IdentityRecordEntity hrmUser = createHrmIdentity(tenantA, "EMP-HRM-DEL", "hrmdel@cty-a.vn", "Hrm Del");
        reset(keycloakAdminGateway);

        HrmSyncResult delResult = hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-hrm-del", tenantA.getSlug(), "EMP-HRM-DEL", 2L,
                        HrmEventType.USER_DELETED, null, null, null),
                "idem-hrm-del"
        );
        assertThat(delResult.outcome()).isEqualTo("PROCESSED");
        assertThat(delResult.status()).isEqualTo(IdentityStatus.DELETING);
        verify(keycloakAdminGateway).setUserEnabled(tenantA.getSlug(), hrmUser.getSubject(), false);
        verify(keycloakAdminGateway).revokeUserSessions(tenantA.getSlug(), hrmUser.getSubject());
        assertThat(outboxService.listOutboxEvents(tenantA.getId()))
                .anySatisfy(e -> {
                    assertThat(e.getEventType()).isEqualTo("USER_DISABLED");
                    assertThat(e.getSubject()).isEqualTo(hrmUser.getSubject());
                });
    }

    @Test
    void outboxEventVersionRemainsStrictlyMonotonicAcrossHrmRevokeSessionsAndUserDelete() {
        String kcSub = "kc-mono-" + shortId();
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn(kcSub);

        hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-mono-1", tenantA.getSlug(), "EMP-MONO", 1L,
                        HrmEventType.USER_CREATED, "mono@cty-a.vn", "Mono", "User"),
                "idem-mono-1"
        );
        hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-mono-50", tenantA.getSlug(), "EMP-MONO", 50L,
                        HrmEventType.USER_UPDATED, "mono50@cty-a.vn", "Mono", "Fifty"),
                "idem-mono-50"
        );

        IdentityRecordEntity user = identityRecordRepository
                .findByTenantIdAndEmployeeCode(tenantA.getId(), "EMP-MONO")
                .orElseThrow();
        assertThat(user.getSourceVersion()).isEqualTo(50L);

        // Two admin revokeSessions calls + approved USER_DELETE must emit strictly > 50 and strictly increasing versions
        UserAdminService.RevokeSessionsResult rev1 = userAdminService.revokeSessions(tenantAAdmin1, user.getId());
        UserAdminService.RevokeSessionsResult rev2 = userAdminService.revokeSessions(tenantAAdmin1, user.getId());

        UserAdminService.UserApprovalSubmission delSub =
                userAdminService.requestDelete(tenantAAdmin1, user.getId(), "op-mono-del-" + shortId());
        approvalService.approve(
                delSub.approvalRequest().getId(),
                tenantAAdmin2,
                delSub.approvalRequest().getVersion(),
                "Approved monotonic delete"
        );

        Map<String, OutboxEventEntity> byEventId = new java.util.HashMap<>();
        for (OutboxEventEntity evt : outboxService.listOutboxEvents(tenantA.getId())) {
            if (kcSub.equals(evt.getSubject())) {
                byEventId.put(evt.getEventId(), evt);
            }
        }

        OutboxEventEntity rev1Evt = byEventId.get(rev1.outboxEventId());
        OutboxEventEntity rev2Evt = byEventId.get(rev2.outboxEventId());
        OutboxEventEntity delEvt = byEventId.values().stream()
                .filter(e -> "USER_DISABLED".equals(e.getEventType()))
                .findFirst()
                .orElseThrow();

        assertThat(rev1Evt.getEventVersion()).isGreaterThan(50L);
        assertThat(rev2Evt.getEventVersion()).isGreaterThan(rev1Evt.getEventVersion());
        assertThat(delEvt.getEventVersion()).isGreaterThan(rev2Evt.getEventVersion());

        // HRM sourceVersion must NOT have been mutated by admin operations
        IdentityRecordEntity reloaded = identityRecordRepository.findById(user.getId()).orElseThrow();
        assertThat(reloaded.getSourceVersion()).isEqualTo(50L);
    }

    @Test
    void hrmInFlightEventsCannotResurrectConcurrentDeletingOrDeletedIdentity() {
        // Case 1: Concurrent transition to DELETING while USER_ENABLED Keycloak call is in flight
        IdentityRecordEntity deletingTarget = createHrmIdentity(tenantA, "EMP-RACE-DEL", "racedel@cty-a.vn", "Race Del");
        deletingTarget.setStatus(IdentityStatus.DISABLED);
        deletingTarget.setSourceVersion(2L);
        identityRecordRepository.saveAndFlush(deletingTarget);

        doAnswer(invocation -> {
            IdentityRecordEntity concurrent = identityRecordRepository.findById(deletingTarget.getId()).orElseThrow();
            concurrent.setStatus(IdentityStatus.DELETING);
            concurrent.setUpdatedAt(Instant.now());
            identityRecordRepository.saveAndFlush(concurrent);
            return null;
        }).when(keycloakAdminGateway).setUserEnabled(tenantA.getSlug(), deletingTarget.getSubject(), true);

        assertThatThrownBy(() -> hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-race-en", tenantA.getSlug(), "EMP-RACE-DEL", 3L,
                        HrmEventType.USER_ENABLED, null, null, null),
                "idem-race-en"
        )).isInstanceOf(ConflictException.class);

        IdentityRecordEntity afterDeletingRace = identityRecordRepository.findById(deletingTarget.getId()).orElseThrow();
        assertThat(afterDeletingRace.getStatus()).isEqualTo(IdentityStatus.DELETING);
        assertThat(afterDeletingRace.getSourceVersion()).isEqualTo(2L);
        assertThat(outboxService.listOutboxEvents(tenantA.getId()))
                .noneMatch(e -> "USER_ENABLED".equals(e.getEventType()) && deletingTarget.getSubject().equals(e.getSubject()));

        // Case 2: Concurrent transition to DELETED while USER_UPDATED Keycloak call is in flight
        IdentityRecordEntity deletedTarget = createHrmIdentity(tenantA, "EMP-RACE-UPD", "raceupd@cty-a.vn", "Race Upd");
        doAnswer(invocation -> {
            IdentityRecordEntity concurrent = identityRecordRepository.findById(deletedTarget.getId()).orElseThrow();
            concurrent.setStatus(IdentityStatus.DELETED);
            concurrent.setEmail("deleted-" + concurrent.getId() + "@anonymized.local");
            concurrent.setFullName("Deleted User");
            concurrent.setUpdatedAt(Instant.now());
            identityRecordRepository.saveAndFlush(concurrent);
            return null;
        }).when(keycloakAdminGateway).updateUser(eq(tenantA.getSlug()), eq(deletedTarget.getSubject()), any(KeycloakUserRequest.class));

        assertThatThrownBy(() -> hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-race-upd", tenantA.getSlug(), "EMP-RACE-UPD", 5L,
                        HrmEventType.USER_UPDATED, "resurrect@cty-a.vn", "Resurrect", "Attempt"),
                "idem-race-upd"
        )).isInstanceOf(ConflictException.class);

        IdentityRecordEntity afterDeletedRace = identityRecordRepository.findById(deletedTarget.getId()).orElseThrow();
        assertThat(afterDeletedRace.getStatus()).isEqualTo(IdentityStatus.DELETED);
        assertThat(afterDeletedRace.getEmail()).doesNotContain("resurrect@cty-a.vn");
    }

    @Test
    void sequentialDeletionOfTwoTenantAdminsBlocksSecondWithLastAdminAndHrmDeleteBlocksSoleAdmin() {
        TenantEntity twoAdminTenant = createTenant("cty-seq-" + shortId(), TenantStatus.ACTIVE);
        IdentityRecordEntity adminA = createHrmIdentity(twoAdminTenant, "EMP-SEQ-A", "a@cty-seq.vn", "Admin A");
        IdentityRecordEntity adminB = createHrmIdentity(twoAdminTenant, "EMP-SEQ-B", "b@cty-seq.vn", "Admin B");

        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), adminA.getIssuer(), adminA.getSubject(),
                adminA.getEmail(), AdminRole.TENANT_ADMIN, twoAdminTenant.getId(), true, Instant.now()
        ));
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), adminB.getIssuer(), adminB.getSubject(),
                adminB.getEmail(), AdminRole.TENANT_ADMIN, twoAdminTenant.getId(), true, Instant.now()
        ));

        AdminPrincipal peerGlobalAdmin = createAdminPrincipal(
                PLATFORM_ISS, "ga-seq-peer-" + shortId(), "ga-peer@company.vn", AdminRole.GLOBAL_ADMIN, null
        );

        // Request and approve deletion of admin A -> status becomes DELETING (binding still active until finalize)
        UserAdminService.UserApprovalSubmission subA =
                userAdminService.requestDelete(globalAdmin, adminA.getId(), "op-seq-a-" + shortId());
        approvalService.approve(
                subA.approvalRequest().getId(),
                peerGlobalAdmin,
                subA.approvalRequest().getVersion(),
                "Approve deleting first admin"
        );
        assertThat(identityRecordRepository.findById(adminA.getId()).orElseThrow().getStatus())
                .isEqualTo(IdentityStatus.DELETING);

        // Now admin B is the sole effective active TENANT_ADMIN -> requestDelete MUST reject with 409 LAST_ADMIN
        assertThatThrownBy(() -> userAdminService.requestDelete(
                globalAdmin, adminB.getId(), "op-seq-b-" + shortId()
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("LAST_ADMIN");

        // HRM USER_DELETED targeting admin B (sole remaining active TENANT_ADMIN) MUST also reject with 409 LAST_ADMIN
        reset(keycloakAdminGateway);
        String hrmDelOpId = "op-hrm-last-admin-" + shortId();
        assertThatThrownBy(() -> hrmSyncService.processEvent(
                new HrmIdentityEventRequest(hrmDelOpId, twoAdminTenant.getSlug(), "EMP-SEQ-B", 10L,
                        HrmEventType.USER_DELETED, null, null, null),
                "idem-" + hrmDelOpId
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("LAST_ADMIN");

        verifyNoInteractions(keycloakAdminGateway);
        assertThat(auditLogRepository.findByOperationIdOrderByCreatedAtDesc(hrmDelOpId))
                .anySatisfy(a -> {
                    assertThat(a.getOutcome()).isEqualTo("DENIED");
                    assertThat(a.getDetailsJson()).contains("LAST_ADMIN");
                });
        assertThat(identityRecordRepository.findById(adminB.getId()).orElseThrow().getStatus())
                .isEqualTo(IdentityStatus.ACTIVE);
    }

    @Test
    void staleConcurrentUserDisabledV2RacingWithUserEnabledV3ReconcilesBothDbAndKeycloakToActive() {
        IdentityRecordEntity user = createHrmIdentity(tenantA, "EMP-TOCTOU-V", "toctouv@cty-a.vn", "Toctou Version");
        assertThat(user.getSourceVersion()).isEqualTo(1L);
        assertThat(user.getStatus()).isEqualTo(IdentityStatus.ACTIVE);

        java.util.concurrent.atomic.AtomicBoolean keycloakEnabled = new java.util.concurrent.atomic.AtomicBoolean(true);

        // Simulate USER_ENABLED v3 winning the DB commit while USER_DISABLED v2 is calling Keycloak
        doAnswer(invocation -> {
            boolean enabled = invocation.getArgument(2);
            keycloakEnabled.set(enabled);
            if (!enabled) {
                IdentityRecordEntity winner = identityRecordRepository.findById(user.getId()).orElseThrow();
                if (winner.getSourceVersion() < 3L) {
                    winner.setStatus(IdentityStatus.ACTIVE);
                    winner.setSourceVersion(3L);
                    winner.setUpdatedAt(Instant.now());
                    identityRecordRepository.saveAndFlush(winner);
                    keycloakEnabled.set(true);
                }
            }
            return null;
        }).when(keycloakAdminGateway).setUserEnabled(eq(tenantA.getSlug()), eq(user.getSubject()), any(Boolean.class));

        HrmSyncResult result = hrmSyncService.processEvent(
                new HrmIdentityEventRequest("op-stale-disable-v2", tenantA.getSlug(), "EMP-TOCTOU-V", 2L,
                        HrmEventType.USER_DISABLED, null, null, null),
                "idem-stale-disable-v2"
        );

        assertThat(result.outcome()).isEqualTo(HrmSyncResult.OUTCOME_IGNORED_STALE);
        assertThat(result.status()).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(result.sourceVersion()).isEqualTo(3L);

        IdentityRecordEntity persisted = identityRecordRepository.findById(user.getId()).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(persisted.getSourceVersion()).isEqualTo(3L);
        assertThat(keycloakEnabled.get()).isTrue();
        verify(keycloakAdminGateway).setUserEnabled(tenantA.getSlug(), user.getSubject(), true);
    }

    private TenantEntity createTenant(String slug, TenantStatus status) {
        Instant now = Instant.now();
        return tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                "Tenant " + slug,
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/" + slug,
                "http://127.0.0.1:18080",
                "sso/tenants/" + slug + "/clients/admin-portal",
                status,
                false,
                now,
                now
        ));
    }

    private AdminPrincipal createAdminPrincipal(
            String issuer,
            String subject,
            String email,
            AdminRole role,
            UUID tenantId
    ) {
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(),
                issuer,
                subject,
                email,
                role,
                tenantId,
                true,
                Instant.now()
        ));
        return new AdminPrincipal(issuer, subject, email, role, tenantId, Instant.now().minusSeconds(30));
    }

    private IdentityRecordEntity createHrmIdentity(
            TenantEntity tenant,
            String empCode,
            String email,
            String fullName
    ) {
        String kcSub = "kc-" + empCode.toLowerCase() + "-" + shortId();
        Instant now = Instant.now();
        return identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                empCode,
                tenant.getIssuerUrl(),
                kcSub,
                email,
                fullName,
                IdentitySource.HRM,
                1L,
                IdentityStatus.ACTIVE,
                false,
                now,
                now
        ));
    }

    private static byte[] computeHmacSha256(String secret, byte[] payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return mac.doFinal(payload);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
