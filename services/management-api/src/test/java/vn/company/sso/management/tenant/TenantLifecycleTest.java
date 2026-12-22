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
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalService;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.governance.OperationEntity;
import vn.company.sso.management.governance.OperationRepository;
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
    private OperationRepository operationRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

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
                Instant.now().minusSeconds(60)
        );
        securityApprover = new AdminPrincipal(
                PLATFORM_ISS,
                "sec-checker-" + UUID.randomUUID(),
                "checker@company.vn",
                AdminRole.SECURITY_APPROVER,
                null,
                Instant.now().minusSeconds(60)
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

        approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approve create (transient 503 expected)"
        );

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

        approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approve create"
        );

        // Attempts = 1 after executor; run reconciler until maxAttempts (5) is reached
        for (int i = 0; i < 4; i++) {
            reconciliationScheduler.reconcilePendingOperations();
        }

        OperationEntity failedOp = operationRepository.findById(opId).orElseThrow();
        assertThat(failedOp.getStatus()).isEqualTo("FAILED");
        assertThat(failedOp.getAttempts()).isEqualTo(failedOp.getMaxAttempts());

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

        // Mark delivery ACKED
        EventDeliveryEntity delivery = deliveries.get(0);
        delivery.setStatus("ACKED");
        delivery.setAckedAt(Instant.now());
        delivery.setUpdatedAt(Instant.now());
        eventDeliveryRepository.saveAndFlush(delivery);
        assertThat(outboxService.areAllDeliveriesAcked(disabledEvent.getEventId())).isTrue();

        // Finalize AFTER delivery ACKED -> deletes realm + Vault secret + sets DELETED with tombstoneAt
        TenantService.FinalizeDecommissionResult doneResult =
                tenantService.finalizeDecommission(globalMaker, tenant.getId());
        assertThat(doneResult.finalized()).isTrue();
        assertThat(doneResult.outcome()).isEqualTo("DELETED");

        verify(keycloakAdminGateway).deleteRealm(slug);
        verify(secretStore).deleteSecret("sso/tenants/" + slug + "/clients/admin-portal");

        TenantEntity deletedTenant = tenantRepository.findById(tenant.getId()).orElseThrow();
        assertThat(deletedTenant.getStatus()).isEqualTo(TenantStatus.DELETED);
        assertThat(deletedTenant.getTombstoneAt()).isNotNull();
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
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(gaSub)
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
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
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(gaSub)
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isConflict());

        // GET /api/v1/admin/tenants returns created tenant
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(gaSub)
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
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
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(gaSub)
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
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
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(gaSub)
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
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
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(gaSub)
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andReturn();

        JsonNode decommBody = objectMapper.readTree(decommResult.getResponse().getContentAsString());
        UUID approvalId = UUID.fromString(decommBody.path("approvalRequestId").asText());
        long approvalVersion = decommBody.path("approvalVersion").asLong();
        approvalService.approve(approvalId, securityApprover, approvalVersion, "Approve HTTP decommission");

        // Finalize while PILOT app delivery is PENDING -> 202 PENDING_ACK
        mockMvc.perform(post("/api/v1/admin/tenants/{id}/finalize-decommission", activeForDel.getId())
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(gaSub)
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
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
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .subject(gaSub)
                                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.finalized").value(true))
                .andExpect(jsonPath("$.tenant.status").value("DELETED"))
                .andExpect(jsonPath("$.tenant.tombstoneAt").isNotEmpty());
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
