package vn.company.sso.management.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.management.audit.AuditLogRepository;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.LogicalRealmProvisioner;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end cryptographic RS256 Bearer token isolation test suite verifying RFC 9700 §4.10.2 & §2.1:
 * - CRM tokens, HRM tokens, ID tokens, logout tokens, wrong-audience tokens, and unscoped tokens are
 *   rejected at /api/v1/admin/** even when (iss, sub) belongs to an active admin_binding.
 * - Purpose-built admin tokens (aud=sso-management-admin-api, scope=sso:admin) succeed at /api/v1/admin/**
 *   but are rejected at Portal BFF (/api/v1/auth/**, /api/v1/workspace/**) and HRM (/api/v1/hrm/**).
 * - Portal BFF sessions work on both Portal and Admin routes (with CSRF).
 * - Canonical login registrationId resolves tenant UUIDs to exact slug callbacks, and realm templates
 *   contain zero wildcard '*' callbacks.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminTokenIsolationSecurityTest {

    private static HttpServer oidcServer;
    private static RSAKey platformKey;
    private static RSAKey tenantKey;
    private static String platformIssuer;
    private static String tenantIssuer;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AdminPrincipalResolver adminPrincipalResolver;

    @Autowired
    private LogicalRealmProvisioner logicalRealmProvisioner;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private TenantEntity qtsTenant;
    private String globalAdminSub;
    private String tenantAdminSub;

    @BeforeAll
    static void startEmbeddedOidcServer() throws Exception {
        platformKey = new RSAKeyGenerator(2048).keyID("platform-kid-1").keyUse(KeyUse.SIGNATURE).generate();
        tenantKey = new RSAKeyGenerator(2048).keyID("tenant-kid-1").keyUse(KeyUse.SIGNATURE).generate();

        oidcServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = oidcServer.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + port;
        platformIssuer = baseUrl + "/realms/platform";
        tenantIssuer = baseUrl + "/realms/qts-iso";

        registerRealmEndpoints(oidcServer, "platform", platformIssuer, platformKey);
        registerRealmEndpoints(oidcServer, "qts-iso", tenantIssuer, tenantKey);
        oidcServer.start();
    }

    private static void registerRealmEndpoints(HttpServer server, String realm, String issuer, RSAKey key) {
        String discoveryJson = """
                {
                  "issuer": "%s",
                  "jwks_uri": "%s/protocol/openid-connect/certs"
                }
                """.formatted(issuer, issuer);
        String jwksJson = new JWKSet(key.toPublicJWK()).toString();

        server.createContext("/realms/" + realm + "/.well-known/openid-configuration", exchange -> {
            byte[] bytes = discoveryJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/realms/" + realm + "/protocol/openid-connect/certs", exchange -> {
            byte[] bytes = jwksJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }

    @AfterAll
    static void stopEmbeddedOidcServer() {
        if (oidcServer != null) {
            oidcServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void configureDynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("sso.security.platform-issuer", () -> platformIssuer);
        registry.add("sso.security.trusted-issuers[0]", () -> platformIssuer);
    }

    @BeforeEach
    void setUp() {
        reset(keycloakAdminGateway, secretStore);
        jdbcTemplate.execute("DELETE FROM audit_logs");
        jdbcTemplate.execute("DELETE FROM admin_bindings");
        jdbcTemplate.execute("DELETE FROM tenants WHERE slug = 'qts-iso'");

        Instant now = Instant.now();
        qtsTenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                "qts-iso",
                "QTS Isolation Corp",
                IsolationMode.LOGICAL_REALM,
                tenantIssuer,
                "http://127.0.0.1:18080",
                "sso/tenants/qts-iso/clients/admin-portal",
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));

        globalAdminSub = "ga-iso-" + UUID.randomUUID();
        tenantAdminSub = "ta-iso-" + UUID.randomUUID();

        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), platformIssuer, globalAdminSub, "ga-iso@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN, null, true, now
        ));
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), tenantIssuer, tenantAdminSub, "ta-iso@qtsgroup.vn",
                AdminRole.TENANT_ADMIN, qtsTenant.getId(), true, now
        ));
    }

    @Test
    void rejectsCrmHrmIdLogoutAndUnscopedTokensEvenForActiveAdmins() throws Exception {
        // 1. CRM token (aud=demo-crm) for an active TENANT_ADMIN -> REJECTED (401)
        String crmToken = signToken(tenantKey, "JWT", tenantIssuer, tenantAdminSub,
                List.of("demo-crm"), "openid profile email", "Bearer", null, null);
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isUnauthorized());

        // 1b. CRM token even if scope claim somehow contains sso:admin -> STILL REJECTED (wrong aud)
        String crmTokenWithScope = signToken(tenantKey, "JWT", tenantIssuer, tenantAdminSub,
                List.of("demo-crm"), "openid sso:admin", "Bearer", null, null);
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmTokenWithScope))
                .andExpect(status().isUnauthorized());

        // 2. HRM token (aud=management-api, scope=hrm:sync) for an active GLOBAL_ADMIN -> REJECTED (401)
        String hrmToken = signToken(platformKey, "JWT", platformIssuer, globalAdminSub,
                List.of("management-api"), "hrm:sync", "Bearer", null, null);
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + hrmToken))
                .andExpect(status().isUnauthorized());

        // 3a. OIDC ID token (body typ=ID + nonce) even with admin aud & scope -> REJECTED (401)
        String idToken = signToken(platformKey, "JWT", platformIssuer, globalAdminSub,
                List.of("sso-management-admin-api"), "openid sso:admin", "ID", "nonce-123", null);
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + idToken))
                .andExpect(status().isUnauthorized());

        // 3b. OIDC ID token identified only by nonce claim -> REJECTED (401)
        String idTokenNonceOnly = signToken(platformKey, "JWT", platformIssuer, globalAdminSub,
                List.of("sso-management-admin-api"), "openid sso:admin", "Bearer", "nonce-only-456", null);
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + idTokenNonceOnly))
                .andExpect(status().isUnauthorized());

        // 4. Back-channel Logout token (header typ=logout+jwt + events claim) -> REJECTED (401)
        String logoutToken = signToken(platformKey, "logout+jwt", platformIssuer, globalAdminSub,
                List.of("sso-management-admin-api"), "openid sso:admin", "Logout", null,
                Map.of("http://schemas.openid.net/event/backchannel-logout", Map.of()));
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + logoutToken))
                .andExpect(status().isUnauthorized());

        // 5. Token with admin aud but MISSING sso:admin scope -> REJECTED (401)
        String missingScopeToken = signToken(platformKey, "JWT", platformIssuer, globalAdminSub,
                List.of("sso-management-admin-api"), "openid profile email", "Bearer", null, null);
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + missingScopeToken))
                .andExpect(status().isUnauthorized());

        // 6. Token with admin-portal audience instead of sso-management-admin-api -> REJECTED (401)
        String portalClientToken = signToken(platformKey, "JWT", platformIssuer, globalAdminSub,
                List.of("admin-portal"), "openid sso:admin", "Bearer", null, null);
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + portalClientToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void acceptsPurposeBuiltAdminBearerAtAdminApiButIsolatesPortalAndHrmFilterChains() throws Exception {
        // Purpose-built Platform Global Admin token -> 200 OK at /api/v1/admin/me & /api/v1/admin/tenants
        String validGlobalToken = signToken(platformKey, "JWT", platformIssuer, globalAdminSub,
                List.of("sso-management-admin-api"), "openid sso:admin", "Bearer", null, null);
        mockMvc.perform(get("/api/v1/admin/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validGlobalToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("GLOBAL_ADMIN"))
                .andExpect(jsonPath("$.global").value(true));

        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validGlobalToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].slug").value("qts-iso"));

        // Purpose-built Tenant Admin token (tenant issuer) -> 200 OK at /api/v1/admin/me & /api/v1/admin/tenants
        String validTenantToken = signToken(tenantKey, "JWT", tenantIssuer, tenantAdminSub,
                List.of("sso-management-admin-api"), "openid sso:admin", "Bearer", null, null);
        mockMvc.perform(get("/api/v1/admin/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validTenantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("TENANT_ADMIN"))
                .andExpect(jsonPath("$.tenantId").value(qtsTenant.getId().toString()));

        // Isolation check: Admin Bearer token MUST NOT work on Portal BFF session-only routes -> 401
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validGlobalToken))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/auth/security/overview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validGlobalToken))
                .andExpect(status().isUnauthorized());

        // Isolation check: Admin Bearer token MUST NOT work on HRM route -> 401
        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validGlobalToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        // Portal BFF server-side OIDC session continues to work seamlessly on Portal AND Admin routes
        mockMvc.perform(get("/api/v1/auth/me")
                        .with(TestAuthSupport.portalSession(platformIssuer, globalAdminSub, "ga-iso@qtsgroup.vn")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("GLOBAL_ADMIN"));

        mockMvc.perform(get("/api/v1/admin/tenants")
                        .with(TestAuthSupport.portalSession(platformIssuer, globalAdminSub, "ga-iso@qtsgroup.vn")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].slug").value("qts-iso"));

        // Portal BFF session mutating call to Admin API still requires CSRF token
        mockMvc.perform(post("/api/v1/admin/tenants")
                        .with(TestAuthSupport.portalSession(platformIssuer, globalAdminSub, "ga-iso@qtsgroup.vn"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/auth/logout")
                        .with(TestAuthSupport.portalSession(platformIssuer, globalAdminSub, "ga-iso@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("logged_out"));
    }

    @Test
    void adminPrincipalResolverDefenseInDepthRejectsAndAuditsInvalidJwtClaims() {
        Instant now = Instant.now();
        Jwt crmJwt = Jwt.withTokenValue("raw-crm")
                .header("alg", "RS256")
                .issuer(tenantIssuer)
                .subject(tenantAdminSub)
                .audience(List.of("demo-crm"))
                .claim("scope", "openid")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();

        assertThatThrownBy(() -> adminPrincipalResolver.resolve(crmJwt))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("invalid_admin_audience");

        Jwt idJwt = Jwt.withTokenValue("raw-id")
                .header("alg", "RS256")
                .issuer(platformIssuer)
                .subject(globalAdminSub)
                .audience(List.of("sso-management-admin-api"))
                .claim("scope", "openid sso:admin")
                .claim("typ", "ID")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();

        assertThatThrownBy(() -> adminPrincipalResolver.resolve(idJwt))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("id_token_not_allowed");

        Jwt missingScopeJwt = Jwt.withTokenValue("raw-no-scope")
                .header("alg", "RS256")
                .issuer(platformIssuer)
                .subject(globalAdminSub)
                .audience(List.of("sso-management-admin-api"))
                .claim("scope", "openid email")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();

        assertThatThrownBy(() -> adminPrincipalResolver.resolve(missingScopeJwt))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("missing_admin_scope");

        assertThat(auditLogRepository.findAll())
                .filteredOn(a -> "ADMIN_TOKEN".equals(a.getTargetType()) && "DENIED".equals(a.getOutcome()))
                .hasSize(3);
    }

    @Test
    void canonicalLoginRegistrationResolvesTenantUuidToSlugCallbackAndTemplateHasNoWildcards() throws Exception {
        when(secretStore.getSecret("sso/tenants/qts-iso/clients/admin-portal"))
                .thenReturn(Optional.of(Map.of("client_id", "admin-portal", "client_secret", "qts-iso-secret")));

        // Login initiated via tenant UUID MUST emit exact canonical slug callback (no UUID wildcard needed!)
        var uuidRedirect = mockMvc.perform(get("/oauth2/authorization/{uuid}", qtsTenant.getId())
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "admin.sso.local")
                        .header("X-Forwarded-Port", "443"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        String location = uuidRedirect.getResponse().getHeader("Location");
        assertThat(location)
                .startsWith(tenantIssuer + "/protocol/openid-connect/auth")
                .contains("code_challenge_method=S256")
                .contains("redirect_uri=https://admin.sso.local/login/oauth2/code/qts-iso")
                .doesNotContain(qtsTenant.getId().toString());

        // Rendered tenant realm template MUST contain exact callbacks (ZERO '*') and sso:admin audience mapper
        when(keycloakAdminGateway.realmExists("new-corp")).thenReturn(false);
        when(secretStore.getSecret("sso/tenants/new-corp/clients/admin-portal")).thenReturn(Optional.empty());
        TenantEntity newTenant = new TenantEntity(
                UUID.randomUUID(), "new-corp", "New Corp", IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/new-corp", "http://127.0.0.1:18080",
                null, TenantStatus.ACTIVE, false, Instant.now(), Instant.now()
        );
        logicalRealmProvisioner.provision(newTenant, null, null, "op-template-check");

        ArgumentCaptor<String> realmJsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(keycloakAdminGateway).createRealmFromJson(realmJsonCaptor.capture());
        JsonNode root = objectMapper.readTree(realmJsonCaptor.getValue());

        JsonNode adminPortal = root.path("clients").get(0);
        assertThat(adminPortal.path("clientId").asText()).isEqualTo("admin-portal");
        assertThat(adminPortal.path("redirectUris")).hasSize(1);
        assertThat(adminPortal.path("redirectUris").get(0).asText())
                .isEqualTo("https://admin.sso.local/login/oauth2/code/new-corp");
        assertThat(adminPortal.path("redirectUris").toString()).doesNotContain("*");
        assertThat(adminPortal.path("webOrigins").toString()).doesNotContain("*").doesNotContain("+");
        assertThat(adminPortal.path("attributes").path("post.logout.redirect.uris").asText())
                .isEqualTo("https://admin.sso.local/?logged_out=1##https://admin.sso.local/")
                .doesNotContain("*");

        JsonNode adminScope = root.path("clientScopes").get(0);
        assertThat(adminScope.path("name").asText()).isEqualTo("sso:admin");
        JsonNode audMapper = adminScope.path("protocolMappers").get(0);
        assertThat(audMapper.path("protocolMapper").asText()).isEqualTo("oidc-audience-mapper");
        assertThat(audMapper.path("config").path("included.custom.audience").asText())
                .isEqualTo("sso-management-admin-api");
        assertThat(audMapper.path("config").path("access.token.claim").asText()).isEqualTo("true");
        assertThat(audMapper.path("config").path("id.token.claim").asText()).isEqualTo("false");
    }

    private String signToken(
            RSAKey signingKey,
            String headerTyp,
            String issuer,
            String subject,
            List<String> audiences,
            String scope,
            String bodyTyp,
            String nonce,
            Map<String, Object> events
    ) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(subject)
                .audience(audiences)
                .issueTime(Date.from(now.minusSeconds(10)))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .claim("auth_time", now.minusSeconds(20).getEpochSecond());
        if (scope != null) {
            claims.claim("scope", scope);
        }
        if (bodyTyp != null) {
            claims.claim("typ", bodyTyp);
        }
        if (nonce != null) {
            claims.claim("nonce", nonce);
        }
        if (events != null) {
            claims.claim("events", events);
        }

        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(signingKey.getKeyID())
                .type(new JOSEObjectType(headerTyp))
                .build();
        SignedJWT jwt = new SignedJWT(header, claims.build());
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }
}
