package vn.company.sso.management.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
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
import vn.company.sso.management.security.HrmHmacVerifier;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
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
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
    private ObjectMapper objectMapper;

    @Autowired
    private HrmProperties hrmProperties;

    @Autowired
    private UserAdminService userAdminService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TenantHrmConfigRepository tenantHrmConfigRepository;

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

    private final Map<String, Map<String, String>> inMemoryVault = new ConcurrentHashMap<>();

    private TenantEntity tenantA;
    private TenantEntity tenantB;
    private AdminPrincipal globalAdmin;
    private String originalTenantSlug;
    private boolean originalEnabled;
    private boolean originalAuthoritativeOnly;

    @BeforeEach
    void setUp() {
        reset(qSystemHrmGateway, keycloakAdminGateway, secretStore);
        inMemoryVault.clear();
        when(secretStore.getSecret(anyString())).thenAnswer(inv -> Optional.ofNullable(inMemoryVault.get(inv.getArgument(0))));
        doAnswer(inv -> {
            inMemoryVault.put(inv.getArgument(0), Map.copyOf(inv.getArgument(1)));
            return null;
        }).when(secretStore).putSecret(anyString(), anyMap());

        originalTenantSlug = hrmProperties.getQsystem().getTenantSlug();
        originalEnabled = hrmProperties.getQsystem().isEnabled();
        originalAuthoritativeOnly = hrmProperties.isAuthoritativeOnly();

        Instant now = Instant.now();
        tenantA = createTenant("silo-a-" + shortId(), "Doanh nghiệp A", now);
        tenantB = createTenant("silo-b-" + shortId(), "Doanh nghiệp B", now);

        hrmProperties.getQsystem().setEnabled(false);
        hrmProperties.setAuthoritativeOnly(true);

        String adminSub = "ga-hrm-" + shortId();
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
        globalAdmin = new AdminPrincipal(PLATFORM_ISS, adminSub, "superadmin@qtsgroup.vn", AdminRole.GLOBAL_ADMIN, null, now, vn.company.sso.management.security.TestAuthSupport.LOA2_ACR);
    }

    @AfterEach
    void tearDown() {
        hrmProperties.getQsystem().setTenantSlug(originalTenantSlug);
        hrmProperties.getQsystem().setEnabled(originalEnabled);
        hrmProperties.setAuthoritativeOnly(originalAuthoritativeOnly);
    }

    @Test
    void authoritativeOnlyBlocksManualLocalCreateAndProfileEdit() {
        AdminPrincipal tenantAAdmin = new AdminPrincipal(
                tenantA.getIssuerUrl(),
                "ta-owner-" + shortId(),
                "owner@qtsgroup.vn",
                AdminRole.TENANT_ADMIN,
                tenantA.getId(),
                Instant.now(),
                vn.company.sso.management.security.TestAuthSupport.LOA2_ACR
        );

        assertThatThrownBy(() -> userAdminService.createLocalUser(
                tenantAAdmin,
                new UserAdminService.CreateLocalUserCmd(tenantA.getId(), "MANUAL-001", "manual@qtsgroup.vn", "Manual", "User")
        ))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("HRM_AUTHORITATIVE_MODE");

        IdentityRecordEntity localUser = identityRecordRepository.saveAndFlush(new IdentityRecordEntity(
                UUID.randomUUID(),
                tenantA.getId(),
                "LEGACY-LOCAL-01",
                tenantA.getIssuerUrl(),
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
                tenantAAdmin,
                localUser.getId(),
                new UserAdminService.UpdateUserCmd("changed@qtsgroup.vn", null, null, null, localUser.getVersion())
        ))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("HRM_AUTHORITATIVE_MODE");

        verifyNoInteractions(keycloakAdminGateway);
    }

    @Test
    void multiTenantSiloReconcileAndPerTenantHmacIsolationWorkWithoutCollision() throws Exception {
        // 1. Configure dedicated QSystem Silo HRM for tenantA and tenantB via HTTP API
        var resA = mockMvc.perform(put("/api/v1/admin/hrm/configs/{tenantId}", tenantA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "baseUrl": "http://qsystem-silo-a-api:3001",
                                  "enabled": true,
                                  "reconcileIntervalSeconds": 180
                                }
                                """)
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalAdmin.subject())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.config.baseUrl").value("http://qsystem-silo-a-api:3001"))
                .andExpect(jsonPath("$.config.hmacSecretPath").value(HrmHmacVerifier.tenantHmacSecretPath(tenantA.getSlug())))
                .andExpect(jsonPath("$.oneTimeHmacSecret").isNotEmpty())
                .andReturn();
        String secretA = objectMapper.readTree(resA.getResponse().getContentAsString()).path("oneTimeHmacSecret").asText();

        var resB = mockMvc.perform(put("/api/v1/admin/hrm/configs/{tenantId}", tenantB.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "baseUrl": "http://qsystem-silo-b-api:3001",
                                  "enabled": true,
                                  "reconcileIntervalSeconds": 300
                                }
                                """)
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalAdmin.subject())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.config.baseUrl").value("http://qsystem-silo-b-api:3001"))
                .andExpect(jsonPath("$.oneTimeHmacSecret").isNotEmpty())
                .andReturn();
        String secretB = objectMapper.readTree(resB.getResponse().getContentAsString()).path("oneTimeHmacSecret").asText();
        assertThat(secretA).isNotEqualTo(secretB);

        // Updating without rotateSecret must NOT return oneTimeHmacSecret again
        mockMvc.perform(put("/api/v1/admin/hrm/configs/{tenantId}", tenantA.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "baseUrl": "http://qsystem-silo-a-api:3001",
                                  "enabled": true,
                                  "reconcileIntervalSeconds": 240,
                                  "rotateSecret": false
                                }
                                """)
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalAdmin.subject())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.oneTimeHmacSecret").doesNotExist());

        // 2. Per-tenant HMAC isolation: Tenant A's key MUST NOT sign Tenant B's inbound HRM event
        String crossTenantPayload = """
                {
                  "operationId": "op-cross-1",
                  "tenantSlug": "%s",
                  "employeeCode": "NV-001",
                  "sourceVersion": 1,
                  "eventType": "USER_CREATED",
                  "email": "nv001@company-b.vn",
                  "firstName": "Tran",
                  "lastName": "B"
                }
                """.formatted(tenantB.getSlug());
        String forgedWithKeyA = hmacHex(secretA, crossTenantPayload);

        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(crossTenantPayload)
                        .header("Idempotency-Key", "idem-cross-1")
                        .header("X-HRM-Signature", "sha256=" + forgedWithKeyA)
                        .with(jwt()
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                                .jwt(j -> j.issuer(PLATFORM_ISS).audience(List.of("management-api")).claim("scope", "hrm:sync"))))
                .andExpect(status().isUnauthorized());

        // Valid signature with Tenant B's own key succeeds!
        when(keycloakAdminGateway.createUser(eq(tenantB.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn("kc-sub-b-001");
        String validWithKeyB = hmacHex(secretB, crossTenantPayload);

        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(crossTenantPayload)
                        .header("Idempotency-Key", "idem-valid-b-1")
                        .header("X-HRM-Signature", "sha256=" + validWithKeyB)
                        .with(jwt()
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                                .jwt(j -> j.issuer(PLATFORM_ISS).audience(List.of("management-api")).claim("scope", "hrm:sync"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("PROCESSED"))
                .andExpect(jsonPath("$.subject").value("kc-sub-b-001"));

        // 3. Reconcile BOTH silos with identical employeeCode "NV-001" — zero collision!
        when(keycloakAdminGateway.createUser(eq(tenantA.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn("kc-sub-a-001");

        when(qSystemHrmGateway.fetchEmployees(any(QSystemHrmGateway.QSystemHrmTarget.class)))
                .thenAnswer(inv -> {
                    QSystemHrmGateway.QSystemHrmTarget target = inv.getArgument(0);
                    if (tenantA.getSlug().equals(target.tenantSlug())) {
                        return List.of(new QSystemHrmGateway.QSystemEmployeeRecord(
                                "u-a-1", "NV-001", "nv001@company-a.vn", "Nguyen Van A", "ACTIVE", false, 100L, null, null
                        ));
                    }
                    if (tenantB.getSlug().equals(target.tenantSlug())) {
                        return List.of(new QSystemHrmGateway.QSystemEmployeeRecord(
                                "u-b-1", "NV-001", "nv001@company-b.vn", "Tran Van B", "ACTIVE", false, 200L,
                                tenantB.getIssuerUrl(), "kc-sub-b-001"
                        ));
                    }
                    return List.of();
                });

        mockMvc.perform(post("/api/v1/admin/hrm/sync")
                        .param("tenantId", tenantA.getId().toString())
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalAdmin.subject())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastSyncOutcome").value("SUCCESS"))
                .andExpect(jsonPath("$.lastStats.created").value(1))
                .andExpect(jsonPath("$.lastStats.linked").value(1));

        // Verify both tenants independently hold their own NV-001 with distinct issuers & subjects
        IdentityRecordEntity empA = identityRecordRepository.findByTenantIdAndEmployeeCode(tenantA.getId(), "NV-001").orElseThrow();
        IdentityRecordEntity empB = identityRecordRepository.findByTenantIdAndEmployeeCode(tenantB.getId(), "NV-001").orElseThrow();
        assertThat(empA.getEmail()).isEqualTo("nv001@company-a.vn");
        assertThat(empB.getEmail()).isEqualTo("nv001@company-b.vn");
        assertThat(empA.getIssuer()).isNotEqualTo(empB.getIssuer());
        assertThat(empA.getSubject()).isNotEqualTo(empB.getSubject());

        // Verify callback link used tenantA's isolated target
        ArgumentCaptor<QSystemHrmGateway.QSystemHrmTarget> targetCaptor =
                ArgumentCaptor.forClass(QSystemHrmGateway.QSystemHrmTarget.class);
        verify(qSystemHrmGateway).notifyIdentityLink(targetCaptor.capture(), any());
        assertThat(targetCaptor.getValue().baseUrl()).isEqualTo("http://qsystem-silo-a-api:3001");
        assertThat(targetCaptor.getValue().hmacSecretPath()).isEqualTo(HrmHmacVerifier.tenantHmacSecretPath(tenantA.getSlug()));

        // Verify GET /api/v1/admin/hrm/configs returns both tenant configs
        mockMvc.perform(get("/api/v1/admin/hrm/configs")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalAdmin.subject())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)));
    }

    private TenantEntity createTenant(String slug, String displayName, Instant now) {
        return tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                displayName,
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/" + slug,
                "https://login.sso.local",
                "secret/data/sso/tenants/" + slug,
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String hmacHex(String key, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }
}
