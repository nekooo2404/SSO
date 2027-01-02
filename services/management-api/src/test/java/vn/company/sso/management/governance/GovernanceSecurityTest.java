package vn.company.sso.management.governance;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import vn.company.sso.management.audit.AuditLogEntity;
import vn.company.sso.management.audit.AuditLogRepository;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.StepUpRequiredException;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.security.HrmHmacVerifier;
import vn.company.sso.management.security.StepUpMfaGuard;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class GovernanceSecurityTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private AdminPrincipalResolver adminPrincipalResolver;

    @Autowired
    private ApprovalRequestRepository approvalRequestRepository;

    @Autowired
    private OperationRepository operationRepository;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private AuditService auditService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private SecretStore secretStore;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @Test
    void tenantAdminCrossTenantAccessThrowsForbiddenAndPersistsDeniedAuditLog() {
        UUID tenantA = insertTenant("tenant-a-" + UUID.randomUUID());
        UUID tenantB = insertTenant("tenant-b-" + UUID.randomUUID());
        String opId = "op-cross-tenant-" + UUID.randomUUID();

        AdminPrincipal tenantBAdmin = new AdminPrincipal(
                "https://login.sso.local/realms/tenant-b",
                "sub-tenant-b-admin",
                "admin-b@company.vn",
                AdminRole.TENANT_ADMIN,
                tenantB,
                Instant.now().minusSeconds(60)
        );

        assertThatThrownBy(() -> adminPrincipalResolver.assertCanAccessTenant(
                tenantBAdmin, tenantA, "APP_REGISTER", opId
        ))
                .isInstanceOf(ForbiddenException.class);

        List<AuditLogEntity> auditLogs = auditLogRepository.findByOperationIdOrderByCreatedAtDesc(opId);
        assertThat(auditLogs).isNotEmpty();
        AuditLogEntity denied = auditLogs.get(0);
        assertThat(denied.getOutcome()).isEqualTo("DENIED");
        assertThat(denied.getActorSub()).isEqualTo("sub-tenant-b-admin");
        assertThat(denied.getTenantId()).isEqualTo(tenantA);
        assertThat(denied.getAction()).isEqualTo("APP_REGISTER");
        assertThat(denied.getCorrelationId()).isNotBlank();
    }

    @Test
    void stepUpMfaGuardAllowsFreshAuthAndRejectsStaleAuthWithMaxAge900() {
        Instant fixedNow = Instant.parse("2026-12-22T10:00:00Z");
        Clock fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);
        GovernanceProperties props = new GovernanceProperties();
        props.setStepUpMaxAgeSeconds(900);

        StepUpMfaGuard guard = new StepUpMfaGuard(props, fixedClock);

        AdminPrincipal freshPrincipal = new AdminPrincipal(
                PLATFORM_ISS, "sub-fresh", "fresh@company.vn", AdminRole.GLOBAL_ADMIN, null,
                fixedNow.minus(Duration.ofMinutes(5)), "urn:qts:loa:2"
        );
        assertThatCode(() -> guard.requireFreshMfa(freshPrincipal)).doesNotThrowAnyException();

        AdminPrincipal stalePrincipal = new AdminPrincipal(
                PLATFORM_ISS, "sub-stale", "stale@company.vn", AdminRole.GLOBAL_ADMIN, null,
                fixedNow.minus(Duration.ofMinutes(20)), "urn:qts:loa:2"
        );
        assertThatThrownBy(() -> guard.requireFreshMfa(stalePrincipal))
                .isInstanceOf(StepUpRequiredException.class)
                .satisfies(ex -> assertThat(((StepUpRequiredException) ex).getMaxAge()).isEqualTo(900));
    }

    @Test
    void approvalServiceRejectsSameActorSodViolation() {
        UUID tenantA = insertTenant("tenant-sod-" + UUID.randomUUID());
        AdminPrincipal requester = new AdminPrincipal(
                PLATFORM_ISS, "global-same-actor", "ga@company.vn", AdminRole.GLOBAL_ADMIN, null,
                Instant.now().minusSeconds(60), "urn:qts:loa:2"
        );

        ApprovalRequestEntity request = approvalService.submitRequest(
                requester,
                ActionType.APP_REGISTER,
                tenantA,
                "app-1",
                "{\"appCode\":\"erp\"}",
                "op-sod-" + UUID.randomUUID()
        );

        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.PENDING);

        assertThatThrownBy(() -> approvalService.approve(
                request.getId(), requester, request.getVersion(), "self approve"
        ))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void approvalServiceRejectsTenantAdminApprovingAppRegister() {
        UUID tenantA = insertTenant("tenant-role-" + UUID.randomUUID());
        AdminPrincipal requester = new AdminPrincipal(
                "https://login.sso.local/realms/tenant-role",
                "ta-requester",
                "ta1@company.vn",
                AdminRole.TENANT_ADMIN,
                tenantA,
                Instant.now().minusSeconds(60),
                "urn:qts:loa:2"
        );
        AdminPrincipal otherTenantAdmin = new AdminPrincipal(
                "https://login.sso.local/realms/tenant-role",
                "ta-approver",
                "ta2@company.vn",
                AdminRole.TENANT_ADMIN,
                tenantA,
                Instant.now().minusSeconds(60),
                "urn:qts:loa:2"
        );

        ApprovalRequestEntity request = approvalService.submitRequest(
                requester,
                ActionType.APP_REGISTER,
                tenantA,
                "app-2",
                "{\"appCode\":\"crm\"}",
                "op-role-" + UUID.randomUUID()
        );

        assertThatThrownBy(() -> approvalService.approve(
                request.getId(), otherTenantAdmin, request.getVersion(), "tenant admin trying to approve"
        ))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void approvalServiceRejectsStaleExpectedVersionWithConflict() {
        UUID tenantA = insertTenant("tenant-ver-" + UUID.randomUUID());
        AdminPrincipal requester = new AdminPrincipal(
                PLATFORM_ISS, "ga-maker-ver", "maker@company.vn", AdminRole.GLOBAL_ADMIN, null,
                Instant.now().minusSeconds(60), "urn:qts:loa:2"
        );
        AdminPrincipal approver = new AdminPrincipal(
                PLATFORM_ISS, "sec-checker-ver", "checker@company.vn", AdminRole.SECURITY_APPROVER, null,
                Instant.now().minusSeconds(60), "urn:qts:loa:2"
        );

        ApprovalRequestEntity request = approvalService.submitRequest(
                requester,
                ActionType.APP_REGISTER,
                tenantA,
                "app-3",
                "{\"appCode\":\"hr\"}",
                "op-ver-" + UUID.randomUUID()
        );

        long staleVersion = request.getVersion() + 5;
        assertThatThrownBy(() -> approvalService.approve(
                request.getId(), approver, staleVersion, "stale version"
        ))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void approvalServiceAutoApproveModeTransitionsDirectlyAndRecordsAudit() {
        UUID tenantA = insertTenant("tenant-auto-" + UUID.randomUUID());
        GovernanceProperties autoProps = new GovernanceProperties();
        autoProps.setAutoApproveEnabled(true);
        autoProps.setStepUpMaxAgeSeconds(900);
        autoProps.setApprovalTtlHours(24);

        StepUpMfaGuard guard = new StepUpMfaGuard(autoProps, Clock.systemUTC());
        AtomicBoolean executorInvoked = new AtomicBoolean(false);
        ApprovalActionExecutor executor = new ApprovalActionExecutor() {
            @Override
            public ActionType supportedAction() {
                return ActionType.APP_REGISTER;
            }

            @Override
            public void execute(ApprovalRequestEntity request, AdminPrincipal actor) {
                executorInvoked.set(true);
            }
        };

        ApprovalService autoApprovalService = new ApprovalService(
                approvalRequestRepository,
                adminPrincipalResolver,
                guard,
                auditService,
                autoProps,
                List.of(executor),
                transactionManager,
                Clock.systemUTC()
        );

        AdminPrincipal requester = new AdminPrincipal(
                PLATFORM_ISS, "ga-auto", "ga-auto@company.vn", AdminRole.GLOBAL_ADMIN, null,
                Instant.now().minusSeconds(30), "urn:qts:loa:2"
        );
        String opId = "op-auto-" + UUID.randomUUID();

        ApprovalRequestEntity result = autoApprovalService.submitRequest(
                requester,
                ActionType.APP_REGISTER,
                tenantA,
                "app-auto",
                "{\"appCode\":\"billing\",\"client_secret\":\"secret-xyz\"}",
                opId
        );

        assertThat(executorInvoked).isTrue();
        assertThat(result.getStatus()).isIn(ApprovalStatus.APPROVED, ApprovalStatus.EXECUTED);

        List<AuditLogEntity> audits = auditLogRepository.findByOperationIdOrderByCreatedAtDesc(opId);
        assertThat(audits).isNotEmpty();
        assertThat(audits).noneMatch(a -> a.getDetailsJson() != null && a.getDetailsJson().contains("secret-xyz"));
    }

    @Test
    void hrmHmacVerifierValidatesHexAndBase64AndRejectsTamperedOrWrongSignature() throws Exception {
        String signingKey = "super-secret-hrm-hmac-key-2026";
        when(secretStore.getSecret("sso/hrm/hmac"))
                .thenReturn(Optional.of(Map.of("signing_key", signingKey)));

        HrmHmacVerifier verifier = new HrmHmacVerifier(secretStore);

        byte[] body = "{\"employeeCode\":\"EMP-001\",\"action\":\"UPSERT\"}".getBytes(StandardCharsets.UTF_8);
        byte[] rawMac = computeHmacSha256(signingKey, body);
        String hexSig = HexFormat.of().formatHex(rawMac);
        String base64Sig = Base64.getEncoder().encodeToString(rawMac);

        assertThat(verifier.verify(body, hexSig)).isTrue();
        assertThat(verifier.verify(body, "sha256=" + hexSig)).isTrue();
        assertThat(verifier.verify(body, base64Sig)).isTrue();

        byte[] tamperedBody = "{\"employeeCode\":\"EMP-999\",\"action\":\"UPSERT\"}".getBytes(StandardCharsets.UTF_8);
        assertThat(verifier.verify(tamperedBody, hexSig)).isFalse();
        assertThat(verifier.verify(body, "deadbeef")).isFalse();
        assertThat(verifier.verify(body, "")).isFalse();
        assertThat(verifier.verify(body, null)).isFalse();
    }

    @Test
    void approvalControllerEnforcesStepUpMfa403AndAllowsSecurityApproverApproval() throws Exception {
        UUID tenantA = insertTenant("tenant-http-" + UUID.randomUUID());
        String makerSub = "maker-http-" + UUID.randomUUID();
        String checkerSub = "checker-http-" + UUID.randomUUID();

        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, makerSub, "maker@company.vn",
                AdminRole.GLOBAL_ADMIN, null, true, Instant.now()
        ));
        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, checkerSub, "checker@company.vn",
                AdminRole.SECURITY_APPROVER, null, true, Instant.now()
        ));

        UUID appHttpId = UUID.randomUUID();
        Timestamp nowTs = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO applications (id, tenant_id, app_code, environment, client_id, display_name, owner_email, fqdn, redirect_uris, probe_exempt_na, secret_handed_off, status, version, created_at, updated_at) " +
                        "VALUES (?, ?, 'portal', 'PROD', ?, 'Portal App', 'owner@company.vn', 'portal.company.vn', '[\"https://portal.company.vn/cb\"]', TRUE, FALSE, 'DRAFT', 0, ?, ?)",
                appHttpId, tenantA, "portal-http-" + appHttpId.toString().substring(0, 8), nowTs, nowTs
        );
        jdbcTemplate.update(
                "INSERT INTO app_ip_configs (id, application_id, config_version, status, service_cidrs, port, shared_vip_approved, probe_status, probe_attempts, created_at, updated_at) " +
                        "VALUES (?, ?, 1, 'STAGED', '[\"10.20.10.10/32\"]', 443, FALSE, 'EXEMPT_NA', 0, ?, ?)",
                UUID.randomUUID(), appHttpId, nowTs, nowTs
        );

        AdminPrincipal makerPrincipal = new AdminPrincipal(
                PLATFORM_ISS, makerSub, "maker@company.vn", AdminRole.GLOBAL_ADMIN, null,
                Instant.now().minusSeconds(60), "urn:qts:loa:2"
        );
        ApprovalRequestEntity pending = approvalService.submitRequest(
                makerPrincipal, ActionType.APP_REGISTER, tenantA, appHttpId.toString(),
                "{\"appCode\":\"portal\"}", "op-http-" + UUID.randomUUID()
        );

        // GET /api/v1/auth/me returns resolved AdminPrincipal metadata + correlation header (Portal BFF session)
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(CorrelationIdFilter.HEADER_NAME, "corr-me-1")
                        .with(vn.company.sso.management.security.TestAuthSupport.portalSession(
                                PLATFORM_ISS, checkerSub, "checker@company.vn")))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdFilter.HEADER_NAME, "corr-me-1"))
                .andExpect(jsonPath("$.subject").value(checkerSub))
                .andExpect(jsonPath("$.role").value("SECURITY_APPROVER"));

        // Stale MFA -> 403 STEP_UP_REQUIRED with maxAge=900
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", pending.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + pending.getVersion() + ",\"reason\":\"ok\"}")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS, checkerSub, Instant.now().minus(Duration.ofMinutes(20)).getEpochSecond())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("STEP_UP_REQUIRED"))
                .andExpect(jsonPath("$.maxAge").value(900));

        // Fresh MFA -> 200 EXECUTED (executes AppRegisterApprovalExecutor)
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", pending.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + pending.getVersion() + ",\"reason\":\"verified\"}")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS, checkerSub, Instant.now().minusSeconds(60).getEpochSecond())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXECUTED"))
                .andExpect(jsonPath("$.approverSub").value(checkerSub));

        // Actuator health permitted without auth
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void hrmEndpointRequiresScopeIdempotencyKeyAndValidHmac() throws Exception {
        String signingKey = "hrm-filter-key";
        when(secretStore.getSecret("sso/hrm/hmac"))
                .thenReturn(Optional.of(Map.of("signing_key", signingKey)));

        String payload = "{\"employeeCode\":\"E100\"}";
        String validSig = HexFormat.of().formatHex(computeHmacSha256(signingKey, payload.getBytes(StandardCharsets.UTF_8)));

        // Missing scope -> 403
        mockMvc.perform(post("/api/v1/hrm/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload)
                        .header("Idempotency-Key", "idem-1")
                        .header("X-HRM-Signature", validSig)
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .audience(List.of("management-api")))))
                .andExpect(status().isForbidden());

        // Missing Idempotency-Key -> 400
        mockMvc.perform(post("/api/v1/hrm/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload)
                        .header("X-HRM-Signature", validSig)
                        .with(jwt()
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                                .jwt(j -> j
                                        .issuer(PLATFORM_ISS)
                                        .audience(List.of("management-api"))
                                        .claim("scope", "hrm:sync"))))
                .andExpect(status().isBadRequest());

        // Invalid signature -> 401
        mockMvc.perform(post("/api/v1/hrm/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload)
                        .header("Idempotency-Key", "idem-2")
                        .header("X-HRM-Signature", "bad-signature")
                        .with(jwt()
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                                .jwt(j -> j
                                        .issuer(PLATFORM_ISS)
                                        .audience(List.of("management-api"))
                                        .claim("scope", "hrm:sync"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingAdminBindingIsDeniedWith403AndAuditedAndListIsTenantScoped() throws Exception {
        UUID tenantA = insertTenant("tenant-list-a-" + UUID.randomUUID());
        UUID tenantB = insertTenant("tenant-list-b-" + UUID.randomUUID());
        String taASub = "ta-list-a-" + UUID.randomUUID();
        String taBSub = "ta-list-b-" + UUID.randomUUID();
        String taA2Sub = "ta-list-a2-" + UUID.randomUUID();
        String unknownSub = "unknown-sub-" + UUID.randomUUID();

        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(), "https://login.sso.local/realms/a", taASub, "ta-a@company.vn",
                AdminRole.TENANT_ADMIN, tenantA, true, Instant.now()
        ));
        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(), "https://login.sso.local/realms/a", taA2Sub, "ta-a2@company.vn",
                AdminRole.TENANT_ADMIN, tenantA, true, Instant.now()
        ));
        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(), "https://login.sso.local/realms/b", taBSub, "ta-b@company.vn",
                AdminRole.TENANT_ADMIN, tenantB, true, Instant.now()
        ));

        assertThat(adminBindingRepository.countByTenantIdAndRoleAndActiveTrue(tenantA, AdminRole.TENANT_ADMIN))
                .isEqualTo(2);

        // Unknown binding -> 403 + DENIED audit
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(CorrelationIdFilter.HEADER_NAME, "corr-unknown-1")
                        .with(vn.company.sso.management.security.TestAuthSupport.portalSession(
                                PLATFORM_ISS, unknownSub, "unknown@company.vn")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));

        List<AuditLogEntity> deniedAudits = auditLogRepository.findByCorrelationIdOrderByCreatedAtDesc("corr-unknown-1");
        assertThat(deniedAudits).isNotEmpty();
        assertThat(deniedAudits.get(0).getOutcome()).isEqualTo("DENIED");

        // Submit USER_DELETE in tenant A and tenant B
        AdminPrincipal taAPrincipal = new AdminPrincipal(
                "https://login.sso.local/realms/a", taASub, "ta-a@company.vn",
                AdminRole.TENANT_ADMIN, tenantA, Instant.now().minusSeconds(30), "urn:qts:loa:2"
        );
        AdminPrincipal taA2Principal = new AdminPrincipal(
                "https://login.sso.local/realms/a", taA2Sub, "ta-a2@company.vn",
                AdminRole.TENANT_ADMIN, tenantA, Instant.now().minusSeconds(30), "urn:qts:loa:2"
        );
        AdminPrincipal taBPrincipal = new AdminPrincipal(
                "https://login.sso.local/realms/b", taBSub, "ta-b@company.vn",
                AdminRole.TENANT_ADMIN, tenantB, Instant.now().minusSeconds(30), "urn:qts:loa:2"
        );
        AdminPrincipal secApprover = new AdminPrincipal(
                PLATFORM_ISS, "sec-del-check", "sec@company.vn",
                AdminRole.SECURITY_APPROVER, null, Instant.now().minusSeconds(30), "urn:qts:loa:2"
        );

        UUID userA1Id = UUID.randomUUID();
        Timestamp nowTs = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO identity_records (id, tenant_id, employee_code, issuer, subject, email, full_name, identity_source, source_version, status, legal_hold, version, created_at, updated_at) " +
                        "VALUES (?, ?, ?, ?, ?, 'u-a1@company.vn', 'User A1', 'HRM', 1, 'ACTIVE', FALSE, 0, ?, ?)",
                userA1Id, tenantA, "EMP-A1-" + userA1Id.toString().substring(0, 8),
                "https://login.sso.local/realms/a", "sub-a1-" + userA1Id, nowTs, nowTs
        );

        ApprovalRequestEntity reqA = approvalService.submitRequest(
                taAPrincipal, ActionType.USER_DELETE, tenantA, userA1Id.toString(), "{}", "op-del-a-" + UUID.randomUUID()
        );
        ApprovalRequestEntity reqB = approvalService.submitRequest(
                taBPrincipal, ActionType.USER_DELETE, tenantB, UUID.randomUUID().toString(), "{}", "op-del-b-" + UUID.randomUUID()
        );

        // Tenant A admin listing approvals only sees tenant A's requests
        mockMvc.perform(get("/api/v1/admin/approvals")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                "https://login.sso.local/realms/a", taASub)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + reqA.getId() + "')]").exists())
                .andExpect(jsonPath("$[?(@.id == '" + reqB.getId() + "')]").doesNotExist());

        // SECURITY_APPROVER cannot approve USER_DELETE
        assertThatThrownBy(() -> approvalService.approve(reqA.getId(), secApprover, reqA.getVersion(), "not allowed"))
                .isInstanceOf(ForbiddenException.class);

        // Tenant B admin cannot approve Tenant A's USER_DELETE
        assertThatThrownBy(() -> approvalService.approve(reqA.getId(), taBPrincipal, reqA.getVersion(), "cross tenant"))
                .isInstanceOf(ForbiddenException.class);

        // Second Tenant A admin CAN approve Tenant A's USER_DELETE (executes UserDeleteApprovalExecutor)
        ApprovalRequestEntity approvedA = approvalService.approve(
                reqA.getId(), taA2Principal, reqA.getVersion(), "same tenant peer approved"
        );
        assertThat(approvedA.getStatus()).isEqualTo(ApprovalStatus.EXECUTED);

        // Reject flow via controller
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/reject", reqB.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + reqB.getVersion() + ",\"reason\":\"reject test\"}")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(
                                PLATFORM_ISS, createGlobalAdminBinding())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.decisionReason").value("reject test"));

        // OperationEntity persistence sanity check
        String opId = "op-track-" + UUID.randomUUID();
        OperationEntity op = operationRepository.saveAndFlush(new OperationEntity(
                opId, "USER_DELETE", tenantA, "user-a1", "PENDING", 0, 5, "{}", "corr-op-1",
                Instant.now(), Instant.now()
        ));
        assertThat(operationRepository.findById(op.getOperationId())).isPresent();
    }

    @Test
    void crossTenantApproveWithStaleVersionReturnsForbiddenAndAuditsDeniedInsteadOfConflict() {
        UUID tenantA = insertTenant("tenant-idor-a-" + UUID.randomUUID());
        UUID tenantB = insertTenant("tenant-idor-b-" + UUID.randomUUID());
        String opId = "op-idor-" + UUID.randomUUID();

        AdminPrincipal makerTenantA = new AdminPrincipal(
                "https://login.sso.local/realms/idor-a",
                "ta-idor-a",
                "a@company.vn",
                AdminRole.TENANT_ADMIN,
                tenantA,
                Instant.now().minusSeconds(30),
                "urn:qts:loa:2"
        );
        AdminPrincipal attackerTenantB = new AdminPrincipal(
                "https://login.sso.local/realms/idor-b",
                "ta-idor-b",
                "b@company.vn",
                AdminRole.TENANT_ADMIN,
                tenantB,
                Instant.now().minusSeconds(30),
                "urn:qts:loa:2"
        );

        ApprovalRequestEntity pending = approvalService.submitRequest(
                makerTenantA, ActionType.USER_DELETE, tenantA, "user-victim", "{}", opId
        );
        long deliberatelyStaleVersion = pending.getVersion() + 99;

        assertThatThrownBy(() -> approvalService.approve(
                pending.getId(), attackerTenantB, deliberatelyStaleVersion, "probing stale version"
        ))
                .isInstanceOf(ForbiddenException.class);

        List<AuditLogEntity> audits = auditLogRepository.findByOperationIdOrderByCreatedAtDesc(opId);
        assertThat(audits).anySatisfy(a -> {
            assertThat(a.getOutcome()).isEqualTo("DENIED");
            assertThat(a.getActorSub()).isEqualTo("ta-idor-b");
            assertThat(a.getTenantId()).isEqualTo(tenantA);
            assertThat(a.getAction()).isEqualTo("APPROVAL_APPROVE");
        });

        // Also verify reject enforces tenant scope before version/status check
        assertThatThrownBy(() -> approvalService.reject(
                pending.getId(), attackerTenantB, deliberatelyStaleVersion, "probing reject"
        ))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void executorFailurePersistsFailedStatusWithoutRollingBackApprovalOrDivergingAudit() {
        UUID tenantA = insertTenant("tenant-exec-fail-" + UUID.randomUUID());
        GovernanceProperties props = new GovernanceProperties();
        props.setAutoApproveEnabled(false);
        props.setStepUpMaxAgeSeconds(900);
        props.setApprovalTtlHours(24);

        ApprovalActionExecutor failingExecutor = new ApprovalActionExecutor() {
            @Override
            public ActionType supportedAction() {
                return ActionType.APP_REGISTER;
            }

            @Override
            public void execute(ApprovalRequestEntity request, AdminPrincipal actor) {
                throw new IllegalStateException("Keycloak downstream unavailable");
            }
        };

        ApprovalService serviceWithFailingExec = new ApprovalService(
                approvalRequestRepository,
                adminPrincipalResolver,
                new StepUpMfaGuard(props, Clock.systemUTC()),
                auditService,
                props,
                List.of(failingExecutor),
                transactionManager,
                Clock.systemUTC()
        );

        AdminPrincipal maker = new AdminPrincipal(
                PLATFORM_ISS, "maker-exec-fail", "maker@company.vn", AdminRole.GLOBAL_ADMIN, null,
                Instant.now().minusSeconds(30), "urn:qts:loa:2"
        );
        AdminPrincipal checker = new AdminPrincipal(
                PLATFORM_ISS, "checker-exec-fail", "checker@company.vn", AdminRole.SECURITY_APPROVER, null,
                Instant.now().minusSeconds(30), "urn:qts:loa:2"
        );

        String opId = "op-exec-fail-" + UUID.randomUUID();
        ApprovalRequestEntity pending = serviceWithFailingExec.submitRequest(
                maker, ActionType.APP_REGISTER, tenantA, "app-fail", "{\"appCode\":\"fail-app\"}", opId
        );

        assertThatThrownBy(() -> serviceWithFailingExec.approve(
                pending.getId(), checker, pending.getVersion(), "approve then fail"
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Keycloak downstream unavailable");

        ApprovalRequestEntity reloaded = approvalRequestRepository.findById(pending.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(ApprovalStatus.FAILED);
        assertThat(reloaded.getApproverSub()).isEqualTo("checker-exec-fail");

        List<AuditLogEntity> audits = auditLogRepository.findByOperationIdOrderByCreatedAtDesc(opId);
        assertThat(audits).extracting(AuditLogEntity::getOutcome)
                .contains("SUBMITTED", "APPROVED", "FAILED");

        // Also verify auto-approve mode with throwing executor persists FAILED (does not vanish)
        GovernanceProperties autoProps = new GovernanceProperties();
        autoProps.setAutoApproveEnabled(true);
        ApprovalService autoFailService = new ApprovalService(
                approvalRequestRepository,
                adminPrincipalResolver,
                new StepUpMfaGuard(autoProps, Clock.systemUTC()),
                auditService,
                autoProps,
                List.of(failingExecutor),
                transactionManager,
                Clock.systemUTC()
        );

        String autoOpId = "op-auto-exec-fail-" + UUID.randomUUID();
        assertThatThrownBy(() -> autoFailService.submitRequest(
                maker, ActionType.APP_REGISTER, tenantA, "app-auto-fail", "{}", autoOpId
        ))
                .isInstanceOf(IllegalStateException.class);

        ApprovalRequestEntity autoReloaded = approvalRequestRepository.findByOperationId(autoOpId).orElseThrow();
        assertThat(autoReloaded.getStatus()).isEqualTo(ApprovalStatus.FAILED);
        assertThat(auditLogRepository.findByOperationIdOrderByCreatedAtDesc(autoOpId))
                .extracting(AuditLogEntity::getOutcome)
                .contains("SUBMITTED", "AUTO_APPROVED", "FAILED");
    }

    @Test
    void oversizedAndControlCharCorrelationIdAndIdempotencyKeyHeadersAreSafelyHandledWithout500() throws Exception {
        String signingKey = "hrm-header-safety-key";
        when(secretStore.getSecret("sso/hrm/hmac"))
                .thenReturn(Optional.of(Map.of("signing_key", signingKey)));

        String oversizedCorrId = "corr-" + "x".repeat(200) + "\r\nX-Injected: evil";
        String unknownSub = "unknown-corr-" + UUID.randomUUID();

        // >128-char & CR/LF X-Correlation-Id on /api/v1/auth/me (triggers audit persistence) -> 403 (NOT 500)
        var mvcResult = mockMvc.perform(get("/api/v1/auth/me")
                        .header(CorrelationIdFilter.HEADER_NAME, oversizedCorrId)
                        .with(vn.company.sso.management.security.TestAuthSupport.portalSession(
                                PLATFORM_ISS, unknownSub, "unknown-corr@company.vn")))
                .andExpect(status().isForbidden())
                .andReturn();

        String returnedCorrId = mvcResult.getResponse().getHeader(CorrelationIdFilter.HEADER_NAME);
        assertThat(returnedCorrId).isNotBlank();
        assertThat(returnedCorrId.length()).isLessThanOrEqualTo(CorrelationIdFilter.MAX_LENGTH);
        assertThat(returnedCorrId).doesNotContain("\r").doesNotContain("\n");

        List<AuditLogEntity> corrAudits = auditLogRepository.findByCorrelationIdOrderByCreatedAtDesc(returnedCorrId);
        assertThat(corrAudits).isNotEmpty();
        assertThat(corrAudits.get(0).getOutcome()).isEqualTo("DENIED");

        // >128-char Idempotency-Key on /api/v1/hrm/events -> 400 Bad Request (NOT 500 DB truncation)
        String payload = "{\"employeeCode\":\"E200\"}";
        String validSig = HexFormat.of().formatHex(computeHmacSha256(signingKey, payload.getBytes(StandardCharsets.UTF_8)));
        String oversizedIdemKey = "idem-" + "y".repeat(200);

        mockMvc.perform(post("/api/v1/hrm/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload)
                        .header(CorrelationIdFilter.HEADER_NAME, oversizedCorrId)
                        .header("Idempotency-Key", oversizedIdemKey)
                        .header("X-HRM-Signature", validSig)
                        .with(jwt()
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                                .jwt(j -> j
                                        .issuer(PLATFORM_ISS)
                                        .audience(List.of("management-api"))
                                        .claim("scope", "hrm:sync"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        // Control char (HTAB passes StrictHttpFirewall) -> rejected by HrmHmacFilter with 400 JSON
        mockMvc.perform(post("/api/v1/hrm/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload)
                        .header("Idempotency-Key", "idem-bad\tkey")
                        .header("X-HRM-Signature", validSig)
                        .with(jwt()
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                                .jwt(j -> j
                                        .issuer(PLATFORM_ISS)
                                        .audience(List.of("management-api"))
                                        .claim("scope", "hrm:sync"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        // CR/LF in Idempotency-Key -> rejected with 400 (firewall/filter defense-in-depth, never 500)
        mockMvc.perform(post("/api/v1/hrm/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload)
                        .header("Idempotency-Key", "idem-bad\r\nkey")
                        .header("X-HRM-Signature", validSig)
                        .with(jwt()
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                                .jwt(j -> j
                                        .issuer(PLATFORM_ISS)
                                        .audience(List.of("management-api"))
                                        .claim("scope", "hrm:sync"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void oidcBffSessionResolvesAdminPrincipalEnforcesCsrfAndForwardsPkceAndStepUpMaxAge() throws Exception {
        String oidcSub = "ga-oidc-" + UUID.randomUUID();
        String tenantSlug = "cty-bff-" + UUID.randomUUID().toString().substring(0, 8);
        UUID tenantId = insertTenant(tenantSlug);
        jdbcTemplate.update(
                "UPDATE tenants SET vault_secret_path = ? WHERE id = ?",
                "sso/tenants/" + tenantSlug + "/clients/admin-portal",
                tenantId
        );

        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, oidcSub, "ga-oidc@company.vn",
                AdminRole.GLOBAL_ADMIN, null, true, Instant.now()
        ));

        when(secretStore.getSecret("sso/platform/admin-portal"))
                .thenReturn(Optional.of(Map.of("client_id", "admin-portal", "client_secret", "platform-bff-secret")));
        when(secretStore.getSecret("sso/tenants/" + tenantSlug + "/clients/admin-portal"))
                .thenReturn(Optional.of(Map.of("client_id", "admin-portal", "client_secret", "tenant-bff-secret")));

        Instant authTime = Instant.now().minusSeconds(45);
        OidcIdToken idToken = OidcIdToken.withTokenValue("id-token-value")
                .issuer(PLATFORM_ISS)
                .subject(oidcSub)
                .claim("email", "ga-oidc@company.vn")
                .claim("auth_time", authTime.getEpochSecond())
                .issuedAt(authTime)
                .expiresAt(authTime.plusSeconds(300))
                .build();
        OidcUser oidcUser = new DefaultOidcUser(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                idToken,
                "sub"
        );

        // 1. Unauthenticated /api/v1/auth/me MUST return 401 (never 302 redirect)
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized());

        // 2. OIDC BFF session GET /api/v1/auth/me resolves AdminPrincipal & emits XSRF-TOKEN cookie
        mockMvc.perform(get("/api/v1/auth/me")
                        .with(oidcLogin().oidcUser(oidcUser)))
                .andExpect(status().isOk())
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andExpect(jsonPath("$.issuer").value(PLATFORM_ISS))
                .andExpect(jsonPath("$.subject").value(oidcSub))
                .andExpect(jsonPath("$.role").value("GLOBAL_ADMIN"))
                .andExpect(jsonPath("$.global").value(true));

        // 3. OIDC BFF session mutating POST WITHOUT CSRF token MUST be rejected with 403
        mockMvc.perform(post("/api/v1/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .with(oidcLogin().oidcUser(oidcUser)))
                .andExpect(status().isForbidden());

        // 4. Logout without CSRF rejected (403); logout WITH CSRF succeeds (200)
        mockMvc.perform(post("/api/v1/auth/logout")
                        .with(oidcLogin().oidcUser(oidcUser)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "sso.qtsgroup.vn")
                        .with(oidcLogin().oidcUser(oidcUser))
                        .with(vn.company.sso.management.security.TestAuthSupport.cookieCsrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("logged_out"))
                .andExpect(jsonPath("$.ssoLogoutUrl").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.startsWith(PLATFORM_ISS + "/protocol/openid-connect/logout"),
                        org.hamcrest.Matchers.containsString("client_id=admin-portal"),
                        org.hamcrest.Matchers.containsString("id_token_hint="),
                        org.hamcrest.Matchers.containsString("post_logout_redirect_uri=https%3A%2F%2Fsso.qtsgroup.vn%2F%3Flogged_out%3D1")
                )));

        // 4b. Unauthenticated tenant enumeration endpoint is closed (401 Unauthorized)
        mockMvc.perform(get("/api/v1/auth/tenants"))
                .andExpect(status().isUnauthorized());

        // 5. /oauth2/authorization/platform redirects 302 to Keycloak with PKCE S256, capped max_age & prompt=login
        var platformRedirect = mockMvc.perform(get("/oauth2/authorization/platform")
                        .param("max_age", "900")
                        .param("prompt", "login")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "admin.sso.local")
                        .header("X-Forwarded-Port", "443"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        String platformLoc = platformRedirect.getResponse().getHeader("Location");
        assertThat(platformLoc)
                .startsWith(PLATFORM_ISS + "/protocol/openid-connect/auth")
                .contains("code_challenge_method=S256")
                .contains("max_age=900")
                .contains("prompt=login")
                .contains("redirect_uri=https://admin.sso.local/login/oauth2/code/platform");

        // 6. Excessively large max_age is capped to 3600
        var cappedRedirect = mockMvc.perform(get("/oauth2/authorization/platform")
                        .param("max_age", "99999"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(cappedRedirect.getResponse().getHeader("Location")).contains("max_age=3600");

        // 7. Non-numeric max_age is ignored cleanly
        var invalidMaxAgeRedirect = mockMvc.perform(get("/oauth2/authorization/platform")
                        .param("max_age", "invalid"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(invalidMaxAgeRedirect.getResponse().getHeader("Location")).doesNotContain("max_age=");

        // 8. Dynamic active tenant registration redirects to tenant realm
        var tenantRedirect = mockMvc.perform(get("/oauth2/authorization/{slug}", tenantSlug)
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "admin.sso.local")
                        .header("X-Forwarded-Port", "443"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(tenantRedirect.getResponse().getHeader("Location"))
                .startsWith("https://login.sso.local/realms/" + tenantSlug + "/protocol/openid-connect/auth")
                .contains("code_challenge_method=S256")
                .contains("redirect_uri=https://admin.sso.local/login/oauth2/code/" + tenantSlug);
    }

    private String createGlobalAdminBinding() {
        String sub = "ga-reject-" + UUID.randomUUID();
        adminBindingRepository.save(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, sub, "ga-reject@company.vn",
                AdminRole.GLOBAL_ADMIN, null, true, Instant.now()
        ));
        return sub;
    }

    private UUID insertTenant(String slug) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO tenants (id, slug, display_name, isolation_mode, issuer_url, status, legal_hold, version, created_at, updated_at) " +
                        "VALUES (?, ?, ?, 'LOGICAL_REALM', ?, 'ACTIVE', FALSE, 0, ?, ?)",
                id, slug, "Tenant " + slug, "https://login.sso.local/realms/" + slug, now, now
        );
        return id;
    }

    private static byte[] computeHmacSha256(String secret, byte[] payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return mac.doFinal(payload);
    }
}
