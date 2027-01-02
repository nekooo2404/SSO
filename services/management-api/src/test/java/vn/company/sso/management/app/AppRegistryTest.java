package vn.company.sso.management.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import vn.company.sso.management.audit.AuditLogEntity;
import vn.company.sso.management.audit.AuditLogRepository;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.StepUpRequiredException;
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalRequestRepository;
import vn.company.sso.management.governance.ApprovalService;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakClientRequest;
import vn.company.sso.management.outbox.EventDeliveryEntity;
import vn.company.sso.management.outbox.EventDeliveryRepository;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxEventRepository;
import vn.company.sso.management.outbox.OutboxService;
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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AppRegistryTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AppRegistryService appRegistryService;

    @Autowired
    private ApplicationRepository applicationRepository;

    @Autowired
    private AppIpConfigRepository appIpConfigRepository;

    @Autowired
    private CidrValidator cidrValidator;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private ApprovalRequestRepository approvalRequestRepository;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private EventDeliveryRepository eventDeliveryRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private Map<String, Map<String, String>> inMemoryVault;
    private TenantEntity tenantA;
    private TenantEntity tenantB;
    private AdminPrincipal tenantAdminA;
    private AdminPrincipal tenantAdminB;
    private AdminPrincipal globalAdmin;
    private AdminPrincipal securityApprover;

    @BeforeEach
    void setUp() {
        reset(keycloakAdminGateway, secretStore);
        inMemoryVault = new ConcurrentHashMap<>();

        doAnswer(inv -> {
            String path = inv.getArgument(0);
            Map<String, String> data = inv.getArgument(1);
            inMemoryVault.put(path, Map.copyOf(data));
            return null;
        }).when(secretStore).putSecret(anyString(), anyMap());

        when(secretStore.getSecret(anyString())).thenAnswer(inv ->
                Optional.ofNullable(inMemoryVault.get(inv.<String>getArgument(0)))
        );

        doAnswer(inv -> {
            inMemoryVault.remove(inv.<String>getArgument(0));
            return null;
        }).when(secretStore).deleteSecret(anyString());

        when(keycloakAdminGateway.clientExists(anyString(), anyString())).thenReturn(false);

        tenantA = createActiveTenant("app-ta-" + shortId(), "Tenant App A");
        tenantB = createActiveTenant("app-tb-" + shortId(), "Tenant App B");

        tenantAdminA = registerAdmin(tenantA.getIssuerUrl(), "ta-admin-" + shortId(),
                "ta-admin@a.vn", AdminRole.TENANT_ADMIN, tenantA.getId());
        tenantAdminB = registerAdmin(tenantB.getIssuerUrl(), "tb-admin-" + shortId(),
                "tb-admin@b.vn", AdminRole.TENANT_ADMIN, tenantB.getId());
        globalAdmin = registerAdmin(PLATFORM_ISS, "ga-app-" + shortId(),
                "ga@company.vn", AdminRole.GLOBAL_ADMIN, null);
        securityApprover = registerAdmin(PLATFORM_ISS, "sec-app-" + shortId(),
                "sec@company.vn", AdminRole.SECURITY_APPROVER, null);
    }

    @Test
    void invalidCidrOverBroadPrefixWildcardHttpRedirectUriRejectedWith400AndDuplicateClientIdWith409() throws Exception {
        // Direct validator assertions
        assertThatThrownBy(() -> cidrValidator.validateCidrs(List.of("10.20.10.999/32")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cidrValidator.validateCidrs(List.of("10.0.0.0/8")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cidrValidator.validateCidrs(List.of("2001:db8::/32")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cidrValidator.validateRedirectUris(List.of("http://erp.local/*")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cidrValidator.validateRedirectUris(List.of("https://erp.local/*")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cidrValidator.validatePort(70000))
                .isInstanceOf(IllegalArgumentException.class);

        // HTTP 400: Invalid CIDR octet 10.20.10.999/32
        mockMvc.perform(post("/api/v1/admin/apps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "appCode": "erp",
                                  "environment": "PROD",
                                  "clientId": "ta-erp-bad-cidr-%s",
                                  "displayName": "Bad CIDR ERP",
                                  "ownerEmail": "owner@a.vn",
                                  "fqdn": "erp.a.vn",
                                  "redirectUris": ["https://erp.a.vn/callback"],
                                  "serviceCidrs": ["10.20.10.999/32"],
                                  "port": 443,
                                  "probeExemptNa": true
                                }
                                """.formatted(shortId()))
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isBadRequest());

        // HTTP 400: Over-broad CIDR 10.0.0.0/8
        mockMvc.perform(post("/api/v1/admin/apps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "appCode": "erp2",
                                  "environment": "PROD",
                                  "clientId": "ta-erp-broad-%s",
                                  "displayName": "Broad CIDR ERP",
                                  "ownerEmail": "owner@a.vn",
                                  "fqdn": "erp2.a.vn",
                                  "redirectUris": ["https://erp2.a.vn/callback"],
                                  "serviceCidrs": ["10.0.0.0/8"],
                                  "port": 443,
                                  "probeExemptNa": true
                                }
                                """.formatted(shortId()))
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isBadRequest());

        // HTTP 400: Wildcard + HTTP redirect URI
        mockMvc.perform(post("/api/v1/admin/apps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "appCode": "erp3",
                                  "environment": "PROD",
                                  "clientId": "ta-erp-uri-%s",
                                  "displayName": "Bad URI ERP",
                                  "ownerEmail": "owner@a.vn",
                                  "fqdn": "erp3.a.vn",
                                  "redirectUris": ["http://erp.local/*"],
                                  "serviceCidrs": ["10.20.10.10/32"],
                                  "port": 443,
                                  "probeExemptNa": true
                                }
                                """.formatted(shortId()))
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isBadRequest());

        // Valid creation -> 202 Accepted
        String sharedClientId = "ta-erp-dup-" + shortId();
        mockMvc.perform(post("/api/v1/admin/apps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "appCode": "erp-dup-1",
                                  "environment": "PROD",
                                  "clientId": "%s",
                                  "displayName": "Valid ERP",
                                  "ownerEmail": "owner@a.vn",
                                  "fqdn": "erp-valid.a.vn",
                                  "redirectUris": ["https://erp-valid.a.vn/callback"],
                                  "serviceCidrs": ["10.20.10.10/32"],
                                  "port": 443,
                                  "probeExemptNa": true
                                }
                                """.formatted(sharedClientId))
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.app.status").value("DRAFT"))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"));

        // Duplicate clientId -> 409 Conflict
        mockMvc.perform(post("/api/v1/admin/apps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "appCode": "erp-dup-2",
                                  "environment": "UAT",
                                  "clientId": "%s",
                                  "displayName": "Dup Client ERP",
                                  "ownerEmail": "owner@a.vn",
                                  "fqdn": "erp-dup.a.vn",
                                  "redirectUris": ["https://erp-dup.a.vn/callback"],
                                  "serviceCidrs": ["10.20.10.11/32"],
                                  "port": 443,
                                  "probeExemptNa": true
                                }
                                """.formatted(sharedClientId))
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isConflict());

        verifyNoInteractions(keycloakAdminGateway);
    }

    @Test
    void approvedAppRegisterProbeExemptCreatesDisabledClientStoresSecretOnlyInVaultAndPromotesPilotToActive() {
        String clientId = tenantA.getSlug() + "-erp-prod";
        String opId = "op-reg-exempt-" + shortId();

        AppRegistryService.AppApprovalSubmission submission = appRegistryService.requestRegisterApp(
                tenantAdminA,
                new AppRegistryService.RegisterAppCmd(
                        tenantA.getId(),
                        "erp",
                        "PROD",
                        clientId,
                        "Enterprise ERP",
                        "erp-owner@a.vn",
                        "erp.a.vn",
                        List.of("https://erp.a.vn/oauth2/callback"),
                        "https://erp.a.vn/logout",
                        "https://erp.a.vn/backchannel-logout",
                        true,
                        List.of("10.20.10.50/32"),
                        List.of("10.20.99.0/24"),
                        443,
                        "/healthz",
                        false,
                        opId
                )
        );

        assertThat(submission.app().getStatus()).isEqualTo(AppStatus.DRAFT);
        assertThat(submission.approvalRequest().getStatus()).isEqualTo(ApprovalStatus.PENDING);

        ApprovalRequestEntity approved = approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approved probe-exempt app registration"
        );
        assertThat(approved.getStatus()).isEqualTo(ApprovalStatus.EXECUTED);

        // Verify Keycloak client created DISABLED with dedicated aud = clientId
        ArgumentCaptor<KeycloakClientRequest> clientCaptor = ArgumentCaptor.forClass(KeycloakClientRequest.class);
        verify(keycloakAdminGateway).createClient(eq(tenantA.getSlug()), clientCaptor.capture());
        KeycloakClientRequest kcReq = clientCaptor.getValue();
        assertThat(kcReq.clientId()).isEqualTo(clientId);
        assertThat(kcReq.enabled()).isFalse();
        assertThat(kcReq.audience()).isEqualTo(clientId);
        assertThat(kcReq.redirectUris()).containsExactly("https://erp.a.vn/oauth2/callback");
        assertThat(kcReq.secret()).isNotBlank().hasSizeGreaterThanOrEqualTo(24);

        // Verify Vault SecretStore path & value
        String expectedVaultPath = "sso/tenants/" + tenantA.getSlug() + "/clients/" + clientId;
        assertThat(inMemoryVault).containsKey(expectedVaultPath);
        String storedSecret = inMemoryVault.get(expectedVaultPath).get("client_secret");
        assertThat(storedSecret).isEqualTo(kcReq.secret());

        // Verify ApplicationEntity state and ZERO plaintext secret in DB/approvals/audit
        ApplicationEntity registered = applicationRepository.findById(submission.app().getId()).orElseThrow();
        assertThat(registered.getStatus()).isEqualTo(AppStatus.REGISTERED);
        assertThat(registered.getVaultSecretPath()).isEqualTo(expectedVaultPath);
        assertThat(registered.isSecretHandedOff()).isFalse();

        List<AppIpConfigEntity> ipConfigs = appIpConfigRepository
                .findByApplicationIdOrderByConfigVersionDesc(registered.getId());
        assertThat(ipConfigs).hasSize(1);
        assertThat(ipConfigs.get(0).getStatus()).isEqualTo(IpConfigStatus.ACTIVE);
        assertThat(ipConfigs.get(0).getProbeStatus()).isEqualTo(ProbeStatus.EXEMPT_NA);

        assertSecretNeverLeakedInDbOrAudit(storedSecret, opId);

        // Promote REGISTERED -> PILOT (enables client in Keycloak)
        ApplicationEntity pilot = appRegistryService.promotePilot(
                tenantAdminA, registered.getId(), registered.getVersion()
        );
        assertThat(pilot.getStatus()).isEqualTo(AppStatus.PILOT);
        verify(keycloakAdminGateway).setClientEnabled(tenantA.getSlug(), clientId, true);

        // Stale expectedVersion -> ConflictException (409)
        assertThatThrownBy(() -> appRegistryService.activate(
                tenantAdminA, pilot.getId(), registered.getVersion()
        )).isInstanceOf(ConflictException.class);

        // Activate PILOT -> ACTIVE
        ApplicationEntity active = appRegistryService.activate(
                tenantAdminA, pilot.getId(), pilot.getVersion()
        );
        assertThat(active.getStatus()).isEqualTo(AppStatus.ACTIVE);
    }

    @Test
    void approvedAppRegisterRequiringProbeEntersPendingNetworkRejectsFinalizeUntilPassedThenCreatesDisabledClient() {
        String clientId = tenantA.getSlug() + "-crm-prod";
        String opId = "op-reg-probe-" + shortId();

        AppRegistryService.AppApprovalSubmission submission = appRegistryService.requestRegisterApp(
                tenantAdminA,
                new AppRegistryService.RegisterAppCmd(
                        tenantA.getId(),
                        "crm",
                        "PROD",
                        clientId,
                        "CRM App",
                        "crm-owner@a.vn",
                        "crm.a.vn",
                        List.of("https://crm.a.vn/cb"),
                        null,
                        null,
                        false,
                        List.of("10.20.20.10/32"),
                        null,
                        8443,
                        "/actuator/health",
                        false,
                        opId
                )
        );

        approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approved app needing network probe"
        );

        ApplicationEntity pendingNet = applicationRepository.findById(submission.app().getId()).orElseThrow();
        assertThat(pendingNet.getStatus()).isEqualTo(AppStatus.PENDING_NETWORK);
        verify(keycloakAdminGateway, never()).createClient(anyString(), any());

        AppIpConfigEntity config = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(pendingNet.getId()).orElseThrow();
        assertThat(config.getProbeStatus()).isEqualTo(ProbeStatus.PENDING);

        // Finalize BEFORE worker marks probe PASSED -> 409 Conflict
        assertThatThrownBy(() -> appRegistryService.finalizeRegistration(tenantAdminA, pendingNet.getId()))
                .isInstanceOf(ConflictException.class);
        verify(keycloakAdminGateway, never()).createClient(anyString(), any());

        // Simulate sso-worker marking probe PASSED
        config.setProbeStatus(ProbeStatus.PASSED);
        config.setUpdatedAt(Instant.now());
        appIpConfigRepository.saveAndFlush(config);

        ApplicationEntity registered = appRegistryService.finalizeRegistration(tenantAdminA, pendingNet.getId());
        assertThat(registered.getStatus()).isEqualTo(AppStatus.REGISTERED);

        ArgumentCaptor<KeycloakClientRequest> kcCaptor = ArgumentCaptor.forClass(KeycloakClientRequest.class);
        verify(keycloakAdminGateway).createClient(eq(tenantA.getSlug()), kcCaptor.capture());
        assertThat(kcCaptor.getValue().enabled()).isFalse();
        assertThat(kcCaptor.getValue().audience()).isEqualTo(clientId);

        AppIpConfigEntity activeConfig = appIpConfigRepository.findById(config.getId()).orElseThrow();
        assertThat(activeConfig.getStatus()).isEqualTo(IpConfigStatus.ACTIVE);
    }

    @Test
    void oneTimeSecretHandoffRequiresFreshStepUpMfaReturnsSecretOnceAndRejectsSecondCallWith409WithoutAuditingSecret() throws Exception {
        ApplicationEntity app = registerAndApproveExemptApp(tenantA, tenantAdminA, "hrm-app", "PROD");
        String vaultSecret = inMemoryVault.get(app.getVaultSecretPath()).get("client_secret");
        assertThat(vaultSecret).isNotBlank();

        // Stale MFA (1200s > 900s maxAge) -> StepUpRequiredException
        AdminPrincipal staleAdminA = new AdminPrincipal(
                tenantAdminA.issuer(), tenantAdminA.subject(), tenantAdminA.email(),
                tenantAdminA.role(), tenantAdminA.tenantId(), Instant.now().minusSeconds(1200)
        );
        assertThatThrownBy(() -> appRegistryService.secretHandoff(staleAdminA, app.getId()))
                .isInstanceOf(StepUpRequiredException.class);

        // First call with fresh MFA via HTTP -> 200 OK with secret
        mockMvc.perform(post("/api/v1/admin/apps/{id}/secret-handoff", app.getId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientId").value(app.getClientId()))
                .andExpect(jsonPath("$.clientSecret").value(vaultSecret))
                .andExpect(jsonPath("$.issuer").value(tenantA.getIssuerUrl()))
                .andExpect(jsonPath("$.redirectUris[0]").value("https://hrm-app.a.vn/cb"));

        ApplicationEntity handedOff = applicationRepository.findById(app.getId()).orElseThrow();
        assertThat(handedOff.isSecretHandedOff()).isTrue();

        // Audit recorded WITHOUT secret value
        List<AuditLogEntity> handoffAudits = auditLogRepository.findByTenantIdOrderByCreatedAtDesc(tenantA.getId())
                .stream()
                .filter(a -> "APP_SECRET_HANDOFF".equals(a.getAction()))
                .toList();
        assertThat(handoffAudits).isNotEmpty();
        assertThat(handoffAudits).noneMatch(a -> a.getDetailsJson() != null && a.getDetailsJson().contains(vaultSecret));

        // Second call -> ConflictException("SECRET_ALREADY_HANDED_OFF") / 409 Conflict
        assertThatThrownBy(() -> appRegistryService.secretHandoff(tenantAdminA, app.getId()))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("SECRET_ALREADY_HANDED_OFF");

        mockMvc.perform(post("/api/v1/admin/apps/{id}/secret-handoff", app.getId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("SECRET_ALREADY_HANDED_OFF")));
    }

    @Test
    void ipChangeCreatesStagedVersionCutoverPromotesAndRetiresOldRollbackPreservesPreviousActive() throws Exception {
        ApplicationEntity app = registerAndApproveExemptApp(tenantA, tenantAdminA, "fin", "PROD");
        String originalClientId = app.getClientId();
        AppIpConfigEntity initialActive = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(app.getId()).orElseThrow();
        assertThat(initialActive.getStatus()).isEqualTo(IpConfigStatus.ACTIVE);
        assertThat(initialActive.getConfigVersion()).isEqualTo(1);

        // Request IP change #1 (v2)
        AppRegistryService.AppApprovalSubmission ipSub1 = appRegistryService.requestIpChange(
                tenantAdminA,
                app.getId(),
                new AppRegistryService.IpChangeCmd(
                        List.of("10.30.10.20/32"),
                        List.of("10.30.99.0/24"),
                        8443,
                        "/health",
                        false,
                        app.getVersion(),
                        "op-ip-v2-" + shortId()
                )
        );
        approvalService.approve(
                ipSub1.approvalRequest().getId(),
                securityApprover,
                ipSub1.approvalRequest().getVersion(),
                "Approve IP change v2"
        );

        // Verify v2 is STAGED while v1 remains ACTIVE and clientId unchanged
        List<AppIpConfigEntity> configsAfterApprove = appIpConfigRepository
                .findByApplicationIdOrderByConfigVersionDesc(app.getId());
        assertThat(configsAfterApprove).hasSize(2);
        AppIpConfigEntity v2Staged = configsAfterApprove.get(0);
        AppIpConfigEntity v1StillActive = configsAfterApprove.get(1);
        assertThat(v2Staged.getConfigVersion()).isEqualTo(2);
        assertThat(v2Staged.getStatus()).isEqualTo(IpConfigStatus.STAGED);
        assertThat(v2Staged.getProbeStatus()).isEqualTo(ProbeStatus.EXEMPT_NA);
        assertThat(v1StillActive.getId()).isEqualTo(initialActive.getId());
        assertThat(v1StillActive.getStatus()).isEqualTo(IpConfigStatus.ACTIVE);
        assertThat(applicationRepository.findById(app.getId()).orElseThrow().getClientId()).isEqualTo(originalClientId);

        // GET /api/v1/admin/apps includes both active and staged IP configs
        mockMvc.perform(get("/api/v1/admin/apps").with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + app.getId() + "')].activeIpConfig.configVersion").value(org.hamcrest.Matchers.contains(1)))
                .andExpect(jsonPath("$[?(@.id == '" + app.getId() + "')].stagedIpConfig.configVersion").value(org.hamcrest.Matchers.contains(2)));

        // Cutover v2 -> v1 becomes RETIRED, v2 becomes ACTIVE, clientId unchanged
        appRegistryService.cutoverIpConfig(tenantAdminA, app.getId(), v2Staged.getId());
        assertThat(appIpConfigRepository.findById(v1StillActive.getId()).orElseThrow().getStatus())
                .isEqualTo(IpConfigStatus.RETIRED);
        assertThat(appIpConfigRepository.findById(v2Staged.getId()).orElseThrow().getStatus())
                .isEqualTo(IpConfigStatus.ACTIVE);
        assertThat(applicationRepository.findById(app.getId()).orElseThrow().getClientId()).isEqualTo(originalClientId);

        // Request IP change #2 (v3) then rollback -> v3 ROLLED_BACK, v2 preserved ACTIVE
        ApplicationEntity refreshed = applicationRepository.findById(app.getId()).orElseThrow();
        AppRegistryService.AppApprovalSubmission ipSub2 = appRegistryService.requestIpChange(
                tenantAdminA,
                refreshed.getId(),
                new AppRegistryService.IpChangeCmd(
                        List.of("10.40.10.30/32"),
                        null,
                        9443,
                        "/ready",
                        false,
                        refreshed.getVersion(),
                        "op-ip-v3-" + shortId()
                )
        );
        approvalService.approve(
                ipSub2.approvalRequest().getId(),
                securityApprover,
                ipSub2.approvalRequest().getVersion(),
                "Approve IP change v3"
        );
        AppIpConfigEntity v3Staged = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(app.getId()).orElseThrow();
        assertThat(v3Staged.getConfigVersion()).isEqualTo(3);
        assertThat(v3Staged.getStatus()).isEqualTo(IpConfigStatus.STAGED);

        appRegistryService.rollbackIpConfig(tenantAdminA, app.getId(), v3Staged.getId());
        assertThat(appIpConfigRepository.findById(v3Staged.getId()).orElseThrow().getStatus())
                .isEqualTo(IpConfigStatus.ROLLED_BACK);
        assertThat(appIpConfigRepository.findById(v2Staged.getId()).orElseThrow().getStatus())
                .isEqualTo(IpConfigStatus.ACTIVE);
    }

    @Test
    void approvedAppOffboardDisablesOnlyTargetTenantClientEnqueuesDetachedWaitsForAckThenDeletesWithTombstone() throws Exception {
        ApplicationEntity appA = registerAndApproveExemptApp(tenantA, tenantAdminA, "portal-a", "PROD");
        appA = appRegistryService.promotePilot(tenantAdminA, appA.getId(), appA.getVersion());
        appA = appRegistryService.activate(tenantAdminA, appA.getId(), appA.getVersion());

        ApplicationEntity appB = registerAndApproveExemptApp(tenantB, tenantAdminB, "portal-b", "PROD");
        appB = appRegistryService.promotePilot(tenantAdminB, appB.getId(), appB.getVersion());
        appB = appRegistryService.activate(tenantAdminB, appB.getId(), appB.getVersion());

        reset(keycloakAdminGateway);

        // Request offboard of tenantA's appA
        AppRegistryService.AppApprovalSubmission offSub = appRegistryService.requestOffboard(
                tenantAdminA, appA.getId(), appA.getVersion(), "op-offboard-" + shortId()
        );
        approvalService.approve(
                offSub.approvalRequest().getId(),
                securityApprover,
                offSub.approvalRequest().getVersion(),
                "Approved offboarding of portal-a"
        );

        // ONLY tenantA's client disabled; tenantB untouched
        verify(keycloakAdminGateway).setClientEnabled(tenantA.getSlug(), appA.getClientId(), false);
        verify(keycloakAdminGateway, never()).setClientEnabled(eq(tenantB.getSlug()), anyString(), any(Boolean.class));
        assertThat(applicationRepository.findById(appA.getId()).orElseThrow().getStatus()).isEqualTo(AppStatus.DETACHED);
        assertThat(applicationRepository.findById(appB.getId()).orElseThrow().getStatus()).isEqualTo(AppStatus.ACTIVE);

        // APP_DETACHED outbox event & PENDING delivery exist
        List<OutboxEventEntity> detachedEvents = outboxService.listOutboxEvents(tenantA.getId()).stream()
                .filter(e -> "APP_DETACHED".equals(e.getEventType()))
                .toList();
        assertThat(detachedEvents).hasSize(1);
        OutboxEventEntity detachedEvent = detachedEvents.get(0);
        List<EventDeliveryEntity> deliveries = outboxService.listDeliveries(detachedEvent.getEventId());
        assertThat(deliveries).isNotEmpty();
        assertThat(outboxService.areAllDeliveriesAcked(detachedEvent.getEventId())).isFalse();

        // Finalize BEFORE ACK -> 202 PENDING_ACK, stays DETACHED, client & secret NOT deleted
        mockMvc.perform(post("/api/v1/admin/apps/{id}/finalize-offboard", appA.getId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_ACK"))
                .andExpect(jsonPath("$.finalized").value(false))
                .andExpect(jsonPath("$.app.status").value("DETACHED"));

        verify(keycloakAdminGateway, never()).deleteClient(anyString(), anyString());
        assertThat(inMemoryVault).containsKey(appA.getVaultSecretPath());

        // Mark all deliveries ACKED
        for (EventDeliveryEntity delivery : deliveries) {
            delivery.setStatus("ACKED");
            delivery.setAckedAt(Instant.now());
            delivery.setUpdatedAt(Instant.now());
            eventDeliveryRepository.saveAndFlush(delivery);
        }

        // Finalize AFTER ACK -> 200 DELETED, deletes client + Vault secret, sets tombstoneAt
        mockMvc.perform(post("/api/v1/admin/apps/{id}/finalize-offboard", appA.getId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.finalized").value(true))
                .andExpect(jsonPath("$.app.status").value("DELETED"))
                .andExpect(jsonPath("$.app.tombstoneAt").isNotEmpty());

        verify(keycloakAdminGateway).deleteClient(tenantA.getSlug(), appA.getClientId());
        verify(secretStore).deleteSecret(appA.getVaultSecretPath());
        assertThat(inMemoryVault).doesNotContainKey(appA.getVaultSecretPath());

        ApplicationEntity deletedA = applicationRepository.findById(appA.getId()).orElseThrow();
        assertThat(deletedA.getStatus()).isEqualTo(AppStatus.DELETED);
        assertThat(deletedA.getTombstoneAt()).isNotNull();
        // Tenant B completely unaffected
        assertThat(applicationRepository.findById(appB.getId()).orElseThrow().getStatus()).isEqualTo(AppStatus.ACTIVE);
    }

    @Test
    void crossTenantAdminGetsForbiddenAndDeniedAuditBeforeStatusVersionOrStepUpChecks() throws Exception {
        ApplicationEntity appB = registerAndApproveExemptApp(tenantB, tenantAdminB, "sec-app", "PROD");

        // Stale MFA (1200s > 900s) + wrong version + cross-tenant TENANT_ADMIN A accessing Tenant B's app -> 403 Forbidden FIRST!
        AdminPrincipal staleTenantAdminA = new AdminPrincipal(
                tenantAdminA.issuer(), tenantAdminA.subject(), tenantAdminA.email(),
                tenantAdminA.role(), tenantAdminA.tenantId(), Instant.now().minusSeconds(1200)
        );

        assertThatThrownBy(() -> appRegistryService.promotePilot(staleTenantAdminA, appB.getId(), 999L))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> appRegistryService.secretHandoff(staleTenantAdminA, appB.getId()))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> appRegistryService.requestOffboard(staleTenantAdminA, appB.getId(), 999L, "op-xtenant-" + shortId()))
                .isInstanceOf(ForbiddenException.class);

        mockMvc.perform(post("/api/v1/admin/apps/{id}/secret-handoff", appB.getId())
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                tenantAdminA.issuer(),
                                tenantAdminA.subject(),
                                Instant.now().minusSeconds(1200).getEpochSecond())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));

        List<AuditLogEntity> deniedAudits = auditLogRepository.findByTenantIdOrderByCreatedAtDesc(tenantB.getId())
                .stream()
                .filter(a -> "DENIED".equals(a.getOutcome()) && tenantAdminA.subject().equals(a.getActorSub()))
                .toList();
        assertThat(deniedAudits).hasSizeGreaterThanOrEqualTo(3);

        // GET /api/v1/admin/apps for tenantAdminA does NOT return tenantB's app
        mockMvc.perform(get("/api/v1/admin/apps").with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + appB.getId() + "')]").doesNotExist());
    }

    @Test
    void dashboardSummaryAuditLogsOutboxReadAndRetryEndpointsEnforceTenantScoping() throws Exception {
        ApplicationEntity appA = registerAndApproveExemptApp(tenantA, tenantAdminA, "dash-a", "PROD");
        appA = appRegistryService.promotePilot(tenantAdminA, appA.getId(), appA.getVersion());
        appA = appRegistryService.activate(tenantAdminA, appA.getId(), appA.getVersion());

        // Create a FAILED outbox event for tenantA and one for tenantB
        OutboxEventEntity evtA = outboxService.enqueueEvent(
                tenantA.getId(), tenantA.getSlug(), tenantA.getIssuerUrl(),
                "sub-a", "USER_UPDATED", 1L, Map.of("k", "v")
        );
        evtA.setStatus("FAILED");
        evtA.setAttempts(5);
        evtA.setNextRetryAt(null);
        outboxEventRepository.saveAndFlush(evtA);

        OutboxEventEntity evtB = outboxService.enqueueEvent(
                tenantB.getId(), tenantB.getSlug(), tenantB.getIssuerUrl(),
                "sub-b", "USER_UPDATED", 1L, Map.of("k", "v")
        );
        evtB.setStatus("FAILED");
        evtB.setAttempts(5);
        evtB.setNextRetryAt(null);
        outboxEventRepository.saveAndFlush(evtB);

        // Dashboard summary for tenantA
        mockMvc.perform(get("/api/v1/admin/dashboard/summary").with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeApps").value(1))
                .andExpect(jsonPath("$.failedOutboxEvents").value(1));

        // Audit logs for tenantA filtered by operationId
        String opId = "op-audit-filter-" + shortId();
        appRegistryService.requestOffboard(tenantAdminA, appA.getId(), appA.getVersion(), opId);

        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("operationId", opId)
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].operationId").value(opId));

        // Tenant B cannot see Tenant A's audit log by operationId
        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("operationId", opId)
                        .with(freshJwt(tenantAdminB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        // Outbox list for tenantA only includes tenantA's events
        mockMvc.perform(get("/api/v1/admin/outbox").with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.eventId == '" + evtA.getEventId() + "')]").exists())
                .andExpect(jsonPath("$[?(@.eventId == '" + evtB.getEventId() + "')]").doesNotExist());

        // Cross-tenant retry -> 403 Forbidden
        mockMvc.perform(post("/api/v1/admin/outbox/{eventId}/retry", evtB.getEventId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isForbidden());

        // Same-tenant retry -> 200 OK, resets FAILED -> PENDING, attempts=0, nextRetryAt != null
        mockMvc.perform(post("/api/v1/admin/outbox/{eventId}/retry", evtA.getEventId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attempts").value(0))
                .andExpect(jsonPath("$.nextRetryAt").isNotEmpty());

        // Clean up synthetic FAILED event B so shared-DB trust-status tests start from a clean outbox queue
        outboxEventRepository.deleteById(evtB.getId());
        outboxEventRepository.flush();

        OutboxEventEntity retried = outboxEventRepository.findByEventId(evtA.getEventId()).orElseThrow();
        assertThat(retried.getStatus()).isEqualTo("PENDING");
        assertThat(retried.getAttempts()).isZero();
        assertThat(retried.getNextRetryAt()).isNotNull();

        // Retrying a PENDING (non-FAILED) event -> 409 Conflict
        mockMvc.perform(post("/api/v1/admin/outbox/{eventId}/retry", evtA.getEventId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isConflict());
    }

    @Test
    void stagedIpChangeForNonExemptAppRejectsCutoverUntilProbePassedAndHttpLifecycleEndpointsWork() throws Exception {
        String clientId = tenantA.getSlug() + "-probe-ip-" + shortId();
        AppRegistryService.AppApprovalSubmission regSub = appRegistryService.requestRegisterApp(
                tenantAdminA,
                new AppRegistryService.RegisterAppCmd(
                        tenantA.getId(),
                        "probeip",
                        "PROD",
                        clientId,
                        "Probe IP App",
                        "owner@a.vn",
                        "probeip.a.vn",
                        List.of("https://probeip.a.vn/cb"),
                        null,
                        null,
                        false,
                        List.of("10.20.30.10/32"),
                        null,
                        443,
                        "/health",
                        false,
                        "op-reg-probeip-" + shortId()
                )
        );
        approvalService.approve(
                regSub.approvalRequest().getId(), securityApprover, regSub.approvalRequest().getVersion(), "Approve"
        );
        AppIpConfigEntity v1 = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(regSub.app().getId()).orElseThrow();
        v1.setProbeStatus(ProbeStatus.PASSED);
        appIpConfigRepository.saveAndFlush(v1);

        // Finalize via HTTP
        mockMvc.perform(post("/api/v1/admin/apps/{id}/finalize-registration", regSub.app().getId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"));

        ApplicationEntity regApp = applicationRepository.findById(regSub.app().getId()).orElseThrow();

        // Promote pilot & activate via HTTP
        mockMvc.perform(post("/api/v1/admin/apps/{id}/promote-pilot", regApp.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\": " + regApp.getVersion() + "}")
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PILOT"));

        ApplicationEntity pilotApp = applicationRepository.findById(regApp.getId()).orElseThrow();
        mockMvc.perform(post("/api/v1/admin/apps/{id}/activate", pilotApp.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\": " + pilotApp.getVersion() + "}")
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // Request IP change via HTTP
        ApplicationEntity activeApp = applicationRepository.findById(regApp.getId()).orElseThrow();
        var ipResp = mockMvc.perform(post("/api/v1/admin/apps/{id}/ip-changes", activeApp.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "serviceCidrs": ["10.20.40.20/32"],
                                  "port": 8443,
                                  "healthPath": "/healthz",
                                  "expectedVersion": %d
                                }
                                """.formatted(activeApp.getVersion()))
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isAccepted())
                .andReturn();
        JsonNode ipBody = objectMapper.readTree(ipResp.getResponse().getContentAsString());
        approvalService.approve(
                UUID.fromString(ipBody.path("approvalRequestId").asText()),
                securityApprover,
                ipBody.path("approvalVersion").asLong(),
                "Approve staged IP change"
        );

        AppIpConfigEntity v2 = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(activeApp.getId()).orElseThrow();
        assertThat(v2.getProbeStatus()).isEqualTo(ProbeStatus.PENDING);

        // Cutover before probe PASSED -> 409 Conflict
        mockMvc.perform(post("/api/v1/admin/apps/{id}/ip-changes/{configId}/cutover", activeApp.getId(), v2.getId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isConflict());

        // Worker marks v2 PASSED -> cutover succeeds via HTTP
        v2.setProbeStatus(ProbeStatus.PASSED);
        appIpConfigRepository.saveAndFlush(v2);

        mockMvc.perform(post("/api/v1/admin/apps/{id}/ip-changes/{configId}/cutover", activeApp.getId(), v2.getId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeIpConfig.configVersion").value(2));
    }

    @Test
    void ipChangeCutoverAndRollbackRejectDraftPendingNetworkAndDetachedAppsWithConflict() throws Exception {
        // 1. DRAFT app (unapproved, probeExemptNa=true so v1 is STAGED/EXEMPT_NA)
        AppRegistryService.AppApprovalSubmission draftSub = appRegistryService.requestRegisterApp(
                tenantAdminA,
                new AppRegistryService.RegisterAppCmd(
                        tenantA.getId(), "draft-ip", "PROD", tenantA.getSlug() + "-draft-ip",
                        "Draft IP App", "owner@a.vn", "draftip.a.vn",
                        List.of("https://draftip.a.vn/cb"), null, null, true,
                        List.of("10.20.10.10/32"), null, 443, "/health", false,
                        "op-draft-ip-" + shortId()
                )
        );
        ApplicationEntity draftApp = draftSub.app();
        AppIpConfigEntity draftV1 = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(draftApp.getId()).orElseThrow();

        assertThatThrownBy(() -> appRegistryService.requestIpChange(
                tenantAdminA, draftApp.getId(),
                new AppRegistryService.IpChangeCmd(List.of("10.20.11.10/32"), null, 443, "/h", false, draftApp.getVersion(), null)
        )).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> appRegistryService.cutoverIpConfig(tenantAdminA, draftApp.getId(), draftV1.getId()))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> appRegistryService.rollbackIpConfig(tenantAdminA, draftApp.getId(), draftV1.getId()))
                .isInstanceOf(ConflictException.class);
        assertThat(appIpConfigRepository.findById(draftV1.getId()).orElseThrow().getStatus())
                .isEqualTo(IpConfigStatus.STAGED);

        // 2. PENDING_NETWORK app (even after worker marks probe PASSED, must use finalize-registration, not cutover/rollback!)
        AppRegistryService.AppApprovalSubmission pendingSub = appRegistryService.requestRegisterApp(
                tenantAdminA,
                new AppRegistryService.RegisterAppCmd(
                        tenantA.getId(), "pnet-ip", "PROD", tenantA.getSlug() + "-pnet-ip",
                        "Pending Net IP App", "owner@a.vn", "pnetip.a.vn",
                        List.of("https://pnetip.a.vn/cb"), null, null, false,
                        List.of("10.20.12.10/32"), null, 443, "/health", false,
                        "op-pnet-ip-" + shortId()
                )
        );
        approvalService.approve(
                pendingSub.approvalRequest().getId(), securityApprover, pendingSub.approvalRequest().getVersion(), "Approve"
        );
        ApplicationEntity pendingNetApp = applicationRepository.findById(pendingSub.app().getId()).orElseThrow();
        assertThat(pendingNetApp.getStatus()).isEqualTo(AppStatus.PENDING_NETWORK);
        AppIpConfigEntity pendingV1 = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(pendingNetApp.getId()).orElseThrow();
        pendingV1.setProbeStatus(ProbeStatus.PASSED);
        appIpConfigRepository.saveAndFlush(pendingV1);

        assertThatThrownBy(() -> appRegistryService.requestIpChange(
                tenantAdminA, pendingNetApp.getId(),
                new AppRegistryService.IpChangeCmd(List.of("10.20.13.10/32"), null, 443, "/h", false, pendingNetApp.getVersion(), null)
        )).isInstanceOf(ConflictException.class);
        mockMvc.perform(post("/api/v1/admin/apps/{id}/ip-changes/{configId}/cutover", pendingNetApp.getId(), pendingV1.getId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/admin/apps/{id}/ip-changes/{configId}/rollback", pendingNetApp.getId(), pendingV1.getId())
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isConflict());
        assertThat(appIpConfigRepository.findById(pendingV1.getId()).orElseThrow().getStatus())
                .isEqualTo(IpConfigStatus.STAGED);

        // 3. DETACHED app with an existing STAGED IP config
        ApplicationEntity activeApp = registerAndApproveExemptApp(tenantA, tenantAdminA, "det-ip", "PROD");
        AppRegistryService.AppApprovalSubmission ipSub = appRegistryService.requestIpChange(
                tenantAdminA, activeApp.getId(),
                new AppRegistryService.IpChangeCmd(List.of("10.20.14.10/32"), null, 8443, "/h", false, activeApp.getVersion(), null)
        );
        approvalService.approve(ipSub.approvalRequest().getId(), securityApprover, ipSub.approvalRequest().getVersion(), "Stage IP");
        AppIpConfigEntity stagedBeforeOffboard = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(activeApp.getId()).orElseThrow();
        assertThat(stagedBeforeOffboard.getStatus()).isEqualTo(IpConfigStatus.STAGED);

        ApplicationEntity refreshedForOffboard = applicationRepository.findById(activeApp.getId()).orElseThrow();
        AppRegistryService.AppApprovalSubmission offSub = appRegistryService.requestOffboard(
                tenantAdminA, refreshedForOffboard.getId(), refreshedForOffboard.getVersion(), "op-off-det-ip-" + shortId()
        );
        approvalService.approve(offSub.approvalRequest().getId(), securityApprover, offSub.approvalRequest().getVersion(), "Offboard");

        ApplicationEntity detachedApp = applicationRepository.findById(activeApp.getId()).orElseThrow();
        assertThat(detachedApp.getStatus()).isEqualTo(AppStatus.DETACHED);

        assertThatThrownBy(() -> appRegistryService.requestIpChange(
                tenantAdminA, detachedApp.getId(),
                new AppRegistryService.IpChangeCmd(List.of("10.20.15.10/32"), null, 8443, "/h", false, detachedApp.getVersion(), null)
        )).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> appRegistryService.cutoverIpConfig(tenantAdminA, detachedApp.getId(), stagedBeforeOffboard.getId()))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> appRegistryService.rollbackIpConfig(tenantAdminA, detachedApp.getId(), stagedBeforeOffboard.getId()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void ipv6CidrValidationAcceptsValidLiteralsAndRejectsMalformedOrOverBroadWithoutDnsLookup() throws Exception {
        // Valid IPv6 CIDRs (including compressed and IPv4-mapped)
        cidrValidator.validateCidrs(List.of(
                "2001:db8::/48",
                "2001:db8:85a3::8a2e:370:7334/128",
                "::ffff:192.0.2.128/128",
                "2001:0db8:0000:0000:0000:0000:0000:0001/128"
        ));

        // Malformed IPv6 literals and over-broad prefixes must fail immediately
        for (String badIpv6 : List.of(
                "1:2:3/64",
                ":::1/64",
                "12345::1/64",
                "2001:db8::999.999.999.999/64",
                "2001:db8::1::2/64",
                "2001:db8::/32"
        )) {
            assertThatThrownBy(() -> cidrValidator.validateCidrs(List.of(badIpv6)))
                    .as("Expected rejection for malformed/over-broad IPv6 CIDR: %s", badIpv6)
                    .isInstanceOf(IllegalArgumentException.class);
        }

        // HTTP 400 check for malformed IPv6 literal
        mockMvc.perform(post("/api/v1/admin/apps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "appCode": "badv6",
                                  "environment": "PROD",
                                  "clientId": "ta-badv6-%s",
                                  "displayName": "Bad IPv6 App",
                                  "ownerEmail": "owner@a.vn",
                                  "fqdn": "badv6.a.vn",
                                  "redirectUris": ["https://badv6.a.vn/cb"],
                                  "serviceCidrs": ["2001:db8::999.999.999.999/64"],
                                  "port": 443,
                                  "probeExemptNa": true
                                }
                                """.formatted(shortId()))
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void offboardingRegisteredAppFinalizesCleanlyWithoutDeliveryDeadlockAndRejectsDraft() throws Exception {
        // 1. REGISTERED app offboard -> NO delivery row for itself, finalizeOffboard completes 200 DELETED
        ApplicationEntity registeredApp = registerAndApproveExemptApp(tenantA, tenantAdminA, "reg-off", "DEV");
        assertThat(registeredApp.getStatus()).isEqualTo(AppStatus.REGISTERED);
        reset(keycloakAdminGateway);

        AppRegistryService.AppApprovalSubmission offSub = appRegistryService.requestOffboard(
                tenantAdminA, registeredApp.getId(), registeredApp.getVersion(), "op-off-reg-" + shortId()
        );
        approvalService.approve(
                offSub.approvalRequest().getId(),
                securityApprover,
                offSub.approvalRequest().getVersion(),
                "Offboard never-deployed REGISTERED app"
        );

        verify(keycloakAdminGateway).setClientEnabled(tenantA.getSlug(), registeredApp.getClientId(), false);
        OutboxEventEntity detachedEvent = outboxService.listOutboxEvents(tenantA.getId()).stream()
                .filter(e -> "APP_DETACHED".equals(e.getEventType()) && registeredApp.getClientId().equals(e.getSubject()))
                .findFirst()
                .orElseThrow();
        assertThat(outboxService.listDeliveries(detachedEvent.getEventId())).isEmpty();
        assertThat(outboxService.areAllDeliveriesAcked(detachedEvent.getEventId())).isTrue();

        AppRegistryService.FinalizeOffboardResult finalized =
                appRegistryService.finalizeOffboard(tenantAdminA, registeredApp.getId());
        assertThat(finalized.finalized()).isTrue();
        assertThat(finalized.outcome()).isEqualTo("DELETED");
        assertThat(applicationRepository.findById(registeredApp.getId()).orElseThrow().getStatus())
                .isEqualTo(AppStatus.DELETED);

        // 2. DRAFT app cannot be offboarded directly
        AppRegistryService.AppApprovalSubmission draftSub = appRegistryService.requestRegisterApp(
                tenantAdminA,
                new AppRegistryService.RegisterAppCmd(
                        tenantA.getId(), "draft-off", "DEV", tenantA.getSlug() + "-draft-off",
                        "Draft Offboard App", "owner@a.vn", "draftoff.a.vn",
                        List.of("https://draftoff.a.vn/cb"), null, null, true,
                        List.of("10.20.10.16/32"), null, 443, "/health", false,
                        "op-draft-off-" + shortId()
                )
        );
        assertThatThrownBy(() -> appRegistryService.requestOffboard(
                tenantAdminA, draftSub.app().getId(), draftSub.app().getVersion(), "op-bad-off-" + shortId()
        )).isInstanceOf(ConflictException.class);
    }

    private ApplicationEntity registerAndApproveExemptApp(
            TenantEntity tenant,
            AdminPrincipal requester,
            String appCode,
            String environment
    ) {
        String clientId = tenant.getSlug() + "-" + appCode + "-" + environment.toLowerCase();
        AppRegistryService.AppApprovalSubmission submission = appRegistryService.requestRegisterApp(
                requester,
                new AppRegistryService.RegisterAppCmd(
                        tenant.getId(),
                        appCode,
                        environment,
                        clientId,
                        appCode.toUpperCase() + " App",
                        appCode + "@a.vn",
                        appCode + ".a.vn",
                        List.of("https://" + appCode + ".a.vn/cb"),
                        null,
                        null,
                        true,
                        List.of("10.20.10.10/32"),
                        null,
                        443,
                        "/health",
                        false,
                        "op-helper-" + shortId()
                )
        );
        approvalService.approve(
                submission.approvalRequest().getId(),
                securityApprover,
                submission.approvalRequest().getVersion(),
                "Approved helper app"
        );
        return applicationRepository.findById(submission.app().getId()).orElseThrow();
    }

    @Test
    void superadminCanDeleteDraftAppAndWithdrawPendingApprovalWhileNonSuperadminAndNonDraftAreRejected() throws Exception {
        String draftClientId = tenantA.getSlug() + "-draft-del-" + shortId();
        AppRegistryService.AppApprovalSubmission draftSub = appRegistryService.requestRegisterApp(
                tenantAdminA,
                new AppRegistryService.RegisterAppCmd(
                        tenantA.getId(),
                        "draftdel",
                        "PROD",
                        draftClientId,
                        "Draft Deletable App",
                        "owner@a.vn",
                        "draftdel.a.vn",
                        List.of("https://draftdel.a.vn/cb"),
                        null,
                        null,
                        true,
                        List.of("10.20.50.10/32"),
                        null,
                        443,
                        "/health",
                        false,
                        "op-draft-del-" + shortId()
                )
        );
        UUID draftAppId = draftSub.app().getId();
        UUID pendingApprovalId = draftSub.approvalRequest().getId();
        assertThat(draftSub.app().getStatus()).isEqualTo(AppStatus.DRAFT);

        // 1. TENANT_ADMIN and SECURITY_APPROVER are forbidden from deleting DRAFT apps (403)
        mockMvc.perform(delete("/api/v1/admin/apps/{id}", draftAppId)
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/admin/apps/{id}", draftAppId)
                        .with(freshJwt(securityApprover)))
                .andExpect(status().isForbidden());
        assertThat(applicationRepository.findById(draftAppId)).isPresent();

        // 2. Superadmin (GLOBAL_ADMIN) deletes DRAFT app -> 204 No Content, withdraws pending approval, removes IP configs
        mockMvc.perform(delete("/api/v1/admin/apps/{id}", draftAppId)
                        .with(freshJwt(globalAdmin)))
                .andExpect(status().isNoContent());

        assertThat(applicationRepository.findById(draftAppId)).isEmpty();
        assertThat(appIpConfigRepository.findByApplicationIdOrderByConfigVersionDesc(draftAppId)).isEmpty();
        assertThat(approvalRequestRepository.findById(pendingApprovalId))
                .isPresent()
                .get()
                .satisfies(req -> assertThat(req.getStatus()).isEqualTo(ApprovalStatus.WITHDRAWN));
        assertThat(auditLogRepository.findByTenantIdOrderByCreatedAtDesc(tenantA.getId()))
                .anySatisfy(log -> {
                    assertThat(log.getAction()).isEqualTo("APP_DRAFT_DELETE");
                    assertThat(log.getOutcome()).isEqualTo("DELETED");
                    assertThat(log.getTargetId()).isEqualTo(draftAppId.toString());
                });

        // 3. Non-DRAFT app (REGISTERED / ACTIVE) cannot be deleted directly even by Superadmin -> 409 Conflict
        ApplicationEntity registeredApp = registerAndApproveExemptApp(tenantA, tenantAdminA, "keepactive", "PROD");
        assertThat(registeredApp.getStatus()).isEqualTo(AppStatus.REGISTERED);
        mockMvc.perform(delete("/api/v1/admin/apps/{id}", registeredApp.getId())
                        .with(freshJwt(globalAdmin)))
                .andExpect(status().isConflict());
        assertThat(applicationRepository.findById(registeredApp.getId())).isPresent();
    }

    @Test
    void pendingNetworkFailedProbeCanRetryOrExemptAndFinalizeRegistration() throws Exception {
        AppRegistryService.AppApprovalSubmission pendingSub = appRegistryService.requestRegisterApp(
                globalAdmin,
                new AppRegistryService.RegisterAppCmd(
                        tenantA.getId(), "qhrm-probe", "PROD", tenantA.getSlug() + "-qhrm-probe",
                        "QHRM Probe Test", "owner@a.vn", "qhrm.a.vn",
                        List.of("https://qhrm.a.vn/cb"), null, null, false,
                        List.of("103.75.185.136/32"), null, 443, "/healthz", false,
                        "op-qhrm-probe-" + shortId()
                )
        );
        approvalService.approve(
                pendingSub.approvalRequest().getId(), securityApprover, pendingSub.approvalRequest().getVersion(), "Approve"
        );
        ApplicationEntity pendingApp = applicationRepository.findById(pendingSub.app().getId()).orElseThrow();
        assertThat(pendingApp.getStatus()).isEqualTo(AppStatus.PENDING_NETWORK);

        AppIpConfigEntity cfg = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(pendingApp.getId()).orElseThrow();
        cfg.setProbeStatus(ProbeStatus.FAILED);
        cfg.setProbeAttempts(3);
        cfg.setProbeLastError("Probe connection failed for 103.75.185.136:443 - (internal_error) Received fatal alert: internal_error");
        appIpConfigRepository.saveAndFlush(cfg);

        // 1. TENANT_ADMIN cannot exempt probe (403), but CAN retry probe (200 -> PENDING, attempts=0)
        mockMvc.perform(post("/api/v1/admin/apps/{id}/ip-configs/{cfgId}/retry-probe", pendingApp.getId(), cfg.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"markExemptNa\":true}")
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/admin/apps/{id}/ip-configs/{cfgId}/retry-probe", pendingApp.getId(), cfg.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"markExemptNa\":false}")
                        .with(freshJwt(tenantAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stagedIpConfig.probeStatus").value("PENDING"))
                .andExpect(jsonPath("$.stagedIpConfig.probeAttempts").value(0));

        // 2. SECURITY_APPROVER can mark probe EXEMPT_NA, then GLOBAL_ADMIN can finalizeRegistration -> REGISTERED
        mockMvc.perform(post("/api/v1/admin/apps/{id}/ip-configs/{cfgId}/retry-probe", pendingApp.getId(), cfg.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"markExemptNa\":true}")
                        .with(freshJwt(securityApprover)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.probeExemptNa").value(true))
                .andExpect(jsonPath("$.stagedIpConfig.probeStatus").value("EXEMPT_NA"));

        mockMvc.perform(post("/api/v1/admin/apps/{id}/finalize-registration", pendingApp.getId())
                        .with(freshJwt(globalAdmin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.activeIpConfig.probeStatus").value("EXEMPT_NA"));
    }

    private void assertSecretNeverLeakedInDbOrAudit(String secret, String opId) {
        assertThat(approvalRequestRepository.findByOperationId(opId))
                .isPresent()
                .get()
                .satisfies(ar -> assertThat(ar.getPayloadJson()).doesNotContain(secret));

        List<AuditLogEntity> audits = auditLogRepository.findByOperationIdOrderByCreatedAtDesc(opId);
        assertThat(audits).isNotEmpty();
        assertThat(audits).noneMatch(a -> a.getDetailsJson() != null && a.getDetailsJson().contains(secret));
    }

    private TenantEntity createActiveTenant(String slug, String displayName) {
        Instant now = Instant.now();
        TenantEntity tenant = new TenantEntity(
                UUID.randomUUID(),
                slug,
                displayName,
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/" + slug,
                "http://127.0.0.1:8080",
                "sso/tenants/" + slug + "/clients/admin-portal",
                TenantStatus.ACTIVE,
                false,
                now,
                now
        );
        return tenantRepository.saveAndFlush(tenant);
    }

    private AdminPrincipal registerAdmin(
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
        return new AdminPrincipal(issuer, subject, email, role, tenantId, Instant.now().minusSeconds(30), vn.company.sso.management.security.TestAuthSupport.LOA2_ACR);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor freshJwt(AdminPrincipal principal) {
        return vn.company.sso.management.security.TestAuthSupport.adminJwt(
                principal.issuer(),
                principal.subject(),
                Instant.now().minusSeconds(30).getEpochSecond()
        );
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
