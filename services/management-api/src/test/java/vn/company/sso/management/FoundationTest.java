package vn.company.sso.management;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import vn.company.sso.management.audit.AuditLogEntity;
import vn.company.sso.management.audit.AuditLogRepository;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.config.GovernanceStartupGuard;
import vn.company.sso.management.keycloak.KeycloakAdminHttpGateway;
import vn.company.sso.management.secret.SecretRedactor;
import vn.company.sso.management.secret.VaultProperties;
import vn.company.sso.management.secret.VaultSecretStore;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest
@ActiveProfiles("test")
class FoundationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SecretRedactor secretRedactor;

    @Autowired
    private AuditService auditService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void governanceStartupGuardRefusesAutoApproveInProdProfile() {
        GovernanceProperties props = new GovernanceProperties();
        props.setAutoApproveEnabled(true);

        MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.profiles.active", "prod");
        prodEnv.setActiveProfiles("cloud", "prod");

        GovernanceStartupGuard prodGuard = new GovernanceStartupGuard(props, prodEnv);
        assertThatThrownBy(prodGuard::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("auto-approve-enabled")
                .hasMessageContaining("prod");

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        GovernanceStartupGuard devGuard = new GovernanceStartupGuard(props, devEnv);
        assertThatCode(devGuard::afterPropertiesSet).doesNotThrowAnyException();

        GovernanceProperties safeProdProps = new GovernanceProperties();
        safeProdProps.setAutoApproveEnabled(false);
        GovernanceStartupGuard safeProdGuard = new GovernanceStartupGuard(safeProdProps, prodEnv);
        assertThatCode(safeProdGuard::afterPropertiesSet).doesNotThrowAnyException();
    }

    @Test
    void secretRedactorMasksSensitiveFieldsAndPreservesSafeMetadata() throws Exception {
        String rawJson = """
                {
                  "client_id": "demo-erp",
                  "tenant": "cty-a",
                  "client_secret": "super-secret-value",
                  "password": "my-password",
                  "access_token": "eyJhbGciOiJSUzI1NiJ9.payload.sig",
                  "authorization": "Bearer xyz123",
                  "private_key": "-----BEGIN PRIVATE KEY-----",
                  "signingKey": "hmac-key-123",
                  "nested": {
                    "issuer": "https://login.sso.local/realms/cty-a",
                    "refresh_token": "rt-secret",
                    "items": [
                      {"name": "hook", "webhook_secret": "whsec_999", "privateKey": "pk-2"}
                    ]
                  }
                }
                """;

        String redacted = secretRedactor.redactJson(rawJson);
        JsonNode tree = objectMapper.readTree(redacted);

        assertThat(tree.path("client_id").asText()).isEqualTo("demo-erp");
        assertThat(tree.path("tenant").asText()).isEqualTo("cty-a");
        assertThat(tree.path("client_secret").asText()).isEqualTo("[REDACTED]");
        assertThat(tree.path("password").asText()).isEqualTo("[REDACTED]");
        assertThat(tree.path("access_token").asText()).isEqualTo("[REDACTED]");
        assertThat(tree.path("authorization").asText()).isEqualTo("[REDACTED]");
        assertThat(tree.path("private_key").asText()).isEqualTo("[REDACTED]");
        assertThat(tree.path("signingKey").asText()).isEqualTo("[REDACTED]");
        assertThat(tree.path("nested").path("issuer").asText()).isEqualTo("https://login.sso.local/realms/cty-a");
        assertThat(tree.path("nested").path("refresh_token").asText()).isEqualTo("[REDACTED]");
        assertThat(tree.path("nested").path("items").get(0).path("name").asText()).isEqualTo("hook");
        assertThat(tree.path("nested").path("items").get(0).path("webhook_secret").asText()).isEqualTo("[REDACTED]");
        assertThat(tree.path("nested").path("items").get(0).path("privateKey").asText()).isEqualTo("[REDACTED]");

        assertThat(redacted)
                .doesNotContain("super-secret-value")
                .doesNotContain("my-password")
                .doesNotContain("eyJhbGciOiJSUzI1NiJ9")
                .doesNotContain("Bearer xyz123")
                .doesNotContain("BEGIN PRIVATE KEY")
                .doesNotContain("hmac-key-123")
                .doesNotContain("rt-secret")
                .doesNotContain("whsec_999")
                .doesNotContain("pk-2");
    }

    @Test
    void flywayMigratesAllTenManagementTablesAndEnforcesNullTenantUniqueness() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT LOWER(table_name) FROM information_schema.tables WHERE table_schema = 'public'",
                String.class
        );
        Set<String> tableSet = tables.stream().collect(Collectors.toSet());

        assertThat(tableSet).contains(
                "tenants",
                "admin_bindings",
                "applications",
                "app_ip_configs",
                "identity_records",
                "approval_requests",
                "operations",
                "outbox_events",
                "event_deliveries",
                "audit_logs"
        );

        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        Instant now = Instant.now();
        String uniqueSub = "global-admin-" + UUID.randomUUID();

        jdbcTemplate.update(
                "INSERT INTO admin_bindings (id, issuer, subject, email, role, tenant_id, active, created_at) " +
                        "VALUES (?, ?, ?, ?, ?, NULL, TRUE, ?)",
                id1, "https://login.sso.local/realms/platform", uniqueSub, "ga@company.vn", "GLOBAL_ADMIN",
                java.sql.Timestamp.from(now)
        );

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO admin_bindings (id, issuer, subject, email, role, tenant_id, active, created_at) " +
                        "VALUES (?, ?, ?, ?, ?, NULL, TRUE, ?)",
                id2, "https://login.sso.local/realms/platform", uniqueSub, "ga@company.vn", "GLOBAL_ADMIN",
                java.sql.Timestamp.from(now)
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void auditServicePersistsRedactedDetailsWithCorrelationAndOperationIds() {
        UUID tenantId = UUID.randomUUID();
        String corrId = "corr-" + UUID.randomUUID();
        String opId = "op-" + UUID.randomUUID();

        AuditRecordCmd cmd = new AuditRecordCmd(
                corrId,
                opId,
                "https://login.sso.local/realms/platform",
                "global-admin-1",
                tenantId,
                "APP_REGISTER",
                "APPLICATION",
                "demo-erp",
                "SUCCESS",
                """
                {"client_id":"demo-erp","client_secret":"raw-secret-123","nested":{"signing_key":"k-999"}}
                """
        );

        AuditLogEntity saved = auditService.record(cmd);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getCreatedAt()).isNotNull();

        AuditLogEntity reloaded = auditLogRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getCorrelationId()).isEqualTo(corrId);
        assertThat(reloaded.getOperationId()).isEqualTo(opId);
        assertThat(reloaded.getActorIss()).isEqualTo("https://login.sso.local/realms/platform");
        assertThat(reloaded.getActorSub()).isEqualTo("global-admin-1");
        assertThat(reloaded.getTenantId()).isEqualTo(tenantId);
        assertThat(reloaded.getAction()).isEqualTo("APP_REGISTER");
        assertThat(reloaded.getTargetType()).isEqualTo("APPLICATION");
        assertThat(reloaded.getTargetId()).isEqualTo("demo-erp");
        assertThat(reloaded.getOutcome()).isEqualTo("SUCCESS");
        assertThat(reloaded.getDetailsJson())
                .contains("\"client_id\":\"demo-erp\"")
                .contains("[REDACTED]")
                .doesNotContain("raw-secret-123")
                .doesNotContain("k-999");
    }

    @Test
    void vaultSecretStoreReadsWritesAndDeletesUsingKvV2Endpoints() {
        VaultProperties props = new VaultProperties();
        props.setUri("http://vault.local:8200");
        props.setMount("secret");
        props.setToken("test-token-123");

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        VaultSecretStore store = new VaultSecretStore(builder, props);

        server.expect(requestTo("http://vault.local:8200/v1/secret/data/sso/apps/demo-erp"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Vault-Token", "test-token-123"))
                .andExpect(content().json("{\"data\":{\"client_id\":\"demo-erp\",\"client_secret\":\"s3cr3t\"}}"))
                .andRespond(withSuccess("{\"data\":{\"version\":1}}", MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://vault.local:8200/v1/secret/data/sso/apps/demo-erp"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Vault-Token", "test-token-123"))
                .andRespond(withSuccess(
                        "{\"data\":{\"data\":{\"client_id\":\"demo-erp\",\"client_secret\":\"s3cr3t\"},\"metadata\":{\"version\":1}}}",
                        MediaType.APPLICATION_JSON
                ));

        server.expect(requestTo("http://vault.local:8200/v1/secret/data/sso/apps/missing"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Vault-Token", "test-token-123"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        server.expect(requestTo("http://vault.local:8200/v1/secret/data/sso/apps/demo-erp"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("X-Vault-Token", "test-token-123"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        server.expect(requestTo("http://vault.local:8200/v1/secret/metadata/sso/apps/demo-erp"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("X-Vault-Token", "test-token-123"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        server.expect(requestTo("http://vault.local:8200/v1/secret/metadata/sso/apps/missing"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("X-Vault-Token", "test-token-123"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        store.putSecret("sso/apps/demo-erp", Map.of("client_id", "demo-erp", "client_secret", "s3cr3t"));

        Optional<Map<String, String>> fetched = store.getSecret("sso/apps/demo-erp");
        assertThat(fetched).isPresent();
        assertThat(fetched.get()).containsEntry("client_id", "demo-erp")
                .containsEntry("client_secret", "s3cr3t");

        assertThat(store.getSecret("sso/apps/missing")).isEmpty();

        store.deleteSecret("sso/apps/demo-erp");
        store.destroySecret("sso/apps/demo-erp");
        store.destroySecret("sso/apps/missing");

        server.verify();
    }

    @Test
    void schedulingPoolAndExplicitHttpTimeoutsAreConfigured() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties props = yaml.getObject();

        assertThat(props).isNotNull();
        assertThat(props.getProperty("spring.task.scheduling.pool.size")).isEqualTo("4");
        assertThat(KeycloakAdminHttpGateway.CONNECT_TIMEOUT).isEqualTo(Duration.ofSeconds(5));
        assertThat(KeycloakAdminHttpGateway.READ_TIMEOUT).isEqualTo(Duration.ofSeconds(10));
        assertThat(VaultSecretStore.CONNECT_TIMEOUT).isEqualTo(Duration.ofSeconds(5));
        assertThat(VaultSecretStore.READ_TIMEOUT).isEqualTo(Duration.ofSeconds(10));
        assertThat(KeycloakAdminHttpGateway.createTimeoutRequestFactory()).isNotNull();
        assertThat(VaultSecretStore.createTimeoutRequestFactory()).isNotNull();
    }

    @Test
    void vaultSecretStoreAuthenticatesViaAppRoleWhenTokenNotProvided() {
        VaultProperties props = new VaultProperties();
        props.setUri("http://vault.local:8200");
        props.setMount("secret");
        props.setToken("");
        props.setRoleId("role-1");
        props.setSecretId("secret-1");

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        VaultSecretStore store = new VaultSecretStore(builder, props);

        server.expect(requestTo("http://vault.local:8200/v1/auth/approle/login"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"role_id\":\"role-1\",\"secret_id\":\"secret-1\"}"))
                .andRespond(withSuccess(
                        "{\"auth\":{\"client_token\":\"approle-tok-xyz\",\"lease_duration\":3600}}",
                        MediaType.APPLICATION_JSON
                ));

        server.expect(requestTo("http://vault.local:8200/v1/secret/data/sso/hrm/hmac"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Vault-Token", "approle-tok-xyz"))
                .andRespond(withSuccess(
                        "{\"data\":{\"data\":{\"signing_key\":\"k123\"}}}",
                        MediaType.APPLICATION_JSON
                ));

        Optional<Map<String, String>> result = store.getSecret("secret/sso/hrm/hmac");
        assertThat(result).isPresent();
        assertThat(result.get()).containsEntry("signing_key", "k123");

        server.verify();
    }
}
