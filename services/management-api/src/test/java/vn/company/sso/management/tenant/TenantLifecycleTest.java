package vn.company.sso.management.tenant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;
import vn.company.sso.management.audit.AuditLogEntity;
import vn.company.sso.management.audit.AuditLogRepository;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.StepUpRequiredException;
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalRequestRepository;
import vn.company.sso.management.governance.ApprovalService;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.governance.OperationEntity;
import vn.company.sso.management.governance.OperationRepository;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.IdentitySource;
import vn.company.sso.management.identity.IdentityStatus;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakAdminHttpGateway;
import vn.company.sso.management.keycloak.KeycloakClientRequest;
import vn.company.sso.management.keycloak.KeycloakOperationException;
import vn.company.sso.management.keycloak.KeycloakProperties;
import vn.company.sso.management.keycloak.KeycloakReconciliationScheduler;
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

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TenantLifecycleTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantService tenantService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private ApprovalRequestRepository approvalRequestRepository;

    @Autowired
    private OperationRepository operationRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private IdentityRecordRepository identityRecordRepository;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private EventDeliveryRepository eventDeliveryRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private KeycloakReconciliationScheduler reconciliationScheduler;

    @Autowired
    private PhysicalInstanceProvisioner physicalInstanceProvisioner;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private AdminPrincipal globalMaker;
    private AdminPrincipal securityApprover;

    @BeforeEach
    void setUp() {
        reset(keycloakAdminGateway, secretStore);
        when(secretStore.getSecret(anyString())).thenReturn(Optional.empty());
        globalMaker = new AdminPrincipal(
                PLATFORM_ISS,
                "ga-maker-" + UUID.randomUUID(),
                "maker@company.vn",
                AdminRole.GLOBAL_ADMIN,
                null,
                Instant.now().minusSeconds(60),
                vn.company.sso.management.security.TestAuthSupport.LOA2_ACR
        );
        securityApprover = new AdminPrincipal(
                PLATFORM_ISS,
                "sec-checker-" + UUID.randomUUID(),
                "checker@company.vn",
                AdminRole.SECURITY_APPROVER,
                null,
                Instant.now().minusSeconds(60),
                vn.company.sso.management.security.TestAuthSupport.LOA2_ACR
        );
    }

    @Test
    void duplicateTenantSlugThrowsConflictWithoutCallingKeycloak() {
        String slug = "dup-co-" + shortId();

        tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        slug,
                        "Cong Ty A",
                        IsolationMode.LOGICAL_REALM,
                        "admin-a",
                        "admin-a@cty-a.vn",
                        "op-dup-1-" + shortId()
                )
        );

        assertThatThrownBy(() -> tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        slug,
                        "Cong Ty A Duplicate",
                        IsolationMode.LOGICAL_REALM,
                        "admin-a2",
                        "admin-a2@cty-a.vn",
                        "op-dup-2-" + shortId()
                )
        )).isInstanceOf(ConflictException.class);

        verifyNoInteractions(keycloakAdminGateway);
    }

    @Test
    void approvedTenantCreateProvisionsLogicalRealmDetachesRolesSavesSecretAndBindsTenantAdmin() throws Exception {
        String slug = "cty-ok-" + shortId();
        String opId = "op-create-ok-" + shortId();

        when(keycloakAdminGateway.realmExists(slug)).thenReturn(false);
        when(keycloakAdminGateway.createUser(eq(slug), any(KeycloakUserRequest.class)))
                .thenReturn("kc-user-sub-001");

        TenantService.TenantApprovalSubmission submission = tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        slug,
                        "Cong Ty \"Alpha\" Co.",
                        IsolationMode.LOGICAL_REALM,
                        "tenant-admin-alpha",
                        "admin@alpha.vn",
                        opId
                )
        );

        assertThat(submission.tenant().getStatus()).isEqualTo(TenantStatus.PROVISIONING);
        assertThat(submission.approvalRequest().getStatus()).isEqualTo(ApprovalStatus.PENDING);

        ApprovalRequestEntity approved = approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approved logical realm onboarding"
        );

        assertThat(approved.getStatus()).isEqualTo(ApprovalStatus.EXECUTED);

        TenantEntity activeTenant = tenantRepository.findById(submission.tenant().getId()).orElseThrow();
        assertThat(activeTenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(activeTenant.getVaultSecretPath()).isEqualTo("sso/tenants/" + slug + "/clients/admin-portal");

        // Verify realm JSON contains mandatory MFA, p.66 baseline timeouts, and valid escaped displayName
        ArgumentCaptor<String> realmJsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(keycloakAdminGateway).createRealmFromJson(realmJsonCaptor.capture());
        JsonNode realmJson = objectMapper.readTree(realmJsonCaptor.getValue());
        assertThat(realmJson.path("realm").asText()).isEqualTo(slug);
        assertThat(realmJson.path("displayName").asText()).isEqualTo("Cong Ty \"Alpha\" Co.");
        assertThat(realmJson.path("browserFlow").asText()).isEqualTo("browser-mandatory-mfa");
        assertThat(realmJson.path("accessTokenLifespan").asInt()).isEqualTo(300);
        assertThat(realmJson.path("ssoSessionIdleTimeout").asInt()).isEqualTo(3600);
        assertThat(realmJson.path("ssoSessionMaxLifespan").asInt()).isEqualTo(86400);
        assertThat(realmJson.path("revokeRefreshToken").asBoolean()).isTrue();
        assertThat(realmJson.path("refreshTokenMaxReuse").asInt()).isEqualTo(0);

        verify(keycloakAdminGateway).detachDefaultRolesScope(slug);

        // Verify admin-portal secret saved to Vault SecretStore
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> secretCaptor = ArgumentCaptor.forClass(Map.class);
        verify(secretStore).putSecret(eq("sso/tenants/" + slug + "/clients/admin-portal"), secretCaptor.capture());
        String generatedSecret = secretCaptor.getValue().get("client_secret");
        assertThat(generatedSecret).isNotBlank().hasSizeGreaterThanOrEqualTo(24);
        assertThat(realmJson.path("clients").get(0).path("secret").asText()).isEqualTo(generatedSecret);

        // Verify initial Tenant Admin created in Keycloak with UPDATE_PASSWORD + CONFIGURE_TOTP
        ArgumentCaptor<KeycloakUserRequest> userReqCaptor = ArgumentCaptor.forClass(KeycloakUserRequest.class);
        verify(keycloakAdminGateway).createUser(eq(slug), userReqCaptor.capture());
        assertThat(userReqCaptor.getValue().username()).isEqualTo("tenant-admin-alpha");
        assertThat(userReqCaptor.getValue().email()).isEqualTo("admin@alpha.vn");
        assertThat(userReqCaptor.getValue().requiredActions())
                .containsExactlyInAnyOrder("UPDATE_PASSWORD", "CONFIGURE_TOTP");

        // Verify TENANT_ADMIN binding persisted in Management DB (never Keycloak realm-admin)
        List<AdminBindingEntity> bindings = adminBindingRepository.findByTenantIdAndActiveTrue(activeTenant.getId());
        assertThat(bindings).hasSize(1);
        assertThat(bindings.get(0).getRole()).isEqualTo(AdminRole.TENANT_ADMIN);
        assertThat(bindings.get(0).getSubject()).isEqualTo("kc-user-sub-001");
        assertThat(bindings.get(0).getIssuer()).isEqualTo(activeTenant.getIssuerUrl());
        assertThat(bindings.get(0).getEmail()).isEqualTo("admin@alpha.vn");

        // Verify secret never leaked into audit logs
        List<AuditLogEntity> audits = auditLogRepository.findByOperationIdOrderByCreatedAtDesc(opId);
        assertThat(audits).isNotEmpty();
        assertThat(audits).noneMatch(a -> a.getDetailsJson() != null && a.getDetailsJson().contains(generatedSecret));
    }

    @Test
    void transientKeycloak503MarksPendingReconcileAndSchedulerCompletesWithoutDuplicateRealmCreate() {
        String slug = "cty-rec-" + shortId();
        String opId = "op-reconcile-" + shortId();

        when(keycloakAdminGateway.realmExists(slug)).thenReturn(false);
        doThrow(new KeycloakOperationException("Keycloak 503 Service Unavailable", 503, true))
                .when(keycloakAdminGateway).createRealmFromJson(anyString());
        when(keycloakAdminGateway.createUser(eq(slug), any(KeycloakUserRequest.class)))
                .thenReturn("kc-user-rec-001");

        TenantService.TenantApprovalSubmission submission = tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        slug,
                        "Cong Ty Reconcile",
                        IsolationMode.LOGICAL_REALM,
                        "admin-rec",
                        "admin@reconcile.vn",
                        opId
                )
        );

        ApprovalRequestEntity pendingApproval = approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approve create (transient 503 expected)"
        );
        assertThat(pendingApproval.getStatus()).isEqualTo(ApprovalStatus.PENDING_RECONCILE);
        assertThat(approvalRequestRepository.findById(submission.approvalRequest().getId()).orElseThrow().getStatus())
                .isEqualTo(ApprovalStatus.PENDING_RECONCILE);

        // Tenant remains PROVISIONING and OperationEntity is PENDING_RECONCILE
        TenantEntity stillProvisioning = tenantRepository.findById(submission.tenant().getId()).orElseThrow();
        assertThat(stillProvisioning.getStatus()).isEqualTo(TenantStatus.PROVISIONING);

        OperationEntity pendingOp = operationRepository.findById(opId).orElseThrow();
        assertThat(pendingOp.getStatus()).isEqualTo("PENDING_RECONCILE");
        assertThat(pendingOp.getAttempts()).isEqualTo(1);
        assertThat(pendingOp.getLastError()).contains("503");

        // Now Keycloak actually created the realm before timing out -> realmExists returns true
        when(keycloakAdminGateway.realmExists(slug)).thenReturn(true);

        reconciliationScheduler.reconcilePendingOperations();

        // Must NOT call createRealmFromJson a second time!
        verify(keycloakAdminGateway, times(1)).createRealmFromJson(anyString());
        verify(keycloakAdminGateway).detachDefaultRolesScope(slug);
        verify(keycloakAdminGateway).createUser(eq(slug), any(KeycloakUserRequest.class));

        TenantEntity reconciledTenant = tenantRepository.findById(submission.tenant().getId()).orElseThrow();
        assertThat(reconciledTenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);

        OperationEntity completedOp = operationRepository.findById(opId).orElseThrow();
        assertThat(completedOp.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(completedOp.getAttempts()).isEqualTo(2);
        assertThat(approvalRequestRepository.findById(submission.approvalRequest().getId()).orElseThrow().getStatus())
                .isEqualTo(ApprovalStatus.EXECUTED);
    }

    @Test
    void reconcilerMarksOperationFailedWhenMaxAttemptsReached() {
        String slug = "cty-fail-" + shortId();
        String opId = "op-fail-max-" + shortId();

        when(keycloakAdminGateway.realmExists(slug)).thenReturn(false);
        doThrow(new KeycloakOperationException("Keycloak 503 persistent", 503, true))
                .when(keycloakAdminGateway).createRealmFromJson(anyString());

        TenantService.TenantApprovalSubmission submission = tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        slug,
                        "Cong Ty Max Retry",
                        IsolationMode.LOGICAL_REALM,
                        "admin-fail",
                        "admin@fail.vn",
                        opId
                )
        );

        ApprovalRequestEntity pendingApproval = approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approve create"
        );
        assertThat(pendingApproval.getStatus()).isEqualTo(ApprovalStatus.PENDING_RECONCILE);

        // Attempts = 1 after executor; run reconciler until maxAttempts (5) is reached
        for (int i = 0; i < 4; i++) {
            reconciliationScheduler.reconcilePendingOperations();
        }

        OperationEntity failedOp = operationRepository.findById(opId).orElseThrow();
        assertThat(failedOp.getStatus()).isEqualTo("FAILED");
        assertThat(failedOp.getAttempts()).isEqualTo(failedOp.getMaxAttempts());
        assertThat(approvalRequestRepository.findById(submission.approvalRequest().getId()).orElseThrow().getStatus())
                .isEqualTo(ApprovalStatus.FAILED);

        TenantEntity failedTenant = tenantRepository.findById(submission.tenant().getId()).orElseThrow();
        assertThat(failedTenant.getStatus()).isEqualTo(TenantStatus.FAILED);
    }

    @Test
    void updateDisplayNamePreservesImmutableSlugAndIssuerAndRejectsStaleVersionWith409() {
        TenantEntity tenant = createActiveTenant("cty-upd-" + shortId(), "Initial Company");
        String originalSlug = tenant.getSlug();
        String originalIssuer = tenant.getIssuerUrl();
        long initialVersion = tenant.getVersion();

        TenantEntity updated = tenantService.updateTenant(
                globalMaker,
                tenant.getId(),
                new TenantService.UpdateTenantCmd("Renamed Company", null, initialVersion)
        );

        assertThat(updated.getDisplayName()).isEqualTo("Renamed Company");
        assertThat(updated.getSlug()).isEqualTo(originalSlug);
        assertThat(updated.getIssuerUrl()).isEqualTo(originalIssuer);
        assertThat(updated.getVersion()).isGreaterThan(initialVersion);

        // Stale expectedVersion -> ConflictException (409)
        assertThatThrownBy(() -> tenantService.updateTenant(
                globalMaker,
                tenant.getId(),
                new TenantService.UpdateTenantCmd("Stale Update", null, initialVersion)
        )).isInstanceOf(ConflictException.class);
    }

    @Test
    void decommissionWithLegalHoldThrowsConflictWithoutDisablingRealm() {
        TenantEntity tenant = createActiveTenant("cty-hold-" + shortId(), "Legal Hold Co");
        tenant = tenantService.updateTenant(
                globalMaker,
                tenant.getId(),
                new TenantService.UpdateTenantCmd(null, true, tenant.getVersion())
        );
        assertThat(tenant.isLegalHold()).isTrue();

        UUID tenantId = tenant.getId();
        assertThatThrownBy(() -> tenantService.requestDecommission(
                globalMaker, tenantId, "op-hold-" + shortId()
        )).isInstanceOf(ConflictException.class);

        verify(keycloakAdminGateway, never()).setRealmEnabled(anyString(), eq(false));
    }

    @Test
    void approvedTenantDeleteDisablesRealmEmitsOutboxWaitsForDeliveryAckThenFinalizesWithTombstone() {
        String slug = "cty-del-" + shortId();
        TenantEntity tenant = createActiveTenant(slug, "Delete Target Co");

        // Insert an ACTIVE downstream application so OutboxService creates an event_delivery row
        UUID appId = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO applications (id, tenant_id, app_code, environment, client_id, display_name, owner_email, fqdn, redirect_uris, status, version, created_at, updated_at) " +
                        "VALUES (?, ?, 'erp', 'PROD', ?, 'Demo ERP', 'owner@del.vn', 'erp.del.vn', '[\"https://erp.del.vn/cb\"]', 'ACTIVE', 0, ?, ?)",
                appId, tenant.getId(), slug + "-erp-prod", now, now
        );

        TenantService.TenantApprovalSubmission submission = tenantService.requestDecommission(
                globalMaker, tenant.getId(), "op-del-" + shortId()
        );

        approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approve tenant decommission"
        );

        // Transitioned to DECOMMISSIONING and realm login disabled
        TenantEntity decommissioning = tenantRepository.findById(tenant.getId()).orElseThrow();
        assertThat(decommissioning.getStatus()).isEqualTo(TenantStatus.DECOMMISSIONING);
        verify(keycloakAdminGateway).setRealmEnabled(slug, false);

        // TENANT_DISABLED outbox event & PENDING delivery created
        List<OutboxEventEntity> outboxEvents = outboxService.listOutboxEvents(tenant.getId());
        assertThat(outboxEvents).hasSize(1);
        OutboxEventEntity disabledEvent = outboxEvents.get(0);
        assertThat(disabledEvent.getEventType()).isEqualTo("TENANT_DISABLED");
        assertThat(disabledEvent.getStatus()).isEqualTo("PENDING");
        assertThat(outboxService.areAllDeliveriesAcked(disabledEvent.getEventId())).isFalse();

        List<EventDeliveryEntity> deliveries = outboxService.listDeliveries(disabledEvent.getEventId());
        assertThat(deliveries).hasSize(1);
        assertThat(deliveries.get(0).getApplicationId()).isEqualTo(appId);
        assertThat(deliveries.get(0).getStatus()).isEqualTo("PENDING");

        // Finalize BEFORE delivery is ACKED -> stays DECOMMISSIONING, does NOT delete realm
        TenantService.FinalizeDecommissionResult pendingResult =
                tenantService.finalizeDecommission(globalMaker, tenant.getId());
        assertThat(pendingResult.finalized()).isFalse();
        assertThat(pendingResult.outcome()).isEqualTo("PENDING_ACK");
        assertThat(tenantRepository.findById(tenant.getId()).orElseThrow().getStatus())
                .isEqualTo(TenantStatus.DECOMMISSIONING);
        verify(keycloakAdminGateway, never()).deleteRealm(anyString());
        verify(secretStore, never()).deleteSecret(anyString());
        verify(secretStore, never()).destroySecret(anyString());

        // Mark delivery ACKED
        EventDeliveryEntity delivery = deliveries.get(0);
        delivery.setStatus("ACKED");
        delivery.setAckedAt(Instant.now());
        delivery.setUpdatedAt(Instant.now());
        eventDeliveryRepository.saveAndFlush(delivery);
        assertThat(outboxService.areAllDeliveriesAcked(disabledEvent.getEventId())).isTrue();

        // Finalize AFTER delivery ACKED -> deletes realm + destroys ALL Vault secrets + sets DELETED with tombstoneAt
        TenantService.FinalizeDecommissionResult doneResult =
                tenantService.finalizeDecommission(globalMaker, tenant.getId());
        assertThat(doneResult.finalized()).isTrue();
        assertThat(doneResult.outcome()).isEqualTo("DELETED");

        verify(keycloakAdminGateway).deleteRealm(slug);
        verify(secretStore).destroySecret("sso/tenants/" + slug + "/clients/admin-portal");
        verify(secretStore).destroySecret("sso/tenants/" + slug + "/clients/" + slug + "-erp-prod");

        TenantEntity deletedTenant = tenantRepository.findById(tenant.getId()).orElseThrow();
        assertThat(deletedTenant.getStatus()).isEqualTo(TenantStatus.DELETED);
        assertThat(deletedTenant.getTombstoneAt()).isNotNull();
        assertThat(adminBindingRepository.findByTenantIdAndActiveTrue(tenant.getId())).isEmpty();
    }

    @Test
    void physicalInstanceProvisionerThrowsUnsupportedOperationException() {
        TenantEntity dummy = createActiveTenant("cty-phys-" + shortId(), "Physical Co");
        assertThat(physicalInstanceProvisioner.supportedMode()).isEqualTo(IsolationMode.PHYSICAL_INSTANCE);
        assertThatThrownBy(() -> physicalInstanceProvisioner.provision(dummy, "u", "u@c.vn", "op-1"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("Phase 4 K8s automation");
    }

    @Test
    void keycloakAdminHttpGatewayClassifiesErrorsAndCreatesHardenedOidcClient() {
        KeycloakProperties kcProps = new KeycloakProperties();
        kcProps.setBaseUrl("http://kc.local:8080");
        kcProps.setPublicBaseUrl("https://login.sso.local");
        kcProps.setTokenRealm("master");
        kcProps.setAdminSecretPath("sso/keycloak/admin");

        when(secretStore.getSecret("sso/keycloak/admin")).thenReturn(Optional.of(Map.of(
                "client_id", "admin-cli",
                "username", "kc_admin",
                "password", "kc_pass"
        )));

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        KeycloakAdminHttpGateway gateway = new KeycloakAdminHttpGateway(builder, secretStore, kcProps);

        // 1. Token fetch
        server.expect(requestTo("http://kc.local:8080/realms/master/protocol/openid-connect/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"kc-tok-1\",\"expires_in\":300}", MediaType.APPLICATION_JSON));

        // 2. realmExists -> 200
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer kc-tok-1"))
                .andRespond(withSuccess("{\"realm\":\"acme\"}", MediaType.APPLICATION_JSON));

        // 3. detachDefaultRolesScope -> GET + DELETE roles
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme/default-default-client-scopes"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[{\"id\":\"scope-1\",\"name\":\"profile\"},{\"id\":\"scope-roles\",\"name\":\"roles\"}]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme/default-default-client-scopes/scope-roles"))
                .andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        // 4. createClient -> hardened confidential OIDC client with PKCE S256 & audience mapper
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme/clients"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {
                          "clientId": "acme-erp",
                          "publicClient": false,
                          "directAccessGrantsEnabled": false,
                          "fullScopeAllowed": false,
                          "defaultClientScopes": ["basic", "profile", "email", "acr"],
                          "attributes": {
                            "pkce.code.challenge.method": "S256"
                          }
                        }
                        """))
                .andRespond(withStatus(HttpStatus.CREATED));

        // 5. 400 Bad Request -> permanent (retryable=false)
        server.expect(requestTo("http://kc.local:8080/admin/realms"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("invalid realm"));

        // 6. 429 Too Many Requests -> retryable=true
        server.expect(requestTo("http://kc.local:8080/admin/realms"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).body("rate limited"));

        assertThat(gateway.realmExists("acme")).isTrue();
        gateway.detachDefaultRolesScope("acme");
        gateway.createClient("acme", new KeycloakClientRequest(
                "acme-erp", "Acme ERP", "client-sec-123", "https://erp.acme.vn",
                List.of("https://erp.acme.vn/cb"), List.of("https://erp.acme.vn"),
                "https://erp.acme.vn/backchannel-logout", false, "acme-erp-api"
        ));

        assertThatThrownBy(() -> gateway.createRealmFromJson("{}"))
                .isInstanceOf(KeycloakOperationException.class)
                .satisfies(ex -> {
                    KeycloakOperationException kex = (KeycloakOperationException) ex;
                    assertThat(kex.getHttpStatus()).isEqualTo(400);
                    assertThat(kex.isRetryable()).isFalse();
                });

        assertThatThrownBy(() -> gateway.createRealmFromJson("{}"))
                .isInstanceOf(KeycloakOperationException.class)
                .satisfies(ex -> {
                    KeycloakOperationException kex = (KeycloakOperationException) ex;
                    assertThat(kex.getHttpStatus()).isEqualTo(429);
                    assertThat(kex.isRetryable()).isTrue();
                });

        server.verify();
    }

    @Test
    void tenantControllerEndpointsEnforceValidationConflictAndFinalize202To200() throws Exception {
        String gaSub = "ga-ctrl-" + shortId();
        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, gaSub, "ga-ctrl@company.vn",
                AdminRole.GLOBAL_ADMIN, null, true, Instant.now()
        ));

        String slug = "cty-http-" + shortId();

        // POST /api/v1/admin/tenants -> 202 Accepted
        mockMvc.perform(post("/api/v1/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "slug": "%s",
                                  "displayName": "HTTP Tenant Co",
                                  "isolationMode": "LOGICAL_REALM",
                                  "initialAdminUsername": "http-admin",
                                  "initialAdminEmail": "admin@http-tenant.vn"
                                }
                                """.formatted(slug))
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.tenant.slug").value(slug))
                .andExpect(jsonPath("$.tenant.status").value("PROVISIONING"))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"));

        // Duplicate slug via HTTP -> 409 Conflict
        mockMvc.perform(post("/api/v1/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "slug": "%s",
                                  "displayName": "HTTP Tenant Co Dup",
                                  "isolationMode": "LOGICAL_REALM",
                                  "initialAdminUsername": "http-admin-2",
                                  "initialAdminEmail": "admin2@http-tenant.vn"
                                }
                                """.formatted(slug))
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isConflict());

        // GET /api/v1/admin/tenants returns created tenant
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.slug == '" + slug + "')]").exists());

        // PATCH with stale expectedVersion -> 409 Conflict
        TenantEntity created = tenantRepository.findBySlug(slug).orElseThrow();
        mockMvc.perform(patch("/api/v1/admin/tenants/{id}", created.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "displayName": "Stale Rename",
                                  "expectedVersion": %d
                                }
                                """.formatted(created.getVersion() + 10))
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isConflict());

        // Invalid slug -> 400 Bad Request
        mockMvc.perform(post("/api/v1/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "slug": "INVALID_SLUG!",
                                  "displayName": "Bad Slug Co",
                                  "isolationMode": "LOGICAL_REALM",
                                  "initialAdminUsername": "bad-admin",
                                  "initialAdminEmail": "bad@company.vn"
                                }
                                """)
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isBadRequest());

        // Decommission + finalize-decommission HTTP 202 PENDING_ACK -> 200 DELETED
        String delSlug = "cty-http-del-" + shortId();
        TenantEntity activeForDel = createActiveTenant(delSlug, "HTTP Delete Co");
        UUID appId = UUID.randomUUID();
        Timestamp nowTs = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO applications (id, tenant_id, app_code, environment, client_id, display_name, owner_email, fqdn, redirect_uris, status, version, created_at, updated_at) " +
                        "VALUES (?, ?, 'crm', 'UAT', ?, 'Demo CRM', 'owner@del.vn', 'crm.del.vn', '[\"https://crm.del.vn/cb\"]', 'PILOT', 0, ?, ?)",
                appId, activeForDel.getId(), delSlug + "-crm-uat", nowTs, nowTs
        );

        var decommResult = mockMvc.perform(post("/api/v1/admin/tenants/{id}/decommission", activeForDel.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andReturn();

        JsonNode decommBody = objectMapper.readTree(decommResult.getResponse().getContentAsString());
        UUID approvalId = UUID.fromString(decommBody.path("approvalRequestId").asText());
        long approvalVersion = decommBody.path("approvalVersion").asLong();
        approvalService.approve(approvalId, securityApprover, approvalVersion, "Approve HTTP decommission");

        // Finalize while PILOT app delivery is PENDING -> 202 PENDING_ACK
        mockMvc.perform(post("/api/v1/admin/tenants/{id}/finalize-decommission", activeForDel.getId())
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_ACK"))
                .andExpect(jsonPath("$.finalized").value(false))
                .andExpect(jsonPath("$.tenant.status").value("DECOMMISSIONING"));

        // Mark delivery ACKED -> finalize returns 200 DELETED with tombstoneAt
        OutboxEventEntity evt = outboxService.listOutboxEvents(activeForDel.getId()).get(0);
        EventDeliveryEntity delivery = outboxService.listDeliveries(evt.getEventId()).get(0);
        delivery.setStatus("ACKED");
        delivery.setAckedAt(Instant.now());
        delivery.setUpdatedAt(Instant.now());
        eventDeliveryRepository.saveAndFlush(delivery);

        mockMvc.perform(post("/api/v1/admin/tenants/{id}/finalize-decommission", activeForDel.getId())
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.finalized").value(true))
                .andExpect(jsonPath("$.tenant.status").value("DELETED"))
                .andExpect(jsonPath("$.tenant.tombstoneAt").isNotEmpty());
    }

    @Test
    void displayNameContainingSecretPlaceholderDoesNotLeakAdminPortalSecret() throws Exception {
        String slug = "cty-inj-" + shortId();
        String opId = "op-inj-" + shortId();
        String maliciousDisplayName = "Cong ty {{ADMIN_PORTAL_SECRET}}";

        when(keycloakAdminGateway.realmExists(slug)).thenReturn(false);
        when(keycloakAdminGateway.createUser(eq(slug), any(KeycloakUserRequest.class)))
                .thenReturn("kc-user-inj-001");

        TenantService.TenantApprovalSubmission submission = tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        slug,
                        maliciousDisplayName,
                        IsolationMode.LOGICAL_REALM,
                        "admin-inj",
                        "admin@inj.vn",
                        opId
                )
        );

        approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approve injection regression test"
        );

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> secretCaptor = ArgumentCaptor.forClass(Map.class);
        verify(secretStore).putSecret(eq("sso/tenants/" + slug + "/clients/admin-portal"), secretCaptor.capture());
        String generatedSecret = secretCaptor.getValue().get("client_secret");
        assertThat(generatedSecret).isNotBlank();

        ArgumentCaptor<String> realmJsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(keycloakAdminGateway).createRealmFromJson(realmJsonCaptor.capture());
        String rawRealmJson = realmJsonCaptor.getValue();
        JsonNode realmJson = objectMapper.readTree(rawRealmJson);

        assertThat(realmJson.path("displayName").asText()).isEqualTo(maliciousDisplayName);
        assertThat(realmJson.path("displayNameHtml").asText()).isEqualTo(maliciousDisplayName);
        assertThat(realmJson.path("smtpServer").path("fromDisplayName").asText())
                .isEqualTo(maliciousDisplayName + " SSO");
        assertThat(realmJson.path("clients").get(0).path("name").asText())
                .isEqualTo("Enterprise SSO Admin Portal (" + maliciousDisplayName + ")");
        assertThat(realmJson.path("clients").get(0).path("secret").asText()).isEqualTo(generatedSecret);

        // Generated secret must appear ONLY once in the rendered JSON (strictly in clients[0].secret)
        int firstIdx = rawRealmJson.indexOf(generatedSecret);
        int lastIdx = rawRealmJson.lastIndexOf(generatedSecret);
        assertThat(firstIdx).isGreaterThan(0);
        assertThat(lastIdx).isEqualTo(firstIdx);
    }

    @Test
    void keycloakAdminHttpGatewayRefreshesStaleTokenOn401AndRetriesOnce() {
        KeycloakProperties kcProps = new KeycloakProperties();
        kcProps.setBaseUrl("http://kc.local:8080");
        kcProps.setPublicBaseUrl("https://login.sso.local");
        kcProps.setTokenRealm("master");
        kcProps.setAdminSecretPath("sso/keycloak/admin");

        when(secretStore.getSecret("sso/keycloak/admin")).thenReturn(Optional.of(Map.of(
                "client_id", "admin-cli",
                "username", "kc_admin",
                "password", "kc_pass"
        )));

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        KeycloakAdminHttpGateway gateway = new KeycloakAdminHttpGateway(builder, secretStore, kcProps);

        // 1. Initial token cached
        server.expect(requestTo("http://kc.local:8080/realms/master/protocol/openid-connect/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"kc-tok-stale\",\"expires_in\":300}", MediaType.APPLICATION_JSON));

        // 2. First admin call returns 401 (e.g., Keycloak restarted)
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer kc-tok-stale"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        // 3. Gateway refreshes token automatically
        server.expect(requestTo("http://kc.local:8080/realms/master/protocol/openid-connect/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"kc-tok-fresh\",\"expires_in\":300}", MediaType.APPLICATION_JSON));

        // 4. Retry succeeds with fresh token
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer kc-tok-fresh"))
                .andRespond(withSuccess("{\"realm\":\"acme\"}", MediaType.APPLICATION_JSON));

        // 5. Persistent 401 (both attempt and single retry fail) -> permanent KeycloakOperationException(401, retryable=false)
        server.expect(requestTo("http://kc.local:8080/admin/realms/broken"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer kc-tok-fresh"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(requestTo("http://kc.local:8080/realms/master/protocol/openid-connect/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"kc-tok-fresh-2\",\"expires_in\":300}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://kc.local:8080/admin/realms/broken"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer kc-tok-fresh-2"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThat(gateway.realmExists("acme")).isTrue();

        assertThatThrownBy(() -> gateway.realmExists("broken"))
                .isInstanceOf(KeycloakOperationException.class)
                .satisfies(ex -> {
                    KeycloakOperationException kex = (KeycloakOperationException) ex;
                    assertThat(kex.getHttpStatus()).isEqualTo(401);
                    assertThat(kex.isRetryable()).isFalse();
                });

        server.verify();
    }

    @Test
    void duplicateOperationIdOnCreateTenantDoesNotOrphanProvisioningTenantSlug() {
        String sharedOpId = "op-reuse-" + shortId();
        String firstSlug = "cty-first-" + shortId();
        String secondSlug = "cty-second-" + shortId();

        tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        firstSlug,
                        "First Co",
                        IsolationMode.LOGICAL_REALM,
                        "admin-first",
                        "admin@first.vn",
                        sharedOpId
                )
        );

        assertThatThrownBy(() -> tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        secondSlug,
                        "Second Co",
                        IsolationMode.LOGICAL_REALM,
                        "admin-second",
                        "admin@second.vn",
                        sharedOpId
                )
        )).isInstanceOf(ConflictException.class);

        // secondSlug must NOT be orphaned/reserved in tenants table
        assertThat(tenantRepository.findBySlug(secondSlug)).isEmpty();

        // Retrying secondSlug with a fresh operationId succeeds cleanly
        TenantService.TenantApprovalSubmission retrySubmission = tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        secondSlug,
                        "Second Co",
                        IsolationMode.LOGICAL_REALM,
                        "admin-second",
                        "admin@second.vn",
                        "op-fresh-" + shortId()
                )
        );
        assertThat(retrySubmission.tenant().getSlug()).isEqualTo(secondSlug);
        assertThat(retrySubmission.tenant().getStatus()).isEqualTo(TenantStatus.PROVISIONING);
    }

    @Test
    void reconcilerBoundsUnexpectedExceptionsAndFailsUnsupportedImmediately() {
        // Case A: Non-KeycloakOperationException (e.g. Vault runtime failure) increments attempts & eventually marks FAILED
        String slugRuntime = "cty-rt-" + shortId();
        String opRuntimeId = "op-rt-" + shortId();
        TenantEntity runtimeTenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slugRuntime,
                "Runtime Failure Co",
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/" + slugRuntime,
                "http://127.0.0.1:18080",
                LogicalRealmProvisioner.adminPortalSecretPath(slugRuntime),
                TenantStatus.PROVISIONING,
                false,
                Instant.now(),
                Instant.now()
        ));
        OperationEntity runtimeOp = new OperationEntity(
                opRuntimeId,
                "TENANT_CREATE",
                runtimeTenant.getId(),
                runtimeTenant.getId().toString(),
                "PENDING_RECONCILE",
                0,
                3,
                "{\"initialAdminUsername\":\"u\",\"initialAdminEmail\":\"u@rt.vn\"}",
                "corr-rt-1",
                Instant.now(),
                Instant.now()
        );
        runtimeOp.setNextRetryAt(Instant.now().minusSeconds(1));
        operationRepository.saveAndFlush(runtimeOp);

        when(secretStore.getSecret(LogicalRealmProvisioner.adminPortalSecretPath(slugRuntime)))
                .thenThrow(new IllegalStateException("Vault transient outage"));

        reconciliationScheduler.reconcilePendingOperations();
        OperationEntity afterAttempt1 = operationRepository.findById(opRuntimeId).orElseThrow();
        assertThat(afterAttempt1.getAttempts()).isEqualTo(1);
        assertThat(afterAttempt1.getStatus()).isEqualTo("PENDING_RECONCILE");
        assertThat(afterAttempt1.getLastError()).contains("Vault transient outage");

        reconciliationScheduler.reconcilePendingOperations();
        reconciliationScheduler.reconcilePendingOperations();

        OperationEntity exhaustedOp = operationRepository.findById(opRuntimeId).orElseThrow();
        assertThat(exhaustedOp.getAttempts()).isEqualTo(3);
        assertThat(exhaustedOp.getStatus()).isEqualTo("FAILED");
        assertThat(tenantRepository.findById(runtimeTenant.getId()).orElseThrow().getStatus())
                .isEqualTo(TenantStatus.FAILED);

        // Case B: UnsupportedOperationException (PHYSICAL_INSTANCE) fails immediately on first tick
        String slugPhys = "cty-phys-rec-" + shortId();
        String opPhysId = "op-phys-rec-" + shortId();
        TenantEntity physTenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slugPhys,
                "Physical Reconcile Co",
                IsolationMode.PHYSICAL_INSTANCE,
                "https://login.sso.local/realms/" + slugPhys,
                "http://127.0.0.1:18080",
                LogicalRealmProvisioner.adminPortalSecretPath(slugPhys),
                TenantStatus.PROVISIONING,
                false,
                Instant.now(),
                Instant.now()
        ));
        OperationEntity physOp = new OperationEntity(
                opPhysId,
                "TENANT_CREATE",
                physTenant.getId(),
                physTenant.getId().toString(),
                "PENDING_RECONCILE",
                0,
                5,
                "{\"initialAdminUsername\":\"u\",\"initialAdminEmail\":\"u@phys.vn\"}",
                "corr-phys-1",
                Instant.now(),
                Instant.now()
        );
        physOp.setNextRetryAt(Instant.now().minusSeconds(1));
        operationRepository.saveAndFlush(physOp);

        reconciliationScheduler.reconcilePendingOperations();

        OperationEntity failedPhysOp = operationRepository.findById(opPhysId).orElseThrow();
        assertThat(failedPhysOp.getAttempts()).isEqualTo(1);
        assertThat(failedPhysOp.getStatus()).isEqualTo("FAILED");
        assertThat(failedPhysOp.getLastError()).contains("Phase 4 K8s automation");
        assertThat(tenantRepository.findById(physTenant.getId()).orElseThrow().getStatus())
                .isEqualTo(TenantStatus.FAILED);
    }

    @Test
    void staleTenantDeleteApprovalAndReconcilerCannotOverwriteDeletedOrDecommissioningTenant() {
        String slug = "cty-stale-del-" + shortId();
        TenantEntity tenant = createActiveTenant(slug, "Stale Delete Co");

        // Two TENANT_DELETE approval requests submitted while tenant is still ACTIVE
        TenantService.TenantApprovalSubmission req1 =
                tenantService.requestDecommission(globalMaker, tenant.getId(), "op-sdel-1-" + shortId());
        TenantService.TenantApprovalSubmission req2 =
                tenantService.requestDecommission(globalMaker, tenant.getId(), "op-sdel-2-" + shortId());

        // Approve first request -> ACTIVE -> DECOMMISSIONING, 1 TENANT_DISABLED outbox event
        approvalService.approve(
                req1.approvalRequest().getId(),
                securityApprover,
                req1.approvalRequest().getVersion(),
                "First delete approved"
        );
        assertThat(tenantRepository.findById(tenant.getId()).orElseThrow().getStatus())
                .isEqualTo(TenantStatus.DECOMMISSIONING);
        assertThat(outboxService.listOutboxEvents(tenant.getId())).hasSize(1);
        verify(keycloakAdminGateway, times(1)).setRealmEnabled(slug, false);

        // Finalize -> DELETED (no apps registered so deliveries already acked)
        TenantService.FinalizeDecommissionResult finalized =
                tenantService.finalizeDecommission(globalMaker, tenant.getId());
        assertThat(finalized.finalized()).isTrue();
        assertThat(tenantRepository.findById(tenant.getId()).orElseThrow().getStatus())
                .isEqualTo(TenantStatus.DELETED);

        // Approving the stale second TENANT_DELETE request on DELETED tenant must fail with ConflictException
        // and must NOT disable realm again, overwrite DELETED -> DECOMMISSIONING, or emit duplicate outbox event
        assertThatThrownBy(() -> approvalService.approve(
                req2.approvalRequest().getId(),
                securityApprover,
                req2.approvalRequest().getVersion(),
                "Stale second delete approval"
        )).isInstanceOf(ConflictException.class);

        assertThat(tenantRepository.findById(tenant.getId()).orElseThrow().getStatus())
                .isEqualTo(TenantStatus.DELETED);
        assertThat(outboxService.listOutboxEvents(tenant.getId())).hasSize(1);
        verify(keycloakAdminGateway, times(1)).setRealmEnabled(slug, false);

        // Reconciler encountering a PENDING_RECONCILE TENANT_DELETE op for an already DELETED tenant
        // must mark the op FAILED and never overwrite DELETED -> DECOMMISSIONING
        String staleOpId = "op-rec-del-stale-" + shortId();
        OperationEntity staleDeleteOp = new OperationEntity(
                staleOpId,
                "TENANT_DELETE",
                tenant.getId(),
                tenant.getId().toString(),
                "PENDING_RECONCILE",
                1,
                5,
                "{}",
                "corr-sdel-1",
                Instant.now(),
                Instant.now()
        );
        staleDeleteOp.setNextRetryAt(Instant.now().minusSeconds(1));
        operationRepository.saveAndFlush(staleDeleteOp);

        reconciliationScheduler.reconcilePendingOperations();

        OperationEntity reconciledOp = operationRepository.findById(staleOpId).orElseThrow();
        assertThat(reconciledOp.getStatus()).isEqualTo("FAILED");
        assertThat(reconciledOp.getLastError()).contains("DELETED");
        assertThat(tenantRepository.findById(tenant.getId()).orElseThrow().getStatus())
                .isEqualTo(TenantStatus.DELETED);
        assertThat(outboxService.listOutboxEvents(tenant.getId())).hasSize(1);
        verify(keycloakAdminGateway, times(1)).setRealmEnabled(slug, false);
    }

    @Test
    void updateTenantLegalHoldRequiresFreshStepUpMfa() {
        TenantEntity tenant = createActiveTenant("cty-mfa-hold-" + shortId(), "MFA Hold Co");
        AdminPrincipal staleGlobalAdmin = new AdminPrincipal(
                globalMaker.issuer(),
                globalMaker.subject(),
                globalMaker.email(),
                AdminRole.GLOBAL_ADMIN,
                null,
                Instant.now().minusSeconds(1800)
        );

        assertThatThrownBy(() -> tenantService.updateTenant(
                staleGlobalAdmin,
                tenant.getId(),
                new TenantService.UpdateTenantCmd(null, true, tenant.getVersion())
        )).isInstanceOf(StepUpRequiredException.class);
        assertThat(tenantRepository.findById(tenant.getId()).orElseThrow().isLegalHold()).isFalse();
    }

    @Test
    void keycloakAdminHttpGatewayUsesSafeGetModifyPutForSetClientEnabledAndSetRealmEnabled() {
        KeycloakProperties kcProps = new KeycloakProperties();
        kcProps.setBaseUrl("http://kc.local:8080");
        kcProps.setPublicBaseUrl("https://login.sso.local");
        kcProps.setTokenRealm("master");
        kcProps.setAdminSecretPath("sso/keycloak/admin");

        when(secretStore.getSecret("sso/keycloak/admin")).thenReturn(Optional.of(Map.of(
                "client_id", "admin-cli",
                "username", "kc_admin",
                "password", "kc_pass"
        )));

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        KeycloakAdminHttpGateway gateway = new KeycloakAdminHttpGateway(builder, secretStore, kcProps);

        // Token fetch
        server.expect(requestTo("http://kc.local:8080/realms/master/protocol/openid-connect/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"kc-tok-put\",\"expires_in\":300}", MediaType.APPLICATION_JSON));

        // setClientEnabled: find client -> GET full repr -> PUT full repr with enabled=true
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme/clients?clientId=acme-erp"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[{\"id\":\"cid-123\",\"clientId\":\"acme-erp\"}]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme/clients/cid-123"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "id": "cid-123",
                          "clientId": "acme-erp",
                          "enabled": false,
                          "redirectUris": ["https://erp.acme.vn/cb"],
                          "attributes": {"pkce.code.challenge.method": "S256"},
                          "protocolMappers": [{"name": "acme-erp-audience"}]
                        }
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme/clients/cid-123"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("""
                        {
                          "id": "cid-123",
                          "clientId": "acme-erp",
                          "enabled": true,
                          "redirectUris": ["https://erp.acme.vn/cb"],
                          "attributes": {"pkce.code.challenge.method": "S256"},
                          "protocolMappers": [{"name": "acme-erp-audience"}]
                        }
                        """))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        // setRealmEnabled: GET full repr -> PUT full repr with enabled=false
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "realm": "acme",
                          "displayName": "Acme Corp",
                          "browserFlow": "browser-mandatory-mfa",
                          "enabled": true
                        }
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://kc.local:8080/admin/realms/acme"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("""
                        {
                          "realm": "acme",
                          "displayName": "Acme Corp",
                          "browserFlow": "browser-mandatory-mfa",
                          "enabled": false
                        }
                        """))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        gateway.setClientEnabled("acme", "acme-erp", true);
        gateway.setRealmEnabled("acme", false);
        server.verify();
    }

    @Test
    void renameTenantSlugRenamesKeycloakRealmUpdatesIssuerBindingsIdentitiesAndAudits() throws Exception {
        String oldSlug = "cty-ren-" + shortId();
        String newSlug = "cty-new-" + shortId();
        TenantEntity tenant = createActiveTenant(oldSlug, "Rename Source Co");
        String oldIssuer = tenant.getIssuerUrl();
        String originalVaultPath = tenant.getVaultSecretPath();

        // Seed an identity record belonging to the tenant
        IdentityRecordEntity identity = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "EMP-" + shortId(),
                oldIssuer,
                "kc-sub-ren-" + shortId(),
                "emp@rename.vn",
                "Nguyen Van A",
                IdentitySource.LOCAL,
                1L,
                IdentityStatus.ACTIVE,
                false,
                Instant.now(),
                Instant.now()
        ));

        String gaSub = "ga-ren-" + shortId();
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, gaSub, "ga-ren@company.vn",
                AdminRole.GLOBAL_ADMIN, null, true, Instant.now()
        ));

        mockMvc.perform(patch("/api/v1/admin/tenants/{id}", tenant.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "slug": "%s",
                                  "displayName": "Renamed Target Co",
                                  "expectedVersion": %d
                                }
                                """.formatted(newSlug, tenant.getVersion()))
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value(newSlug))
                .andExpect(jsonPath("$.displayName").value("Renamed Target Co"))
                .andExpect(jsonPath("$.issuerUrl").value("https://login.sso.local/realms/" + newSlug))
                .andExpect(jsonPath("$.vaultSecretPath").value(originalVaultPath));

        verify(keycloakAdminGateway).renameRealm(oldSlug, newSlug);

        String expectedNewIssuer = "https://login.sso.local/realms/" + newSlug;
        List<AdminBindingEntity> bindings = adminBindingRepository.findByTenantIdAndActiveTrue(tenant.getId());
        assertThat(bindings).isNotEmpty();
        assertThat(bindings).allSatisfy(b -> assertThat(b.getIssuer()).isEqualTo(expectedNewIssuer));

        IdentityRecordEntity updatedIdentity = identityRecordRepository.findById(identity.getId()).orElseThrow();
        assertThat(updatedIdentity.getIssuer()).isEqualTo(expectedNewIssuer);

        List<AuditLogEntity> audits = auditLogRepository.findAll();
        assertThat(audits).anyMatch(a ->
                "TENANT_UPDATE".equals(a.getAction())
                        && tenant.getId().equals(a.getTenantId())
                        && a.getDetailsJson() != null
                        && a.getDetailsJson().contains("\"previousSlug\":\"" + oldSlug + "\"")
                        && a.getDetailsJson().contains("\"slug\":\"" + newSlug + "\"")
        );
    }

    @Test
    void renameTenantSlugEnforcesStepUpMfaUniquenessReservedSlugsAndActiveStatus() {
        String slugA = "cty-ra-" + shortId();
        String slugB = "cty-rb-" + shortId();
        TenantEntity tenantA = createActiveTenant(slugA, "Tenant A");
        createActiveTenant(slugB, "Tenant B");

        AdminPrincipal staleGlobalAdmin = new AdminPrincipal(
                globalMaker.issuer(),
                globalMaker.subject(),
                globalMaker.email(),
                AdminRole.GLOBAL_ADMIN,
                null,
                Instant.now().minusSeconds(1800)
        );

        // Stale MFA -> StepUpRequiredException
        assertThatThrownBy(() -> tenantService.updateTenant(
                staleGlobalAdmin,
                tenantA.getId(),
                new TenantService.UpdateTenantCmd(null, null, tenantA.getVersion(), "cty-fresh-" + shortId())
        )).isInstanceOf(StepUpRequiredException.class);

        // Duplicate slug -> ConflictException
        assertThatThrownBy(() -> tenantService.updateTenant(
                globalMaker,
                tenantA.getId(),
                new TenantService.UpdateTenantCmd(null, null, tenantA.getVersion(), slugB)
        )).isInstanceOf(ConflictException.class);

        // Reserved slug -> IllegalArgumentException
        assertThatThrownBy(() -> tenantService.updateTenant(
                globalMaker,
                tenantA.getId(),
                new TenantService.UpdateTenantCmd(null, null, tenantA.getVersion(), "platform")
        )).isInstanceOf(IllegalArgumentException.class);

        // Invalid slug -> IllegalArgumentException
        assertThatThrownBy(() -> tenantService.updateTenant(
                globalMaker,
                tenantA.getId(),
                new TenantService.UpdateTenantCmd(null, null, tenantA.getVersion(), "INVALID_SLUG!")
        )).isInstanceOf(IllegalArgumentException.class);

        // Non-ACTIVE (PROVISIONING) tenant -> ConflictException
        String provSlug = "cty-prov-" + shortId();
        TenantService.TenantApprovalSubmission pending = tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        provSlug,
                        "Provisioning Co",
                        IsolationMode.LOGICAL_REALM,
                        "admin-prov",
                        "admin@prov.vn",
                        "op-prov-" + shortId()
                )
        );
        assertThatThrownBy(() -> tenantService.updateTenant(
                globalMaker,
                pending.tenant().getId(),
                new TenantService.UpdateTenantCmd(null, null, pending.tenant().getVersion(), "cty-prov2-" + shortId())
        )).isInstanceOf(ConflictException.class);

        verify(keycloakAdminGateway, never()).renameRealm(anyString(), anyString());
    }

    @Test
    void keycloakAdminHttpGatewayRenamesRealmAndUpdatesAdminPortalCallbackUri() {
        KeycloakProperties kcProps = new KeycloakProperties();
        kcProps.setBaseUrl("http://kc.local:8080");
        kcProps.setPublicBaseUrl("https://login.sso.local");
        kcProps.setTokenRealm("master");
        kcProps.setAdminSecretPath("sso/keycloak/admin");

        when(secretStore.getSecret("sso/keycloak/admin")).thenReturn(Optional.of(Map.of(
                "client_id", "admin-cli",
                "username", "kc_admin",
                "password", "kc_pass"
        )));

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        KeycloakAdminHttpGateway gateway = new KeycloakAdminHttpGateway(builder, secretStore, kcProps);

        server.expect(requestTo("http://kc.local:8080/realms/master/protocol/openid-connect/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"kc-tok-ren\",\"expires_in\":300}", MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://kc.local:8080/admin/realms/acme"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"realm\":\"acme\",\"displayName\":\"Acme Corp\",\"enabled\":true}", MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://kc.local:8080/admin/realms/acme"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("{\"realm\":\"acme-v2\",\"displayName\":\"Acme Corp\",\"enabled\":true}"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        server.expect(requestTo("http://kc.local:8080/admin/realms/acme-v2/clients?clientId=admin-portal"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[{\"id\":\"ap-1\",\"clientId\":\"admin-portal\"}]", MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://kc.local:8080/admin/realms/acme-v2/clients/ap-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "id": "ap-1",
                          "clientId": "admin-portal",
                          "redirectUris": [
                            "https://sso.qtsgroup.vn/login/oauth2/code/acme",
                            "https://admin.sso.local/login/oauth2/code/acme"
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://kc.local:8080/admin/realms/acme-v2/clients/ap-1"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("""
                        {
                          "id": "ap-1",
                          "clientId": "admin-portal",
                          "redirectUris": [
                            "https://sso.qtsgroup.vn/login/oauth2/code/acme-v2",
                            "https://admin.sso.local/login/oauth2/code/acme-v2"
                          ]
                        }
                        """))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        gateway.renameRealm("acme", "acme-v2");
        server.verify();
    }

    @Test
    void createTenantWithoutSlugAutoGeneratesSequentialUnitId() throws Exception {
        String gaSub = "ga-autoid-" + shortId();
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, gaSub, "ga-autoid@company.vn",
                AdminRole.GLOBAL_ADMIN, null, true, Instant.now()
        ));

        mockMvc.perform(post("/api/v1/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "displayName": "Don Vi Tu Sinh ID",
                                  "isolationMode": "LOGICAL_REALM",
                                  "initialAdminUsername": "autoid-admin",
                                  "initialAdminEmail": "autoid@company.vn"
                                }
                                """)
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS,
                                gaSub,
                                Instant.now().minusSeconds(30).getEpochSecond())))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.tenant.slug").value(org.hamcrest.Matchers.matchesPattern("^dv-\\d{4,}$")))
                .andExpect(jsonPath("$.tenant.displayName").value("Don Vi Tu Sinh ID"));
    }

    private TenantEntity createActiveTenant(String slug, String displayName) {
        when(keycloakAdminGateway.realmExists(slug)).thenReturn(false);
        when(keycloakAdminGateway.createUser(eq(slug), any(KeycloakUserRequest.class)))
                .thenReturn("kc-user-" + shortId());

        TenantService.TenantApprovalSubmission sub = tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        slug,
                        displayName,
                        IsolationMode.LOGICAL_REALM,
                        "admin-" + slug,
                        "admin@" + slug + ".vn",
                        "op-init-" + shortId()
                )
        );
        approvalService.approve(
                sub.approvalRequest().getId(),
                securityApprover,
                sub.approvalRequest().getVersion(),
                "Approve test tenant"
        );
        return tenantRepository.findById(sub.tenant().getId()).orElseThrow();
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
