package vn.company.sso.management.entitlement;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.TenantHrmConfigEntity;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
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
class TenantEntitlementGovernanceTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private IdentityRecordRepository identityRecordRepository;

    @Autowired
    private TenantEntitlementRepository tenantEntitlementRepository;

    @Autowired
    private TenantAppAdminRepository tenantAppAdminRepository;

    @Autowired
    private UserAppGrantRepository userAppGrantRepository;

    @Autowired
    private TenantHrmConfigRepository tenantHrmConfigRepository;

    @Autowired
    private AccessRequestRepository accessRequestRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private final Map<String, Map<String, String>> inMemoryVault = new ConcurrentHashMap<>();
    private final AtomicInteger kcCounter = new AtomicInteger(1);

    private TenantEntity tenant;
    private String globalSub;

    @BeforeEach
    void setUp() {
        reset(keycloakAdminGateway, secretStore);
        inMemoryVault.clear();
        when(secretStore.getSecret(anyString())).thenAnswer(inv -> Optional.ofNullable(inMemoryVault.get(inv.getArgument(0))));
        doAnswer(inv -> {
            inMemoryVault.put(inv.getArgument(0), Map.copyOf(inv.getArgument(1)));
            return null;
        }).when(secretStore).putSecret(anyString(), anyMap());
        when(keycloakAdminGateway.createUser(anyString(), any()))
                .thenAnswer(inv -> "kc-sub-" + kcCounter.getAndIncrement() + "-" + UUID.randomUUID());

        Instant now = Instant.now();
        String slug = "ent-" + UUID.randomUUID().toString().substring(0, 8);
        tenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                "Cong Ty Test Entitlement",
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/" + slug,
                "http://keycloak:8080/realms/" + slug,
                "sso/tenants/" + slug,
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));

        globalSub = "global-sub-" + UUID.randomUUID();
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(),
                PLATFORM_ISS,
                globalSub,
                "superadmin@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN,
                null,
                true,
                now
        ));
    }

    @AfterEach
    void tearDown() {
        accessRequestRepository.deleteAll();
        userAppGrantRepository.deleteAll();
        tenantAppAdminRepository.deleteAll();
        tenantEntitlementRepository.deleteAll();
        tenantHrmConfigRepository.deleteAll();
    }

    @Test
    void fullAdaptiveLifecycle_singleAppToMultiAppAndCeilingEnforcement() throws Exception {
        // 1. Seeded product catalog is readable
        mockMvc.perform(get("/api/v1/admin/entitlements/catalog")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.productCode=='qsystem')]").exists())
                .andExpect(jsonPath("$[?(@.productCode=='qpos')]").exists());

        // 2. Global Admin provisions 1 Company Owner + 1 initial software (qsystem: qhrm + qtask subset)
        String ownerPayload = objectMapper.writeValueAsString(Map.of(
                "employeeCode", "OWNER-001",
                "email", "owner@company-a.vn",
                "firstName", "Nguyen",
                "lastName", "Chu Doanh Nghiep",
                "initialEntitlements", List.of(Map.of(
                        "productCode", "qsystem",
                        "enabled", true,
                        "enabledModules", List.of("qhrm", "qtask"),
                        "enabledFeatures", List.of("qhrm.directory", "qhrm.attendance", "qtask.tasks")
                ))
        ));

        String ownerRes = mockMvc.perform(post("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/owner")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ownerPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.governanceMode").value("SINGLE_APP_OWNER"))
                .andExpect(jsonPath("$.activeProductCount").value(1))
                .andExpect(jsonPath("$.canDelegateAppAdmins").value(false))
                .andExpect(jsonPath("$.companyOwner.email").value("owner@company-a.vn"))
                .andExpect(jsonPath("$.entitlements[0].productCode").value("qsystem"))
                .andExpect(jsonPath("$.entitlements[0].appAdmins[0].email").value("owner@company-a.vn"))
                .andExpect(jsonPath("$.entitlements[0].appAdmins[0].implicitSingleAppOwner").value(true))
                .andReturn().getResponse().getContentAsString();

        JsonNode ownerOverview = objectMapper.readTree(ownerRes);
        String ownerIss = ownerOverview.path("companyOwner").path("issuer").asText();
        String ownerSub = ownerOverview.path("companyOwner").path("subject").asText();
        String ownerIdentityId = ownerOverview.path("companyOwner").path("identityId").asText();

        // 3. Company Owner uses Core HRM on SSO Portal to add employee NV-002 with qtask.tasks grant
        String emp2Payload = objectMapper.writeValueAsString(Map.of(
                "employeeCode", "NV-002",
                "email", "staff2@company-a.vn",
                "firstName", "Tran",
                "lastName", "Nhan Vien 2",
                "initialGrants", List.of(Map.of(
                        "productCode", "qsystem",
                        "appRole", "EMPLOYEE",
                        "active", true,
                        "grantedModules", List.of("qtask"),
                        "grantedFeatures", List.of("qtask.tasks")
                ))
        ));

        String emp2Res = mockMvc.perform(post("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/employees")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(ownerIss, ownerSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(emp2Payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.employeeCode").value("NV-002"))
                .andExpect(jsonPath("$.grants[0].effectiveFeatures[0]").value("qtask.tasks"))
                .andReturn().getResponse().getContentAsString();
        String emp2Id = objectMapper.readTree(emp2Res).path("identityId").asText();

        // 4. Company Owner CANNOT grant a feature/module outside Global Admin's ceiling (qhrm.payroll or qcrm)
        String overCeilingPayload = objectMapper.writeValueAsString(Map.of(
                "productCode", "qsystem",
                "appRole", "HR",
                "active", true,
                "grantedModules", List.of("qhrm"),
                "grantedFeatures", List.of("qhrm.payroll")
        ));
        mockMvc.perform(put("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/users/" + emp2Id + "/grants")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(ownerIss, ownerSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(overCeilingPayload))
                .andExpect(status().isForbidden());

        // 5. Company Owner CANNOT alter tenant entitlement ceiling directly (Global Admin only)
        String unauthorizedEntitlement = objectMapper.writeValueAsString(Map.of(
                "productCode", "qpos",
                "enabled", true,
                "enabledModules", List.of("pos_sales"),
                "enabledFeatures", List.of("pos_sales.checkout")
        ));
        mockMvc.perform(put("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/products/qpos")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(ownerIss, ownerSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unauthorizedEntitlement))
                .andExpect(status().isForbidden());

        // 6. Global Admin grants 2nd app (qpos) -> auto-switches to MULTI_APP_DELEGATED & preserves owner on qsystem
        mockMvc.perform(put("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/products/qpos")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unauthorizedEntitlement))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.governanceMode").value("MULTI_APP_DELEGATED"))
                .andExpect(jsonPath("$.activeProductCount").value(2))
                .andExpect(jsonPath("$.canDelegateAppAdmins").value(true))
                .andExpect(jsonPath("$.entitlements[?(@.productCode=='qsystem')].appAdmins[0].identityId").value(ownerIdentityId))
                .andExpect(jsonPath("$.entitlements[?(@.productCode=='qsystem')].appAdmins[0].autoInherited").value(true))
                .andExpect(jsonPath("$.entitlements[?(@.productCode=='qpos')].appAdmins.length()").value(0));

        // 7. Company Owner delegates NV-002 as App Admin of qpos and hands over qsystem to NV-002 too
        mockMvc.perform(put("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/products/qpos/admins")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(ownerIss, ownerSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("identityIds", List.of(emp2Id)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entitlements[?(@.productCode=='qpos')].appAdmins[0].identityId").value(emp2Id))
                .andExpect(jsonPath("$.entitlements[?(@.productCode=='qpos')].appAdmins[0].autoInherited").value(false));

        // 8. Global Admin turns off qtask on qsystem -> Global Admin overview only shows Company Owner (never NV-002),
        //    while Company Owner's overview confirms NV-002's effective features dropped qtask.tasks immediately
        String shrinkQsystem = objectMapper.writeValueAsString(Map.of(
                "productCode", "qsystem",
                "enabled", true,
                "enabledModules", List.of("qhrm"),
                "enabledFeatures", List.of("qhrm.directory")
        ));
        mockMvc.perform(put("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/products/qsystem")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(shrinkQsystem))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.employees[?(@.employeeCode=='OWNER-001')]").exists())
                .andExpect(jsonPath("$.employees[?(@.employeeCode=='NV-002')]").doesNotExist());

        mockMvc.perform(get("/api/v1/admin/entitlements/tenants/" + tenant.getId())
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(ownerIss, ownerSub)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.employees[?(@.employeeCode=='NV-002')].grants[?(@.productCode=='qsystem')].effectiveFeatures.length()").value(0));

        // 9. Silo Snapshot endpoint verifies per-tenant Vault HMAC (401 with wrong key, 200 with tenant key)
        String secretPath = "sso/tenants/" + tenant.getSlug() + "/hrm-hmac";
        String tenantHmac = "tenant-silo-hmac-secret-1234567890";
        inMemoryVault.put(secretPath, Map.of("signing_key", tenantHmac));
        tenantHrmConfigRepository.saveAndFlush(new TenantHrmConfigEntity(
                UUID.randomUUID(),
                tenant.getId(),
                "QSYSTEM",
                "http://qsystem-" + tenant.getSlug() + "-api:3001",
                tenant.getSlug(),
                secretPath,
                true,
                300,
                Instant.now(),
                Instant.now()
        ));

        String snapBody = objectMapper.writeValueAsString(Map.of(
                "tenantSlug", tenant.getSlug(),
                "productCode", "qsystem"
        ));
        mockMvc.perform(post("/api/v1/hrm/entitlements/snapshot")
                        .with(jwt()
                                .jwt(j -> j.issuer(PLATFORM_ISS).audience(List.of("management-api")).claim("scope", "hrm:sync"))
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync")))
                        .header("Idempotency-Key", "snap-bad-1")
                        .header("X-HRM-Signature", hmacSha256(snapBody, "wrong-other-tenant-secret"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(snapBody))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/hrm/entitlements/snapshot")
                        .with(jwt()
                                .jwt(j -> j.issuer(PLATFORM_ISS).audience(List.of("management-api")).claim("scope", "hrm:sync"))
                                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync")))
                        .header("Idempotency-Key", "snap-ok-1")
                        .header("X-HRM-Signature", hmacSha256(snapBody, tenantHmac))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(snapBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.governanceMode").value("MULTI_APP_DELEGATED"))
                .andExpect(jsonPath("$.productEnabled").value(true))
                .andExpect(jsonPath("$.enabledModules[0]").value("qhrm"))
                .andExpect(jsonPath("$.enabledFeatures[0]").value("qhrm.directory"))
                .andExpect(jsonPath("$.effectiveAppAdmins[0].identityId").value(ownerIdentityId));

        // 10. Global Admin disables qpos -> automatically reverts to SINGLE_APP_OWNER!
        String disableQpos = objectMapper.writeValueAsString(Map.of(
                "productCode", "qpos",
                "enabled", false,
                "enabledModules", List.of(),
                "enabledFeatures", List.of()
        ));
        mockMvc.perform(put("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/products/qpos")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(disableQpos))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.governanceMode").value("SINGLE_APP_OWNER"))
                .andExpect(jsonPath("$.activeProductCount").value(1))
                .andExpect(jsonPath("$.canDelegateAppAdmins").value(false));

        assertThat(outboxEventRepository.findByTenantIdOrderByCreatedAtDesc(tenant.getId()))
                .anyMatch(e -> "TENANT_ENTITLEMENT_UPDATED".equals(e.getEventType()))
                .anyMatch(e -> "APP_ADMIN_UPDATED".equals(e.getEventType()))
                .anyMatch(e -> "USER_ACCESS_UPDATED".equals(e.getEventType()));
    }

    @Test
    void wave1CommercialGuardrails_emailDiscovery_accessRequests_andEndUserSessionContext() throws Exception {
        // 1. Global Admin sets commercial profile: seatLimit=2, allowedEmailDomains=['corp-x.vn'], expiresAt in grace period
        String commercialBody = objectMapper.writeValueAsString(Map.of(
                "seatLimit", 2,
                "expiresAt", Instant.now().minusSeconds(3600).toString(),
                "gracePeriodDays", 7,
                "allowedEmailDomains", List.of("corp-x.vn"),
                "logoUrl", "https://corp-x.vn/logo.png",
                "primaryColor", "#0f766e"
        ));
        mockMvc.perform(put("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/commercial")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(commercialBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commercial.commercialStatus").value("GRACE_PERIOD"))
                .andExpect(jsonPath("$.commercial.seatLimit").value(2))
                .andExpect(jsonPath("$.commercial.allowedEmailDomains[0]").value("corp-x.vn"))
                .andExpect(jsonPath("$.commercial.logoUrl").value("https://corp-x.vn/logo.png"));

        // 2. Email Domain Discovery routes corporate email cleanly and hides public domains
        mockMvc.perform(post("/api/v1/auth/discover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", "alice@corp-x.vn"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(true))
                .andExpect(jsonPath("$.tenantSlug").value(tenant.getSlug()))
                .andExpect(jsonPath("$.logoUrl").value("https://corp-x.vn/logo.png"));

        mockMvc.perform(post("/api/v1/auth/discover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", "alice@gmail.com"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(false));

        // 3. Provision Company Owner (seat 1/2) with qsystem (qhrm + qtask)
        String ownerRes = mockMvc.perform(post("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/owner")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "employeeCode", "OWN-1",
                                "email", "owner@corp-x.vn",
                                "firstName", "Boss",
                                "lastName", "CorpX",
                                "initialEntitlements", List.of(Map.of(
                                        "productCode", "qsystem",
                                        "enabled", true,
                                        "enabledModules", List.of("qhrm", "qtask"),
                                        "enabledFeatures", List.of("qhrm.directory", "qtask.tasks")
                                ))
                        ))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode ownerNode = objectMapper.readTree(ownerRes).path("companyOwner");
        String ownerIss = ownerNode.path("issuer").asText();
        String ownerSub = ownerNode.path("subject").asText();

        // 4. Reject disallowed email domain (403)
        mockMvc.perform(post("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/employees")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(ownerIss, ownerSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "employeeCode", "EMP-BAD",
                                "email", "outsider@gmail.com",
                                "firstName", "Out",
                                "lastName", "Sider"
                        ))))
                .andExpect(status().isForbidden());

        // 5. Add employee 2 (seat 2/2 succeeds)
        String emp2Res = mockMvc.perform(post("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/employees")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(ownerIss, ownerSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "employeeCode", "EMP-2",
                                "email", "emp2@corp-x.vn",
                                "firstName", "Staff",
                                "lastName", "Two"
                        ))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode emp2Node = objectMapper.readTree(emp2Res);
        String emp2Iss = emp2Node.path("issuer").asText();
        String emp2Sub = emp2Node.path("subject").asText();

        // 6. Add employee 3 exceeds seatLimit=2 -> 403 SEAT_LIMIT_REACHED
        mockMvc.perform(post("/api/v1/admin/entitlements/tenants/" + tenant.getId() + "/employees")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(ownerIss, ownerSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "employeeCode", "EMP-3",
                                "email", "emp3@corp-x.vn",
                                "firstName", "Staff",
                                "lastName", "Three"
                        ))))
                .andExpect(status().isForbidden());

        // 7. Regular employee (no admin_bindings) can call GET /api/v1/auth/me -> SessionContext persona=EMPLOYEE!
        mockMvc.perform(get("/api/v1/auth/me")
                        .with(vn.company.sso.management.security.TestAuthSupport.portalSession(emp2Iss, emp2Sub, "emp2@corp-x.vn")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.persona").value("EMPLOYEE"))
                .andExpect(jsonPath("$.tenantSlug").value(tenant.getSlug()))
                .andExpect(jsonPath("$.accountConsoleUrl").isNotEmpty());

        // 8. Employee submits Guided Access Request for qtask.tasks (already bought by company) -> routed to Owner
        String reqRes = mockMvc.perform(post("/api/v1/workspace/access-requests")
                        .with(vn.company.sso.management.security.TestAuthSupport.portalSession(emp2Iss, emp2Sub, "emp2@corp-x.vn"))
                        .with(vn.company.sso.management.security.TestAuthSupport.cookieCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "productCode", "qsystem",
                                "moduleCode", "qtask",
                                "featureCode", "qtask.tasks",
                                "reason", "Need task board for sprint"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.requestScope").value("USER_FEATURE_ACCESS"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        String reqId = objectMapper.readTree(reqRes).path("id").asText();

        // 9. Company Owner approves in 1 click -> employee immediately receives qtask.tasks in SessionContext!
        mockMvc.perform(post("/api/v1/admin/entitlements/access-requests/" + reqId + "/decide")
                        .with(vn.company.sso.management.security.TestAuthSupport.adminJwt(ownerIss, ownerSub))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("approve", true, "decisionNote", "Approved"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        mockMvc.perform(get("/api/v1/auth/me")
                        .with(vn.company.sso.management.security.TestAuthSupport.portalSession(emp2Iss, emp2Sub, "emp2@corp-x.vn")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entitledApps[0].productCode").value("qsystem"))
                .andExpect(jsonPath("$.entitledApps[0].effectiveFeatures").value(org.hamcrest.Matchers.hasItem("qtask.tasks")));
    }

    private String hmacSha256(String body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        return "sha256=" + HexFormat.of().formatHex(digest);
    }
}
