package vn.company.sso.management.silo;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.management.coordination.SchedulerLeaseRepository;
import vn.company.sso.management.coordination.SchedulerLeaseService;
import vn.company.sso.management.entitlement.TenantEntitlementRepository;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.QSystemHrmGateway;
import vn.company.sso.management.identity.TenantHrmConfigRepository;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.outbox.OutboxEventRepository;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
class Wave2EnterpriseControlPlaneTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SchedulerLeaseService schedulerLeaseService;

    @Autowired
    private SchedulerLeaseRepository schedulerLeaseRepository;

    @Autowired
    private SiloDeploymentRepository siloDeploymentRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private TenantHrmConfigRepository tenantHrmConfigRepository;

    @Autowired
    private TenantEntitlementRepository tenantEntitlementRepository;

    @Autowired
    private IdentityRecordRepository identityRecordRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    @MockitoBean
    private QSystemHrmGateway qSystemHrmGateway;

    private final Map<String, Map<String, String>> inMemoryVault = new ConcurrentHashMap<>();
    private final AtomicInteger pushCounter = new AtomicInteger(0);

    private TenantEntity tenant;
    private String globalSub;

    @BeforeEach
    void setUp() {
        reset(keycloakAdminGateway, secretStore, qSystemHrmGateway);
        inMemoryVault.clear();
        pushCounter.set(0);

        when(secretStore.getSecret(anyString())).thenAnswer(inv -> Optional.ofNullable(inMemoryVault.get(inv.getArgument(0))));
        doAnswer(inv -> {
            inMemoryVault.put(inv.getArgument(0), Map.copyOf(inv.getArgument(1)));
            return null;
        }).when(secretStore).putSecret(anyString(), anyMap());
        when(qSystemHrmGateway.probeSiloHealth(anyString())).thenReturn(
                new QSystemHrmGateway.SiloHealthProbeResult(true, 18, "wave2-co", "SINGLE_APP_OWNER", "ACTIVE", 4, "OK (18ms)")
        );
        when(qSystemHrmGateway.pushEntitlementSnapshot(any(), anyString(), any())).thenAnswer(inv -> {
            pushCounter.incrementAndGet();
            return true;
        });

        Instant now = Instant.now();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String slug = "wave2-" + suffix;
        tenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                "Wave2 Enterprise " + suffix,
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/" + slug,
                "http://keycloak:8080/realms/" + slug,
                "sso/tenants/" + slug + "/clients/admin-portal",
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));
        globalSub = "global-wave2-" + suffix;
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(),
                PLATFORM_ISS,
                globalSub,
                "global-" + suffix + "@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN,
                null,
                true,
                now
        ));
    }

    @AfterEach
    void tearDown() {
        schedulerLeaseRepository.deleteAll();
        if (tenant != null) {
            siloDeploymentRepository.findByTenantId(tenant.getId()).ifPresent(siloDeploymentRepository::delete);
            tenantEntitlementRepository.findAll().stream()
                    .filter(e -> tenant.getId().equals(e.getTenantId()))
                    .forEach(tenantEntitlementRepository::delete);
            tenantHrmConfigRepository.findByTenantId(tenant.getId()).ifPresent(tenantHrmConfigRepository::delete);
            outboxEventRepository.findByTenantIdOrderByCreatedAtDesc(tenant.getId()).forEach(outboxEventRepository::delete);
            identityRecordRepository.findByTenantIdOrderByCreatedAtDesc(tenant.getId()).forEach(identityRecordRepository::delete);
            tenantRepository.deleteById(tenant.getId());
        }
        adminBindingRepository.findAllByIssuerAndSubjectAndActiveTrue(PLATFORM_ISS, globalSub)
                .forEach(adminBindingRepository::delete);
    }

    @Test
    void distributedSchedulerLeasePreventsMultiReplicaRaceAndRecoversAfterExpiry() {
        String key = "hrm-reconcile:" + tenant.getId();
        Instant t0 = Instant.parse("2026-12-27T05:00:00Z");

        assertThat(schedulerLeaseService.tryAcquire(key, "replica-1", Duration.ofSeconds(60), t0)).isTrue();
        // Contending replica MUST be blocked while lease is active
        assertThat(schedulerLeaseService.tryAcquire(key, "replica-2", Duration.ofSeconds(60), t0.plusSeconds(10))).isFalse();
        // Same owner can renew its own lease
        assertThat(schedulerLeaseService.tryAcquire(key, "replica-1", Duration.ofSeconds(60), t0.plusSeconds(20))).isTrue();
        // After expiry, replica-2 takes over atomically
        assertThat(schedulerLeaseService.tryAcquire(key, "replica-2", Duration.ofSeconds(60), t0.plusSeconds(81))).isTrue();
        // Releasing by non-owner does NOT drop replica-2's lease
        schedulerLeaseService.release(key, "replica-1");
        assertThat(schedulerLeaseService.isHeld(key, t0.plusSeconds(90))).isTrue();
        // Releasing by actual owner frees it immediately
        schedulerLeaseService.release(key, "replica-2");
        assertThat(schedulerLeaseService.isHeld(key, t0.plusSeconds(90))).isFalse();
    }

    @Test
    void siloControlPlaneBootstrapsProbesAndAutoPushesEntitlementChanges() throws Exception {
        // 1. Bootstrap Silo via Global Admin Control Plane
        mockMvc.perform(post("/api/v1/admin/tenants/" + tenant.getId() + "/silo/bootstrap")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "publicDomain", tenant.getSlug() + ".qsystem.vn",
                                "apiBaseUrl", "http://qsystem-" + tenant.getSlug() + "-api:3001",
                                "adminEmail", "director@" + tenant.getSlug() + ".vn"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deployment.tenantSlug").value(tenant.getSlug()))
                .andExpect(jsonPath("$.deployment.status").value("ACTIVE"))
                .andExpect(jsonPath("$.deployment.healthStatus").value("HEALTHY"))
                .andExpect(jsonPath("$.deployment.lastProbeLatencyMs").value(18))
                .andExpect(jsonPath("$.oneTimeHmacSecret").isNotEmpty())
                .andExpect(jsonPath("$.provisionCommand").value(org.hamcrest.Matchers.containsString("provision-silo.sh")));

        // 2. Verify GET /api/v1/admin/silos lists the Silo
        mockMvc.perform(get("/api/v1/admin/silos")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tenantSlug").value(tenant.getSlug()));

        // 3. Updating commercial profile triggers an immediate real-time push to the Silo!
        mockMvc.perform(put("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/commercial")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "seatLimit", 25,
                                "gracePeriodDays", 7,
                                "allowedEmailDomains", List.of(tenant.getSlug() + ".vn")
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commercial.seatLimit").value(25));

        assertThat(pushCounter.get()).isGreaterThanOrEqualTo(1);

        // 4. Explicit Silo push endpoint & health probe endpoint
        mockMvc.perform(post("/api/v1/admin/tenants/" + tenant.getId() + "/silo/push-entitlements")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pushed").value(true));

        mockMvc.perform(post("/api/v1/admin/tenants/" + tenant.getId() + "/silo/probe")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.healthStatus").value("HEALTHY"));

        verify(qSystemHrmGateway, times(2)).probeSiloHealth("http://qsystem-" + tenant.getSlug() + "-api:3001");
    }
}
