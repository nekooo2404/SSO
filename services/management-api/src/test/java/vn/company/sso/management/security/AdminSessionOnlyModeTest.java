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
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.secret.SecretStore;

import java.time.Instant;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies the session-only kill-switch mode (sso.security.admin-bearer-enabled=false):
 * - All Bearer tokens (even valid admin-scoped ones) are rejected at /api/v1/admin/**.
 * - Server-side Portal BFF sessions continue working normally with CSRF protection enforced.
 */
@SpringBootTest(properties = "sso.security.admin-bearer-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminSessionOnlyModeTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AdminBindingRepository adminBindingRepository;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private String globalSub;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DELETE FROM admin_bindings");
        globalSub = "ga-sessonly-" + UUID.randomUUID();
        adminBindingRepository.saveAndFlush(new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, globalSub, "ga-sessonly@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN, null, true, Instant.now()
        ));
    }

    @Test
    void disablesBearerCompletelyWhileKeepingPortalSessionOperational() throws Exception {
        // 1. Raw Bearer header is ignored/rejected -> 401
        mockMvc.perform(get("/api/v1/admin/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer any.fake.jwt"))
                .andExpect(status().isUnauthorized());

        // 2. Even an admin-scoped synthetic JWT is denied when admin-bearer-enabled=false -> 403
        mockMvc.perform(get("/api/v1/admin/me")
                        .with(TestAuthSupport.adminJwt(PLATFORM_ISS, globalSub)))
                .andExpect(status().isForbidden());

        // 3. Portal BFF session still succeeds at /api/v1/auth/me and /api/v1/admin/me
        mockMvc.perform(get("/api/v1/auth/me")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, globalSub, "ga-sessonly@qtsgroup.vn")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("GLOBAL_ADMIN"));

        mockMvc.perform(get("/api/v1/admin/me")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, globalSub, "ga-sessonly@qtsgroup.vn")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("GLOBAL_ADMIN"));

        // 4. CSRF cannot be bypassed by attaching a fake Authorization: Bearer header when Bearer is disabled
        mockMvc.perform(post("/api/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer bypass-attempt")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, globalSub, "ga-sessonly@qtsgroup.vn"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/auth/logout")
                        .with(TestAuthSupport.portalSession(PLATFORM_ISS, globalSub, "ga-sessonly@qtsgroup.vn"))
                        .with(TestAuthSupport.cookieCsrf()))
                .andExpect(status().isOk());
    }
}
