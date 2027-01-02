package vn.company.sso.management.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.management.audit.AuditLogRepository;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TrustAndSecurityCenterTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";
    private static final String GLOBAL_SUB = "wavea-global-admin-sub";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private AuditService auditService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private TenantEntity activeTenant;

    @BeforeEach
    void setUp() {
        Instant now = Instant.now();
        if (adminBindingRepository.findByIssuerAndSubjectAndActiveTrue(PLATFORM_ISS, GLOBAL_SUB).isEmpty()) {
            adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                    UUID.randomUUID(),
                    PLATFORM_ISS,
                    GLOBAL_SUB,
                    "global-wavea@qtsgroup.vn",
                    AdminRole.GLOBAL_ADMIN,
                    null,
                    true,
                    now
            ));
        }
        activeTenant = tenantRepository.findBySlug("wavea-corp").orElseGet(() -> {
            TenantEntity t = new TenantEntity(
                    UUID.randomUUID(),
                    "wavea-corp",
                    "Wave A Corp",
                    IsolationMode.LOGICAL_REALM,
                    "https://login.sso.local/realms/wavea-corp",
                    "https://login.sso.local",
                    "sso/tenants/wavea-corp/admin-portal",
                    TenantStatus.ACTIVE,
                    false,
                    now,
                    now
            );
            t.setLogoUrl("https://cdn.wavea.vn/logo.png");
            t.setPrimaryColor("#1d4ed8");
            t.setMfaPolicy("RISK_BASED");
            return tenantRepository.saveAndFlush(t);
        });
    }

    @Test
    void publicTrustStatusAndBrandingEndpointsWorkAnonymously() throws Exception {
        when(keycloakAdminGateway.realmExists("platform")).thenReturn(true);
        when(secretStore.probeHealth()).thenReturn(true);

        mockMvc.perform(get("/api/v1/public/trust-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overallStatus").value("OPERATIONAL"))
                .andExpect(jsonPath("$.uptimeTarget").value("99.9%"))
                .andExpect(jsonPath("$.platformVersion").value("QTS Identity"))
                .andExpect(jsonPath("$.activeTenants").doesNotExist())
                .andExpect(jsonPath("$.activeApps").doesNotExist())
                .andExpect(jsonPath("$.services.length()").value(5))
                .andExpect(jsonPath("$.services[?(@.code=='kms')].status").value("OPERATIONAL"))
                .andExpect(jsonPath("$.services[?(@.code=='vault')]").isEmpty())
                .andExpect(jsonPath("$.services[?(@.code=='keycloak')]").isEmpty())
                .andExpect(jsonPath("$.services[?(@.code=='postgres')]").isEmpty())
                .andExpect(jsonPath("$.controls.length()").value(6));

        // Adversarial negative proof: if KMS is sealed/down, Trust Center MUST flip to DEGRADED (no hardcoded green!)
        when(secretStore.probeHealth()).thenReturn(false);
        mockMvc.perform(get("/api/v1/public/trust-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overallStatus").value("DEGRADED"))
                .andExpect(jsonPath("$.services[?(@.code=='kms')].status").value("DEGRADED"));

        mockMvc.perform(get("/api/v1/public/branding").param("realm", "wavea-corp"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(true))
                .andExpect(jsonPath("$.displayName").value("Wave A Corp"))
                .andExpect(jsonPath("$.primaryColor").value("#1d4ed8"))
                .andExpect(jsonPath("$.mfaPolicy").value("RISK_BASED"));

        mockMvc.perform(get("/api/v1/public/branding").param("realm", "platform"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(false));

        // Platform operator discovery works dynamically from DB without exposing operator usernames in frontend JS
        mockMvc.perform(post("/api/v1/auth/discover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"global-wavea"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(true))
                .andExpect(jsonPath("$.tenantSlug").value("platform"));

        mockMvc.perform(post("/api/v1/auth/discover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"random-unknown-user"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(false));
    }

    @Test
    void tenantBrandingUpdateValidatesInputsAndAuditExportNeutralizesFormulaInjection() throws Exception {
        // Reject unsafe javascript: URL
        mockMvc.perform(patch("/api/v1/admin/tenants/{id}/branding", activeTenant.getId())
                        .with(TestAuthSupport.adminJwt(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"logoUrl":"javascript:alert(1)","primaryColor":"#0f766e"}
                                """))
                .andExpect(status().isBadRequest());

        // Attempting to smuggle mfaPolicy through /branding is rejected (must use dedicated /mfa-policy)
        mockMvc.perform(patch("/api/v1/admin/tenants/{id}/branding", activeTenant.getId())
                        .with(TestAuthSupport.adminJwt(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"logoUrl":"https://cdn.wavea.vn/brand.svg","primaryColor":"#0f766e","mfaPolicy":"REQUIRED_ALL"}
                                """))
                .andExpect(status().isBadRequest());

        // Accept valid co-branding ONLY (no mfaPolicy)
        mockMvc.perform(patch("/api/v1/admin/tenants/{id}/branding", activeTenant.getId())
                        .with(TestAuthSupport.adminJwt(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"logoUrl":"https://cdn.wavea.vn/brand.svg","primaryColor":"#0f766e"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.logoUrl").value("https://cdn.wavea.vn/brand.svg"))
                .andExpect(jsonPath("$.primaryColor").value("#0f766e"));

        // Dedicated MFA policy endpoint requires LoA 2 Step-Up MFA and syncs Keycloak with protected admin subjects
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/admin/tenants/{id}/mfa-policy", activeTenant.getId())
                        .with(TestAuthSupport.adminJwt(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"mfaPolicy":"REQUIRED_ALL"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaPolicy").value("REQUIRED_ALL"));

        verify(keycloakAdminGateway).syncRealmMfaPolicy("wavea-corp", "REQUIRED_ALL", java.util.Set.of());

        // Insert a CSV formula-injection payload in audit logs and export CSV
        auditService.record(new AuditRecordCmd(
                "corr-csv-test",
                "op-csv-test",
                PLATFORM_ISS,
                GLOBAL_SUB,
                activeTenant.getId(),
                "=CMD|' /C calc'!A0",
                "TENANT",
                activeTenant.getId().toString(),
                "SUCCESS",
                "{\"note\":\"test\"}"
        ));

        mockMvc.perform(get("/api/v1/admin/audit-logs/export")
                        .param("format", "csv")
                        .param("operationId", "op-csv-test")
                        .with(TestAuthSupport.adminJwt(PLATFORM_ISS, GLOBAL_SUB)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString(".csv")))
                .andExpect(content().string(containsString("\"'=CMD|' /C calc'!A0\"")));
    }

    @Test
    void nativeSecurityCenterListsSessionsAndEnforcesOwnershipOnRevoke() throws Exception {
        long nowMs = Instant.now().toEpochMilli();
        when(keycloakAdminGateway.listUserSessions("platform", GLOBAL_SUB)).thenReturn(List.of(
                new KeycloakAdminGateway.KeycloakUserSession("sess-own-1", "10.0.0.5", nowMs - 60_000, nowMs, List.of("admin-portal"))
        ));
        when(keycloakAdminGateway.listUserCredentials("platform", GLOBAL_SUB)).thenReturn(List.of(
                new KeycloakAdminGateway.KeycloakUserCredential("cred-1", "webauthn-passwordless", "iPhone FaceID", nowMs)
        ));

        mockMvc.perform(get("/api/v1/auth/security/overview")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaPolicy").value("REQUIRED_ALL"))
                .andExpect(jsonPath("$.hasPasskey").value(true))
                .andExpect(jsonPath("$.hasTotp").value(false))
                .andExpect(jsonPath("$.securityScore").value(70))
                .andExpect(jsonPath("$.mfaRequiredForRole").value(true))
                .andExpect(jsonPath("$.sessions[0].id").value("sess-own-1"));

        // IDOR check: cannot revoke someone else's session ID
        mockMvc.perform(delete("/api/v1/auth/security/sessions/sess-other-999")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isNotFound());

        // Own session revoke succeeds
        mockMvc.perform(delete("/api/v1/auth/security/sessions/sess-own-1")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(true));

        verify(keycloakAdminGateway).deleteSession("platform", "sess-own-1");
    }

    @Test
    void webPushSubscriptionEndpointsPersistAndUnsubscribeCleanly() throws Exception {
        // Adversarial Anti-SSRF checks: loopback, cloud metadata, internal Docker hosts, userinfo tricks -> 400
        for (String ssrfUrl : List.of(
                "https://127.0.0.1/ssrf",
                "https://169.254.169.254/latest/meta-data/",
                "https://sso-vault:8200/v1/sys/health",
                "https://fcm.googleapis.com@127.0.0.1/bypass",
                "http://fcm.googleapis.com/fcm/send/insecure",
                "https://fcm.googleapis.com:8443/fcm/send/nonstandard-port"
        )) {
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/security/push/subscribe")
                            .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                            .with(TestAuthSupport.cookieCsrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"endpoint\":\"" + ssrfUrl + "\",\"p256dh\":\"BOragdemoKey123\",\"auth\":\"authSecret456\"}"))
                    .andExpect(status().isBadRequest());
        }

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/security/push/subscribe")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"endpoint":"https://fcm.googleapis.com/fcm/send/demo-sub-1","p256dh":"BOragdemoKey123","auth":"authSecret456"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subscribed").value(true));

        mockMvc.perform(get("/api/v1/auth/security/push/config")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subscribedDevices").value(1));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/security/push/test")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attempted").value(1))
                .andExpect(jsonPath("$.delivered").value(0))
                .andExpect(jsonPath("$.vapidConfigured").value(false))
                .andExpect(jsonPath("$.error").value("VAPID_KEYS_NOT_CONFIGURED"));

        mockMvc.perform(delete("/api/v1/auth/security/push/subscribe")
                        .param("endpoint", "https://fcm.googleapis.com/fcm/send/demo-sub-1")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unsubscribed").value(true));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/security/push/test")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attempted").value(0))
                .andExpect(jsonPath("$.error").value("NO_SUBSCRIPTIONS"));
    }

    @Test
    void tenantMfaCanBeDisabledAndUsersCanToggleOwnTwoStepVerificationSafely() throws Exception {
        // 1. Toggle tenant MFA policy to DISABLED -> passes empty protectedAdminSubjects so no forced OTP
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/admin/tenants/{id}/mfa-policy", activeTenant.getId())
                        .with(TestAuthSupport.adminJwt(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPolicy\":\"DISABLED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaPolicy").value("DISABLED"));
        verify(keycloakAdminGateway).syncRealmMfaPolicy("wavea-corp", "DISABLED", java.util.Set.of());

        long nowMs = Instant.now().toEpochMilli();
        // 2. When MFA is required (platform Superadmin) and user ONLY has OTP -> cannot turn off last factor (409)
        when(keycloakAdminGateway.listUserCredentials("platform", GLOBAL_SUB)).thenReturn(List.of(
                new KeycloakAdminGateway.KeycloakUserCredential("cred-pwd", "password", "Password", nowMs),
                new KeycloakAdminGateway.KeycloakUserCredential("cred-otp-1", "otp", "Google Authenticator", nowMs)
        ));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/auth/security/mfa/disable-totp")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isConflict());

        // Never allow deleting password credential via MFA endpoint (403)
        mockMvc.perform(delete("/api/v1/auth/security/mfa/credentials/cred-pwd")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isForbidden());

        // 3. When user ALSO has a Passkey backup -> turning off OTP succeeds and clears CONFIGURE_TOTP!
        when(keycloakAdminGateway.listUserCredentials("platform", GLOBAL_SUB)).thenReturn(List.of(
                new KeycloakAdminGateway.KeycloakUserCredential("cred-otp-1", "otp", "Google Authenticator", nowMs),
                new KeycloakAdminGateway.KeycloakUserCredential("cred-pk-1", "webauthn-passwordless", "Windows Hello", nowMs)
        ));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/auth/security/mfa/disable-totp")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, GLOBAL_SUB, "global-wavea@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disabled").value(true))
                .andExpect(jsonPath("$.removedCount").value(1));

        verify(keycloakAdminGateway).deleteUserCredential("platform", GLOBAL_SUB, "cred-otp-1");
        verify(keycloakAdminGateway).removeUserRequiredAction("platform", GLOBAL_SUB, "CONFIGURE_TOTP");
    }
}
