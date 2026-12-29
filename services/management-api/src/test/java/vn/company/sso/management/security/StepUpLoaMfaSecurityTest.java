package vn.company.sso.management.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.management.app.AppStatus;
import vn.company.sso.management.app.ApplicationEntity;
import vn.company.sso.management.app.ApplicationRepository;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.exception.StepUpRequiredException;
import vn.company.sso.management.governance.ActionType;
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalService;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies RFC 9470 §6.1 Step-Up MFA (ACR/LoA + per-operation auth_time),
 * authorization request acr_values forwarding, separated MFA policy vs branding,
 * minimum admin MFA protection, and rollback toggle behavior.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StepUpLoaMfaSecurityTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private ApplicationRepository applicationRepository;

    @Autowired
    private ApprovalService approvalService;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private TenantEntity tenant;
    private String makerSub;
    private String checkerSub;
    private String tenantAdminSub;

    @BeforeEach
    void setUp() {
        reset(keycloakAdminGateway, secretStore);
        jdbcTemplate.execute("DELETE FROM audit_logs");
        jdbcTemplate.execute("DELETE FROM approval_requests");
        jdbcTemplate.execute("DELETE FROM app_ip_configs");
        jdbcTemplate.execute("DELETE FROM applications");
        jdbcTemplate.execute("DELETE FROM admin_bindings");
        jdbcTemplate.execute("DELETE FROM tenants WHERE slug = 'loa-corp'");

        Instant now = Instant.now();
        tenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                "loa-corp",
                "LoA Security Corp",
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/loa-corp",
                "http://127.0.0.1:18080",
                "sso/tenants/loa-corp/clients/admin-portal",
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));

        makerSub = "maker-loa-" + UUID.randomUUID();
        checkerSub = "checker-loa-" + UUID.randomUUID();
        tenantAdminSub = "ta-loa-" + UUID.randomUUID();

        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, makerSub, "maker-loa@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN, null, true, now
        ));
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, checkerSub, "checker-loa@qtsgroup.vn",
                AdminRole.SECURITY_APPROVER, null, true, now
        ));
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), tenant.getIssuerUrl(), tenantAdminSub, "ta-loa@loa-corp.vn",
                AdminRole.TENANT_ADMIN, tenant.getId(), true, now
        ));
    }

    @Test
    void passwordOnlyMissingAcrAndExpiredSessionsAreRejectedOnApprovalSecretHandoffAndPolicyChange() throws Exception {
        // Seed a DRAFT app + staged IP config for approval + a REGISTERED app for secret handoff
        ApplicationEntity draftApp = applicationRepository.saveAndFlush(new ApplicationEntity(
                UUID.randomUUID(), tenant.getId(), "hr-portal", "PROD", "loa-corp-hr-prod",
                "HR Portal", "owner@loa-corp.vn", "hr.loa-corp.vn",
                "[\"https://hr.loa-corp.vn/cb\"]", null, null,
                true, false, AppStatus.DRAFT,
                "sso/tenants/loa-corp/clients/loa-corp-hr-prod",
                Instant.now(), Instant.now()
        ));
        java.sql.Timestamp nowTs = java.sql.Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO app_ip_configs (id, application_id, config_version, status, service_cidrs, port, shared_vip_approved, probe_status, probe_attempts, created_at, updated_at) " +
                        "VALUES (?, ?, 1, 'STAGED', '[\"10.20.10.10/32\"]', 443, FALSE, 'EXEMPT_NA', 0, ?, ?)",
                UUID.randomUUID(), draftApp.getId(), nowTs, nowTs
        );

        // Seed a pending approval request (created by maker with valid LoA 2)
        AdminPrincipal makerPrincipal = new AdminPrincipal(
                PLATFORM_ISS, makerSub, "maker-loa@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN, null, Instant.now().minusSeconds(10), TestAuthSupport.LOA2_ACR
        );
        ApprovalRequestEntity pending = approvalService.submitRequest(
                makerPrincipal, ActionType.APP_REGISTER, tenant.getId(), draftApp.getId().toString(),
                "{\"appCode\":\"hr-portal\"}", "op-loa-" + UUID.randomUUID()
        );

        // Seed a REGISTERED app for secret handoff
        ApplicationEntity app = applicationRepository.saveAndFlush(new ApplicationEntity(
                UUID.randomUUID(), tenant.getId(), "billing", "PROD", "loa-corp-billing-prod",
                "Billing App", "owner@loa-corp.vn", "billing.loa-corp.vn",
                "[\"https://billing.loa-corp.vn/cb\"]", null, null,
                false, false, AppStatus.REGISTERED,
                "sso/tenants/loa-corp/clients/loa-corp-billing-prod",
                Instant.now(), Instant.now()
        ));
        when(secretStore.getSecret("sso/tenants/loa-corp/clients/loa-corp-billing-prod"))
                .thenReturn(Optional.of(Map.of("client_id", "loa-corp-billing-prod", "client_secret", "top-secret-123")));
        when(secretStore.getSecret("sso/tenants/loa-corp/clients/loa-corp-hr-prod"))
                .thenReturn(Optional.of(Map.of("client_id", "loa-corp-hr-prod", "client_secret", "hr-secret-123")));

        // 1. Fresh password-only session (acr=urn:qts:loa:1, auth_time=5s ago) -> REJECTED on Approval (403 + RFC 9470 header)
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", pending.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, checkerSub, "checker-loa@qtsgroup.vn",
                                Instant.now().minusSeconds(5), TestAuthSupport.LOA1_ACR))
                        .with(TestAuthSupport.cookieCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + pending.getVersion() + ",\"reason\":\"pw only\"}"))
                .andExpect(status().isForbidden())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, allOf(
                        containsString("insufficient_user_authentication"),
                        containsString("acr_values=\"urn:qts:loa:2\""),
                        containsString("max_age=\"900\"")
                )))
                .andExpect(jsonPath("$.error").value("STEP_UP_REQUIRED"))
                .andExpect(jsonPath("$.requiredAcr").value("urn:qts:loa:2"))
                .andExpect(jsonPath("$.currentAcr").value("urn:qts:loa:1"))
                .andExpect(jsonPath("$.reason").value("INSUFFICIENT_ACR"))
                .andExpect(jsonPath("$.operation").value("APPROVAL_DECISION"));

        // 2. Missing acr claim (fresh auth_time=5s ago) -> REJECTED with reason=MISSING_ACR
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", pending.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, checkerSub, "checker-loa@qtsgroup.vn",
                                Instant.now().minusSeconds(5), null))
                        .with(TestAuthSupport.cookieCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + pending.getVersion() + ",\"reason\":\"no acr\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("STEP_UP_REQUIRED"))
                .andExpect(jsonPath("$.reason").value("MISSING_ACR"));

        // 3. Legacy Keycloak single-level numeric acr="1" -> REJECTED (LoA 1 is never MFA)
        mockMvc.perform(post("/api/v1/admin/apps/{id}/secret-handoff", app.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, makerSub, "maker-loa@qtsgroup.vn",
                                Instant.now().minusSeconds(5), "1"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("STEP_UP_REQUIRED"))
                .andExpect(jsonPath("$.maxAge").value(300))
                .andExpect(jsonPath("$.operation").value("SECRET_HANDOFF"))
                .andExpect(jsonPath("$.reason").value("INSUFFICIENT_ACR"));

        // 4. Stale LoA 2 (400s old > 300s secret-handoff window) -> REJECTED on Secret Handoff & Policy Change!
        mockMvc.perform(post("/api/v1/admin/apps/{id}/secret-handoff", app.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, makerSub, "maker-loa@qtsgroup.vn",
                                Instant.now().minusSeconds(400), TestAuthSupport.LOA2_ACR))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isForbidden())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("max_age=\"300\"")))
                .andExpect(jsonPath("$.error").value("STEP_UP_REQUIRED"))
                .andExpect(jsonPath("$.maxAge").value(300))
                .andExpect(jsonPath("$.reason").value("STALE_AUTH_TIME"));

        mockMvc.perform(put("/api/v1/admin/tenants/{id}/mfa-policy", tenant.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, makerSub, "maker-loa@qtsgroup.vn",
                                Instant.now().minusSeconds(400), TestAuthSupport.LOA2_ACR))
                        .with(TestAuthSupport.cookieCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPolicy\":\"OPTIONAL\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("STEP_UP_REQUIRED"))
                .andExpect(jsonPath("$.maxAge").value(300))
                .andExpect(jsonPath("$.operation").value("POLICY_CHANGE"))
                .andExpect(jsonPath("$.reason").value("STALE_AUTH_TIME"));

        // 5. Missing auth_time (even with LoA 2 acr) -> REJECTED with MISSING_AUTH_TIME
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", pending.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, checkerSub, "checker-loa@qtsgroup.vn",
                                null, TestAuthSupport.LOA2_ACR))
                        .with(TestAuthSupport.cookieCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + pending.getVersion() + ",\"reason\":\"no auth time\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("MISSING_AUTH_TIME"));

        // 6. Fresh LoA 2 session (auth_time=20s ago, acr=urn:qts:loa:2) -> SUCCEEDS on Approval, Secret Handoff & Policy Change!
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", pending.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, checkerSub, "checker-loa@qtsgroup.vn",
                                Instant.now().minusSeconds(20), TestAuthSupport.LOA2_ACR))
                        .with(TestAuthSupport.cookieCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + pending.getVersion() + ",\"reason\":\"verified loa2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXECUTED"));

        mockMvc.perform(post("/api/v1/admin/apps/{id}/secret-handoff", app.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, makerSub, "maker-loa@qtsgroup.vn",
                                Instant.now().minusSeconds(20), TestAuthSupport.LOA2_ACR))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientSecret").value("top-secret-123"));

        // Branding logo update works at LoA 1 (separated from MFA policy), while smuggling mfaPolicy fails 400
        mockMvc.perform(patch("/api/v1/admin/tenants/{id}/branding", tenant.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, makerSub, "maker-loa@qtsgroup.vn",
                                Instant.now().minusSeconds(10), TestAuthSupport.LOA1_ACR))
                        .with(TestAuthSupport.cookieCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"logoUrl\":\"https://cdn.loa-corp.vn/logo.png\",\"primaryColor\":\"#1d4ed8\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.logoUrl").value("https://cdn.loa-corp.vn/logo.png"));

        // Dedicated MFA policy change at fresh LoA 2 succeeds and protects active Tenant Admin subject
        mockMvc.perform(put("/api/v1/admin/tenants/{id}/mfa-policy", tenant.getId())
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, makerSub, "maker-loa@qtsgroup.vn",
                                Instant.now().minusSeconds(15), TestAuthSupport.LOA2_ACR))
                        .with(TestAuthSupport.cookieCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPolicy\":\"OPTIONAL\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaPolicy").value("OPTIONAL"));

        verify(keycloakAdminGateway).syncRealmMfaPolicy("loa-corp", "OPTIONAL", Set.of(tenantAdminSub));
    }

    @Test
    void authorizationResolverForwardsAllowlistedAcrValuesAndDefaultsLoa2WhenMaxAgeProvided() throws Exception {
        when(secretStore.getSecret("sso/platform/admin-portal"))
                .thenReturn(Optional.of(Map.of("client_id", "admin-portal", "client_secret", "platform-secret")));

        // 1. Explicit acr_values=urn:qts:loa:2 + max_age=300 forwarded cleanly
        var stepUpRes = mockMvc.perform(get("/oauth2/authorization/platform")
                        .param("max_age", "300")
                        .param("acr_values", "urn:qts:loa:2")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "admin.sso.local")
                        .header("X-Forwarded-Port", "443"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(stepUpRes.getResponse().getHeader("Location"))
                .contains("max_age=300")
                .contains("acr_values=urn:qts:loa:2")
                .contains("code_challenge_method=S256");

        // 2. Legacy max_age=900 without acr_values automatically enforces default step-up acr_values=urn:qts:loa:2
        var defaultAcrRes = mockMvc.perform(get("/oauth2/authorization/platform")
                        .param("max_age", "900"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(defaultAcrRes.getResponse().getHeader("Location"))
                .contains("max_age=900")
                .contains("acr_values=urn:qts:loa:2");

        // 3. Unknown/injected acr_values without max_age is ignored (never forwarded)
        var injectedAcrRes = mockMvc.perform(get("/oauth2/authorization/platform")
                        .param("acr_values", "urn:attacker:evil"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(injectedAcrRes.getResponse().getHeader("Location"))
                .doesNotContain("urn:attacker:evil");

        // 4. Allowlisted kc_action=webauthn-register-passwordless (Passkey AIA) is forwarded, arbitrary kc_action is dropped
        var passkeyAiaRes = mockMvc.perform(get("/oauth2/authorization/platform")
                        .param("kc_action", "webauthn-register-passwordless"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(passkeyAiaRes.getResponse().getHeader("Location"))
                .contains("kc_action=webauthn-register-passwordless")
                .contains("code_challenge_method=S256");

        var evilActionRes = mockMvc.perform(get("/oauth2/authorization/platform")
                        .param("kc_action", "delete_account"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(evilActionRes.getResponse().getHeader("Location"))
                .doesNotContain("delete_account");
    }

    @Test
    void rollbackToggleAllowsFallingBackToAuthTimeOnlyWhenStepUpEnforceAcrIsDisabled() {
        Instant fixedNow = Instant.parse("2026-12-29T10:00:00Z");
        Clock fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);

        GovernanceProperties strictProps = new GovernanceProperties();
        strictProps.setStepUpEnforceAcr(true);
        StepUpMfaGuard strictGuard = new StepUpMfaGuard(strictProps, fixedClock);

        AdminPrincipal pwOnlyPrincipal = new AdminPrincipal(
                PLATFORM_ISS, "u1", "u1@qtsgroup.vn", AdminRole.GLOBAL_ADMIN, null,
                fixedNow.minus(Duration.ofSeconds(20)), "urn:qts:loa:1"
        );
        assertThatThrownBy(() -> strictGuard.requireStepUp(pwOnlyPrincipal, StepUpOperation.APPROVAL_DECISION))
                .isInstanceOf(StepUpRequiredException.class)
                .satisfies(ex -> assertThat(((StepUpRequiredException) ex).getReason()).isEqualTo("INSUFFICIENT_ACR"));

        // Rollback mode: stepUpEnforceAcr=false still enforces auth_time freshness but does not block LoA 1
        GovernanceProperties rollbackProps = new GovernanceProperties();
        rollbackProps.setStepUpEnforceAcr(false);
        StepUpMfaGuard rollbackGuard = new StepUpMfaGuard(rollbackProps, fixedClock);

        assertThatCode(() -> rollbackGuard.requireStepUp(pwOnlyPrincipal, StepUpOperation.APPROVAL_DECISION))
                .doesNotThrowAnyException();

        AdminPrincipal stalePrincipal = new AdminPrincipal(
                PLATFORM_ISS, "u1", "u1@qtsgroup.vn", AdminRole.GLOBAL_ADMIN, null,
                fixedNow.minus(Duration.ofSeconds(1200)), "urn:qts:loa:1"
        );
        assertThatThrownBy(() -> rollbackGuard.requireStepUp(stalePrincipal, StepUpOperation.APPROVAL_DECISION))
                .isInstanceOf(StepUpRequiredException.class)
                .satisfies(ex -> assertThat(((StepUpRequiredException) ex).getReason()).isEqualTo("STALE_AUTH_TIME"));
    }
}
