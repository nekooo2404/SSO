package vn.company.sso.management;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.config.GovernanceStartupGuard;
import vn.company.sso.management.governance.ActionType;
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalService;
import vn.company.sso.management.identity.HrmBulkThrottleGuard;
import vn.company.sso.management.identity.HrmEventType;
import vn.company.sso.management.identity.HrmIdentityEventRequest;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
import vn.company.sso.management.secret.SecretRedactor;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantService;
import vn.company.sso.management.tenant.TenantStatus;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Comprehensive adversarial security test suite covering all 10 governance,
 * multi-tenant IDOR, SoD, Step-Up MFA, optimistic locking, HRM ingress/HMAC/DoS,
 * startup guard, template injection, and secret redaction attack vectors.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class GovernanceAndHrmAttackTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";
    private static final String HRM_SIGNING_KEY = "phase4-adversarial-hrm-hmac-key";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TenantService tenantService;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private HrmBulkThrottleGuard hrmBulkThrottleGuard;

    @Autowired
    private SecretRedactor secretRedactor;

    @Autowired
    private vn.company.sso.management.app.CidrValidator cidrValidator;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private TenantEntity tenantA;
    private TenantEntity tenantB;
    private AdminPrincipal tenantAdminA;
    private AdminPrincipal tenantAdminB;
    private AdminPrincipal globalMaker;
    private AdminPrincipal securityChecker;

    @BeforeEach
    void setUp() {
        reset(keycloakAdminGateway, secretStore);
        hrmBulkThrottleGuard.reset();
        when(secretStore.getSecret("sso/hrm/hmac"))
                .thenReturn(Optional.of(Map.of("signing_key", HRM_SIGNING_KEY)));

        tenantA = createActiveTenant("atk-ta-" + shortId(), "Tenant A Corp");
        tenantB = createActiveTenant("atk-tb-" + shortId(), "Tenant B Corp");

        tenantAdminA = registerAdmin(tenantA.getIssuerUrl(), "ta-sub-" + shortId(),
                "admin-a@corp.vn", AdminRole.TENANT_ADMIN, tenantA.getId());
        tenantAdminB = registerAdmin(tenantB.getIssuerUrl(), "tb-sub-" + shortId(),
                "admin-b@corp.vn", AdminRole.TENANT_ADMIN, tenantB.getId());
        globalMaker = registerAdmin(PLATFORM_ISS, "ga-maker-" + shortId(),
                "maker@platform.vn", AdminRole.GLOBAL_ADMIN, null);
        securityChecker = registerAdmin(PLATFORM_ISS, "sec-checker-" + shortId(),
                "checker@platform.vn", AdminRole.SECURITY_APPROVER, null);
    }

    // Vector 1: Cross-tenant IDOR (Tenant B admin viewing/mutating Tenant A users/apps/approvals, including spoofed tenantId) -> 403
    @Test
    void vector01_crossTenantIdorAcrossUsersAppsAndApprovalsDeniedWith403() throws Exception {
        UUID userAId = UUID.randomUUID();
        UUID appAId = UUID.randomUUID();
        Timestamp nowTs = Timestamp.from(Instant.now());

        jdbcTemplate.update(
                "INSERT INTO identity_records (id, tenant_id, employee_code, issuer, subject, email, full_name, identity_source, source_version, status, legal_hold, version, created_at, updated_at) " +
                        "VALUES (?, ?, ?, ?, ?, 'victim-a@corp.vn', 'Victim A', 'HRM', 1, 'ACTIVE', FALSE, 0, ?, ?)",
                userAId, tenantA.getId(), "EMP-A-" + shortId(), tenantA.getIssuerUrl(), "sub-victim-" + shortId(), nowTs, nowTs
        );
        jdbcTemplate.update(
                "INSERT INTO applications (id, tenant_id, app_code, environment, client_id, display_name, owner_email, fqdn, redirect_uris, probe_exempt_na, secret_handed_off, status, version, created_at, updated_at) " +
                        "VALUES (?, ?, 'crm', 'PROD', ?, 'Tenant A CRM', 'owner@a.vn', 'crm.a.vn', '[\"https://crm.a.vn/cb\"]', TRUE, FALSE, 'REGISTERED', 0, ?, ?)",
                appAId, tenantA.getId(), "crm-a-" + shortId(), nowTs, nowTs
        );

        ApprovalRequestEntity approvalA = approvalService.submitRequest(
                tenantAdminA, ActionType.USER_DELETE, tenantA.getId(), userAId.toString(), "{}", "op-idor-" + shortId()
        );

        // 1a. View Tenant A users via spoofed ?tenantId=tenantA -> 403
        mockMvc.perform(get("/api/v1/admin/users")
                        .param("tenantId", tenantA.getId().toString())
                        .with(freshJwt(tenantAdminB)))
                .andExpect(status().isForbidden());

        // 1b. Mutate Tenant A user (PATCH /api/v1/admin/users/{id}) -> 403
        mockMvc.perform(patch("/api/v1/admin/users/{id}", userAId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"hijacked@evil.vn\",\"expectedVersion\":0}")
                        .with(freshJwt(tenantAdminB)))
                .andExpect(status().isForbidden());

        // 1c. Create local user with spoofed tenantId=tenantA in body -> 403
        mockMvc.perform(post("/api/v1/admin/users/local")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "%s",
                                  "employeeCode": "SPOOF-1",
                                  "email": "spoof@a.vn",
                                  "firstName": "Spoof",
                                  "lastName": "Actor"
                                }
                                """.formatted(tenantA.getId()))
                        .with(freshJwt(tenantAdminB)))
                .andExpect(status().isForbidden());

        // 1d. View Tenant A apps via spoofed ?tenantId=tenantA -> 403
        mockMvc.perform(get("/api/v1/admin/apps")
                        .param("tenantId", tenantA.getId().toString())
                        .with(freshJwt(tenantAdminB)))
                .andExpect(status().isForbidden());

        // 1e. Register app with spoofed tenantId=tenantA -> 403
        mockMvc.perform(post("/api/v1/admin/apps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "%s",
                                  "appCode": "spoof-app",
                                  "environment": "DEV",
                                  "displayName": "Spoof App",
                                  "ownerEmail": "evil@b.vn",
                                  "fqdn": "spoof.a.vn",
                                  "redirectUris": ["https://spoof.a.vn/cb"],
                                  "serviceCidrs": ["10.20.30.10/32"],
                                  "port": 443,
                                  "probeExemptNa": true
                                }
                                """.formatted(tenantA.getId()))
                        .with(freshJwt(tenantAdminB)))
                .andExpect(status().isForbidden());

        // 1f. Mutate Tenant A app (promote-pilot) -> 403
        mockMvc.perform(post("/api/v1/admin/apps/{id}/promote-pilot", appAId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0}")
                        .with(freshJwt(tenantAdminB)))
                .andExpect(status().isForbidden());

        // 1g. Approve Tenant A approval request -> 403
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", approvalA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + approvalA.getVersion() + ",\"reason\":\"idor approve\"}")
                        .with(freshJwt(tenantAdminB)))
                .andExpect(status().isForbidden());
    }

    // Vector 2: Self-approval Maker-Checker SoD bypass (approver_sub == requester_sub) -> 403
    @Test
    void vector02_selfApprovalSodBypassDeniedWith403() throws Exception {
        ApprovalRequestEntity req = approvalService.submitRequest(
                globalMaker, ActionType.APP_REGISTER, tenantA.getId(), "app-sod-target", "{}", "op-sod-" + shortId()
        );

        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", req.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + req.getVersion() + ",\"reason\":\"self approve\"}")
                        .with(freshJwt(globalMaker)))
                .andExpect(status().isForbidden());
    }

    // Vector 3: Stale Step-Up MFA (auth_time 20m ago > 900s) -> 403 STEP_UP_REQUIRED
    @Test
    void vector03_staleStepUpMfaDeniedWith403StepUpRequired() throws Exception {
        ApprovalRequestEntity req = approvalService.submitRequest(
                globalMaker, ActionType.APP_REGISTER, tenantA.getId(), "app-mfa-target", "{}", "op-mfa-" + shortId()
        );

        long staleAuthTime = Instant.now().minus(Duration.ofMinutes(20)).getEpochSecond();
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", req.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + req.getVersion() + ",\"reason\":\"stale mfa\"}")
                        .with(jwt().jwt(j -> j
                                .issuer(securityChecker.issuer())
                                .subject(securityChecker.subject())
                                .claim("auth_time", staleAuthTime))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("STEP_UP_REQUIRED"))
                .andExpect(jsonPath("$.maxAge").value(900));
    }

    // Vector 4: Optimistic locking stale version -> 409 Conflict
    @Test
    void vector04_optimisticLockingStaleVersionRejectedWith409Conflict() throws Exception {
        ApprovalRequestEntity req = approvalService.submitRequest(
                globalMaker, ActionType.APP_REGISTER, tenantA.getId(), "app-ver-target", "{}", "op-ver-" + shortId()
        );

        long staleVersion = req.getVersion() + 42;
        mockMvc.perform(post("/api/v1/admin/approvals/{id}/approve", req.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + staleVersion + ",\"reason\":\"stale version\"}")
                        .with(freshJwt(securityChecker)))
                .andExpect(status().isConflict());

        // Also verify tenant PATCH with stale version returns 409
        mockMvc.perform(patch("/api/v1/admin/tenants/{id}", tenantA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Stale Rename\",\"expectedVersion\":" + (tenantA.getVersion() + 9) + "}")
                        .with(freshJwt(globalMaker)))
                .andExpect(status().isConflict());
    }

    // Vector 5: HRM HMAC spoofing (missing sig, wrong sig, tampered body, missing hrm:sync scope) -> 401/403
    @Test
    void vector05_hrmHmacSpoofingAndMissingScopeRejected() throws Exception {
        String validPayload = objectMapper.writeValueAsString(new HrmIdentityEventRequest(
                "op-hmac-1", tenantA.getSlug(), "EMP-HMAC-1", 1L,
                HrmEventType.USER_CREATED, "hmac1@corp.vn", "Hmac", "Test"
        ));
        String validSig = signHmac(validPayload);

        // 5a. Missing signature -> 401
        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload)
                        .header("Idempotency-Key", "idem-missing-sig")
                        .with(hrmJwt()))
                .andExpect(status().isUnauthorized());

        // 5b. Wrong signature -> 401
        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload)
                        .header("Idempotency-Key", "idem-wrong-sig")
                        .header("X-HRM-Signature", "sha256=deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef")
                        .with(hrmJwt()))
                .andExpect(status().isUnauthorized());

        // 5c. Tampered body with original signature -> 401
        String tamperedPayload = validPayload.replace("EMP-HMAC-1", "EMP-TAMPERED");
        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tamperedPayload)
                        .header("Idempotency-Key", "idem-tampered")
                        .header("X-HRM-Signature", validSig)
                        .with(hrmJwt()))
                .andExpect(status().isUnauthorized());

        // 5d. Missing hrm:sync scope -> 403
        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload)
                        .header("Idempotency-Key", "idem-no-scope")
                        .header("X-HRM-Signature", validSig)
                        .with(jwt().jwt(j -> j
                                .issuer(PLATFORM_ISS)
                                .audience(List.of("management-api")))))
                .andExpect(status().isForbidden());
    }

    // Vector 6: Oversized HRM POST body (> 1 MiB) -> 413 PAYLOAD_TOO_LARGE
    @Test
    void vector06_oversizedHrmPostBodyRejectedWith413PayloadTooLarge() throws Exception {
        String hugePadding = "X".repeat(1_048_600);
        String hugeBody = """
                {
                  "operationId": "op-oversized",
                  "tenantSlug": "%s",
                  "employeeCode": "EMP-BIG",
                  "sourceVersion": 1,
                  "eventType": "USER_CREATED",
                  "email": "big@corp.vn",
                  "firstName": "%s",
                  "lastName": "Body"
                }
                """.formatted(tenantA.getSlug(), hugePadding);

        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(hugeBody)
                        .header("Idempotency-Key", "idem-oversized-413")
                        .header("X-HRM-Signature", "sha256=unused")
                        .with(hrmJwt()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error").value("PAYLOAD_TOO_LARGE"));
    }

    // Vector 7: HRM bulk batch > 500 items -> 400, and exceeding throttle -> 429 + Retry-After header
    @Test
    void vector07_hrmBatchOver500Returns400AndThrottleExceedReturns429WithRetryAfter() throws Exception {
        // 7a. 501 items -> 400
        List<HrmIdentityEventRequest> over500 = new ArrayList<>(501);
        for (int i = 0; i < 501; i++) {
            over500.add(new HrmIdentityEventRequest(
                    "op-501-" + i, tenantA.getSlug(), "EMP-501-" + i, 1L,
                    HrmEventType.USER_CREATED, "u" + i + "@corp.vn", "F", String.valueOf(i)
            ));
        }
        String over500Json = objectMapper.writeValueAsString(over500);
        mockMvc.perform(post("/api/v1/hrm/identity-events/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(over500Json)
                        .header("Idempotency-Key", "idem-501")
                        .header("X-HRM-Signature", signHmac(over500Json))
                        .with(hrmJwt()))
                .andExpect(status().isBadRequest());

        // 7b. Exhaust 300/min quota -> next request returns 429 + Retry-After
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenAnswer(inv -> "kc-sub-" + UUID.randomUUID().toString().substring(0, 8));

        for (int b = 0; b < 2; b++) {
            List<HrmIdentityEventRequest> batch = new ArrayList<>(150);
            for (int i = 0; i < 150; i++) {
                int idx = b * 150 + i;
                batch.add(new HrmIdentityEventRequest(
                        "op-thr-" + idx, tenantA.getSlug(), "EMP-THR-" + idx, 1L,
                        HrmEventType.USER_CREATED, "thr" + idx + "@corp.vn", "T", String.valueOf(idx)
                ));
            }
            String json = objectMapper.writeValueAsString(batch);
            mockMvc.perform(post("/api/v1/hrm/identity-events/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json)
                            .header("Idempotency-Key", "idem-thr-" + b)
                            .header("X-HRM-Signature", signHmac(json))
                            .with(hrmJwt()))
                    .andExpect(status().isOk());
        }

        String oneMore = objectMapper.writeValueAsString(new HrmIdentityEventRequest(
                "op-thr-301", tenantA.getSlug(), "EMP-THR-301", 1L,
                HrmEventType.USER_CREATED, "thr301@corp.vn", "Over", "Quota"
        ));
        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oneMore)
                        .header("Idempotency-Key", "idem-thr-301")
                        .header("X-HRM-Signature", signHmac(oneMore))
                        .with(hrmJwt()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
    }

    // Vector 8: GovernanceStartupGuard throws IllegalStateException when auto-approve-enabled=true on prod profile
    @Test
    void vector08_governanceStartupGuardBlocksAutoApproveOnProdProfile() {
        GovernanceProperties props = new GovernanceProperties();
        props.setAutoApproveEnabled(true);

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        GovernanceStartupGuard guard = new GovernanceStartupGuard(props, prodEnv);
        assertThatThrownBy(guard::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("auto-approve-enabled")
                .hasMessageContaining("prod");
    }

    // Vector 9: Template injection ({{ADMIN_PORTAL_SECRET}} in tenant display name) does not substitute secret
    @Test
    void vector09_templateInjectionInTenantDisplayNameDoesNotSubstituteSecret() throws Exception {
        String slug = "cty-tpl-" + shortId();
        String maliciousName = "Evil {{ADMIN_PORTAL_SECRET}} Corp";

        when(secretStore.getSecret("sso/tenants/" + slug + "/clients/admin-portal")).thenReturn(Optional.empty());
        when(keycloakAdminGateway.realmExists(slug)).thenReturn(false);
        when(keycloakAdminGateway.createUser(eq(slug), any(KeycloakUserRequest.class)))
                .thenReturn("kc-tpl-admin-sub");

        TenantService.TenantApprovalSubmission submission = tenantService.requestCreateTenant(
                globalMaker,
                new TenantService.CreateTenantCmd(
                        slug, maliciousName, IsolationMode.LOGICAL_REALM,
                        "tpl-admin", "tpl@corp.vn", "op-tpl-" + shortId()
                )
        );
        approvalService.approve(
                submission.approvalRequest().getId(),
                securityChecker,
                submission.approvalRequest().getVersion(),
                "approve template injection test"
        );

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> secretCaptor = ArgumentCaptor.forClass(Map.class);
        verify(secretStore).putSecret(eq("sso/tenants/" + slug + "/clients/admin-portal"), secretCaptor.capture());
        String generatedSecret = secretCaptor.getValue().get("client_secret");
        assertThat(generatedSecret).isNotBlank();

        ArgumentCaptor<String> realmJsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(keycloakAdminGateway).createRealmFromJson(realmJsonCaptor.capture());
        String renderedJson = realmJsonCaptor.getValue();
        JsonNode root = objectMapper.readTree(renderedJson);

        assertThat(root.path("displayName").asText()).isEqualTo(maliciousName);
        assertThat(root.path("displayName").asText()).doesNotContain(generatedSecret);
        assertThat(root.path("displayNameHtml").asText()).isEqualTo(maliciousName);
        assertThat(root.path("clients").get(0).path("secret").asText()).isEqualTo(generatedSecret);
        assertThat(renderedJson.indexOf(generatedSecret))
                .isEqualTo(renderedJson.lastIndexOf(generatedSecret));
    }

    // Vector 10: SecretRedactor strips raw Bearer JWTs, client_secret, password, and hvs.* Vault tokens
    @Test
    void vector10_secretRedactorStripsBearerJwtsClientSecretPasswordAndVaultTokens() throws Exception {
        String rawJwt = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiJ1c2VyLTEyMyIsImF1ZCI6ImRlbW8tY3JtIn0.c2lnbmF0dXJlLWJ5dGVz";
        String vaultToken = "hvs.CAESIJfakeRootToken9876543210";

        String payload = """
                {
                  "action": "APP_REGISTER",
                  "client_secret": "s3cr3t-client-value",
                  "password": "SuperSecretPassword!1",
                  "message": "Upstream rejected Bearer %s while reading Vault token %s",
                  "embeddedJwt": "%s",
                  "nested": {
                    "vaultRef": "%s",
                    "notes": ["ok", "Bearer %s", "token=%s"]
                  }
                }
                """.formatted(rawJwt, vaultToken, rawJwt, vaultToken, rawJwt, vaultToken);

        String redacted = secretRedactor.redactJson(payload);
        JsonNode tree = objectMapper.readTree(redacted);

        assertThat(tree.path("action").asText()).isEqualTo("APP_REGISTER");
        assertThat(tree.path("client_secret").asText()).isEqualTo(SecretRedactor.REDACTED);
        assertThat(tree.path("password").asText()).isEqualTo(SecretRedactor.REDACTED);

        assertThat(redacted)
                .doesNotContain("s3cr3t-client-value")
                .doesNotContain("SuperSecretPassword!1")
                .doesNotContain("eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9")
                .doesNotContain(rawJwt)
                .doesNotContain(vaultToken);

        // Also verify direct text redaction
        String scrubbedLine = secretRedactor.redactText("Auth failed: Bearer " + rawJwt + " / " + vaultToken);
        assertThat(scrubbedLine)
                .doesNotContain(rawJwt)
                .doesNotContain(vaultToken)
                .contains(SecretRedactor.REDACTED);
    }

    // Vector 11: CidrValidator admission-time IPv4/IPv6 prefix-masked SSRF range blocking
    @Test
    void vector11_cidrValidatorBlocksSsrfIpv4AndIpv6OverlapBypassAndAllowsValidCidrs() {
        List<String> blockedCidrs = List.of(
                "127.0.0.1/32",
                "127.0.0.1/16",
                "169.254.169.254/32",
                "169.254.0.1/16",
                "0.0.0.1/16",
                "100.64.0.1/16",
                "224.0.0.1/16",
                "255.255.255.255/32",
                "::1/128",
                "::/128",
                "::127.0.0.1/128",
                "::169.254.169.254/128",
                "::2/64",
                "::2/120",
                "::1:0/48",
                "::ffff:10.0.0.1/96",
                "::ffff:169.0.0.1/104",
                "::ffff:169.254.169.254/128",
                "::ffff:127.0.0.1/128",
                "fc00::/48",
                "fd12:3456::1/128",
                "fe80::/48",
                "ff02::/48"
        );
        for (String blocked : blockedCidrs) {
            assertThatThrownBy(() -> cidrValidator.validateSingleCidr(blocked))
                    .as("CidrValidator must reject SSRF-blocked CIDR %s", blocked)
                    .isInstanceOf(IllegalArgumentException.class);
        }

        List<String> allowedCidrs = List.of(
                "10.20.30.10/32",
                "10.20.30.0/24",
                "172.16.10.0/24",
                "192.168.10.0/24",
                "198.51.100.5/32",
                "203.0.113.0/24",
                "2001:db8:abcd::/48",
                "2001:db8:1:2::/64",
                "2606:4700:4700::1111/128",
                "::ffff:10.20.30.0/120"
        );
        for (String allowed : allowedCidrs) {
            cidrValidator.validateSingleCidr(allowed);
        }
    }

    private TenantEntity createActiveTenant(String slug, String displayName) {
        Instant now = Instant.now();
        return tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                displayName,
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/" + slug,
                "http://127.0.0.1:18080",
                "sso/tenants/" + slug + "/clients/admin-portal",
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));
    }

    private AdminPrincipal registerAdmin(String issuer, String subject, String email, AdminRole role, UUID tenantId) {
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), issuer, subject, email, role, tenantId, true, Instant.now()
        ));
        return new AdminPrincipal(issuer, subject, email, role, tenantId, Instant.now().minusSeconds(30));
    }

    private org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor freshJwt(
            AdminPrincipal principal
    ) {
        return jwt().jwt(j -> j
                .issuer(principal.issuer())
                .subject(principal.subject())
                .claim("auth_time", Instant.now().minusSeconds(30).getEpochSecond()));
    }

    private org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor hrmJwt() {
        return jwt()
                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                .jwt(j -> j
                        .issuer(PLATFORM_ISS)
                        .audience(List.of("management-api"))
                        .claim("scope", "hrm:sync"));
    }

    private static String signHmac(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(HRM_SIGNING_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
