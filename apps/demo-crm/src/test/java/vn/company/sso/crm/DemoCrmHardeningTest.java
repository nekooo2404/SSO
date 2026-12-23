package vn.company.sso.crm;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageListener;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpoint;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.crm.domain.CrmGrantRepository;
import vn.company.sso.crm.domain.CrmGrantRequestRepository;
import vn.company.sso.crm.domain.CrmLocalUserEntity;
import vn.company.sso.crm.domain.CrmLocalUserRepository;
import vn.company.sso.crm.domain.CrmProcessedEventRepository;
import vn.company.sso.crm.domain.CrmRevokedSessionRepository;
import vn.company.sso.crm.service.CrmOfflineSimulator;
import vn.company.sso.crm.service.CrmRabbitLifecycleListener;
import vn.company.sso.sdk.authz.LocalAuthorizationService;
import vn.company.sso.sdk.jwt.JwksProvider;
import vn.company.sso.sdk.lifecycle.BackchannelLogoutVerifier;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = {DemoCrmApplication.class, DemoCrmHardeningTest.TestHardeningConfig.class})
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:demo_crm_hardening_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "management.health.rabbit.enabled=false",
        "crm.sso.trusted-issuers=https://login.sso.local/realms/cty-b",
        "crm.sso.expected-audience=demo-crm",
        "crm.sso.tenant-slug=cty-b",
        "crm.sso.application-id=11111111-1111-1111-1111-111111111111",
        "crm.sso.consumer-app-code=demo-crm",
        "crm.sso.ack-queue=sso.ack.queue"
})
class DemoCrmHardeningTest {

    private static final String ISSUER = "https://login.sso.local/realms/cty-b";
    private static final String EXPECTED_AUD = "demo-crm";
    private static final UUID APP_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String ADMIN_SUB = "crm-admin-hardening";
    private static final String USER_SUB = "crm-user-hardening";

    @TestConfiguration
    static class TestHardeningConfig {

        @Bean
        RSAKey testSigningKey() throws Exception {
            return new RSAKeyGenerator(2048)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .keyID("crm-hardening-kid-1")
                    .generate();
        }

        @Bean
        @Primary
        JwksProvider testJwksProvider(RSAKey testSigningKey) {
            JWKSet publicSet = new JWKSet(testSigningKey.toPublicJWK());
            return issuer -> publicSet;
        }

        @Bean("rabbitListenerContainerFactory")
        @Primary
        RabbitListenerContainerFactory<MessageListenerContainer> testRabbitListenerContainerFactory() {
            return new RabbitListenerContainerFactory<>() {
                @Override
                public MessageListenerContainer createListenerContainer(RabbitListenerEndpoint endpoint) {
                    return new StubContainer();
                }

                @Override
                public MessageListenerContainer createListenerContainer() {
                    return new StubContainer();
                }
            };
        }
    }

    static final class StubContainer implements MessageListenerContainer {
        private final AtomicBoolean running = new AtomicBoolean(true);

        @Override
        public void start() {
            running.set(true);
        }

        @Override
        public void stop() {
            running.set(false);
        }

        @Override
        public boolean isRunning() {
            return running.get();
        }

        @Override
        public void setupMessageListener(MessageListener messageListener) {
        }

        @Override
        public Object getMessageListener() {
            return null;
        }

        @Override
        public void setQueueNames(String... queueNames) {
        }

        @Override
        public void setAutoStartup(boolean autoStartup) {
        }

        @Override
        public void setListenerId(String id) {
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RSAKey testSigningKey;

    @Autowired
    private CrmLocalUserRepository localUserRepository;

    @Autowired
    private CrmGrantRepository grantRepository;

    @Autowired
    private CrmGrantRequestRepository grantRequestRepository;

    @Autowired
    private CrmProcessedEventRepository processedEventRepository;

    @Autowired
    private CrmRevokedSessionRepository revokedSessionRepository;

    @Autowired
    private LocalAuthorizationService authorizationService;

    @Autowired
    private CrmRabbitLifecycleListener rabbitLifecycleListener;

    @Autowired
    private CrmOfflineSimulator offlineSimulator;

    @MockitoBean
    private RabbitTemplate rabbitTemplate;

    @BeforeEach
    void cleanState() {
        offlineSimulator.setOffline(false);
        grantRepository.deleteAll();
        grantRequestRepository.deleteAll();
        revokedSessionRepository.deleteAll();
        processedEventRepository.deleteAll();
        localUserRepository.deleteAll();
        authorizationService.invalidateTenant("cty-b");
        reset(rabbitTemplate);
    }

    @Test
    void appDetachedCannotBeReversedByTenantEnabled() throws Exception {
        seedCrmAdmin(ADMIN_SUB);
        String adminToken = signAccessToken(ADMIN_SUB, "sid-admin-det", Instant.now().minusSeconds(5), Instant.now().plusSeconds(300));
        String userToken = signAccessToken(USER_SUB, "sid-user-det", Instant.now().minusSeconds(5), Instant.now().plusSeconds(300));

        // Grant user customer.read so /api/customers initially succeeds
        mockMvc.perform(post("/api/grants/direct")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "issuer", ISSUER,
                                "subject", USER_SUB,
                                "permission", "customer.read",
                                "validFrom", Instant.now().minusSeconds(60).toString(),
                                "validUntil", Instant.now().plusSeconds(3600).toString()
                        ))))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk());

        // 1. APP_DETACHED targeting demo-crm sets appDetached=true + sessionsRevokedBefore=now
        Message detachMsg = buildLifecycleMessage(
                "evt-detach-hard-1",
                "APP_DETACHED",
                "demo-crm",
                1L,
                "{\"applicationId\":\"" + APP_ID + "\",\"clientId\":\"demo-crm\",\"tenantSlug\":\"cty-b\"}"
        );
        rabbitLifecycleListener.onLifecycleEvent(detachMsg);

        CrmLocalUserEntity detachedUser = localUserRepository.findByIssuerAndSubject(ISSUER, USER_SUB).orElseThrow();
        assertThat(detachedUser.isAppDetached()).isTrue();
        assertThat(detachedUser.getSessionsRevokedBefore()).isNotNull();

        // /api/customers, /api/me, and /api/grants/request MUST all deny with 403
        String freshAfterDetach = signAccessToken(USER_SUB, "sid-user-after-detach", Instant.now().plusSeconds(5), Instant.now().plusSeconds(300));
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + freshAfterDetach))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/me")
                        .header("Authorization", "Bearer " + freshAfterDetach))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/grants/request")
                        .header("Authorization", "Bearer " + freshAfterDetach)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permission", "customer.read",
                                "validUntil", Instant.now().plusSeconds(3600).toString(),
                                "reason", "Attempt after detach"
                        ))))
                .andExpect(status().isForbidden());

        // 2. Subsequent TENANT_ENABLED restores tenantActive=true ONLY and MUST NEVER clear appDetached
        Message tenantEnabledMsg = buildLifecycleMessage(
                "evt-tenant-enabled-hard-2",
                "TENANT_ENABLED",
                null,
                2L,
                "{\"tenantSlug\":\"cty-b\"}"
        );
        rabbitLifecycleListener.onLifecycleEvent(tenantEnabledMsg);

        CrmLocalUserEntity afterTenantEnable = localUserRepository.findByIssuerAndSubject(ISSUER, USER_SUB).orElseThrow();
        assertThat(afterTenantEnable.isTenantActive()).isTrue();
        assertThat(afterTenantEnable.isAppDetached()).isTrue();

        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + freshAfterDetach))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/me")
                        .header("Authorization", "Bearer " + freshAfterDetach))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/grants/request")
                        .header("Authorization", "Bearer " + freshAfterDetach)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permission", "customer.read",
                                "validUntil", Instant.now().plusSeconds(3600).toString(),
                                "reason", "Attempt after tenant re-enable"
                        ))))
                .andExpect(status().isForbidden());
    }

    @Test
    void directGrantRejectsNegativeMaxAmountInvalidDatesAndSelfAdminLockout() throws Exception {
        seedCrmAdmin(ADMIN_SUB);
        String adminToken = signAccessToken(ADMIN_SUB, "sid-admin-val", Instant.now().minusSeconds(5), Instant.now().plusSeconds(300));

        // 1. Negative maxAmount -> 400 Bad Request
        mockMvc.perform(post("/api/grants/direct")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "issuer", ISSUER,
                                "subject", USER_SUB,
                                "permission", "customer.approve",
                                "branch", "B01",
                                "maxAmount", -100,
                                "validFrom", Instant.now().minusSeconds(60).toString(),
                                "validUntil", Instant.now().plusSeconds(3600).toString()
                        ))))
                .andExpect(status().isBadRequest());

        // 2. validUntil <= validFrom -> 400 Bad Request
        Instant t1 = Instant.now().plusSeconds(3600);
        mockMvc.perform(post("/api/grants/direct")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "issuer", ISSUER,
                                "subject", USER_SUB,
                                "permission", "customer.read",
                                "validFrom", t1.toString(),
                                "validUntil", t1.minusSeconds(10).toString()
                        ))))
                .andExpect(status().isBadRequest());

        // Equal validFrom == validUntil -> 400 Bad Request
        mockMvc.perform(post("/api/grants/direct")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "issuer", ISSUER,
                                "subject", USER_SUB,
                                "permission", "customer.read",
                                "validFrom", t1.toString(),
                                "validUntil", t1.toString()
                        ))))
                .andExpect(status().isBadRequest());

        // 3. Admin setting crmAdmin=false on their own (issuer, subject) -> 409 Conflict
        Map<String, Object> selfLockoutPayload = new LinkedHashMap<>();
        selfLockoutPayload.put("issuer", ISSUER);
        selfLockoutPayload.put("subject", ADMIN_SUB);
        selfLockoutPayload.put("isCrmAdmin", false);

        mockMvc.perform(post("/api/grants/direct")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(selfLockoutPayload)))
                .andExpect(status().isConflict());

        // Confirm admin privilege was NOT removed
        CrmLocalUserEntity admin = localUserRepository.findByIssuerAndSubject(ISSUER, ADMIN_SUB).orElseThrow();
        assertThat(admin.isCrmAdmin()).isTrue();
    }

    @Test
    void backchannelLogoutResponseSetsCacheControlNoStore() throws Exception {
        String logoutToken = signBackchannelLogoutToken(USER_SUB, "sid-bcl-cc-1", "jti-bcl-cc-1", Instant.now());

        // 200 OK response sets Cache-Control: no-store
        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", logoutToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));

        // 400 replay error response also sets Cache-Control: no-store
        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", logoutToken))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));

        // 503 offline response also sets Cache-Control: no-store
        offlineSimulator.setOffline(true);
        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", logoutToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));
    }

    @Test
    void prometheusEndpointReturns200AndExposesJwtAndBclCustomMetrics() throws Exception {
        // Trigger JWT rejection with unknown kid -> sso_jwt_rejected_total{reason="UNKNOWN_KID"}
        JWTClaimsSet bogusClaims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(USER_SUB)
                .audience(List.of(EXPECTED_AUD))
                .issueTime(Date.from(Instant.now()))
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .jwtID(UUID.randomUUID().toString())
                .claim("sid", "sid-unknown-kid")
                .claim("typ", "Bearer")
                .build();
        JWSHeader unknownKidHeader = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID("nonexistent-kid-prom-test")
                .type(JOSEObjectType.JWT)
                .build();
        SignedJWT unknownKidJwt = new SignedJWT(unknownKidHeader, bogusClaims);
        unknownKidJwt.sign(new RSASSASigner(testSigningKey));

        mockMvc.perform(get("/api/me")
                        .header("Authorization", "Bearer " + unknownKidJwt.serialize()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNKNOWN_KID"));

        // Trigger valid and rejected BCL -> sso_bcl_received_total{outcome="accepted"|"rejected"}
        String validBcl = signBackchannelLogoutToken(USER_SUB, "sid-bcl-prom", "jti-bcl-prom-1", Instant.now());
        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", validBcl))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", "not-a-valid-jwt"))
                .andExpect(status().isBadRequest());

        String prometheusBody = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(prometheusBody)
                .contains("sso_jwt_rejected_total")
                .contains("reason=\"UNKNOWN_KID\"")
                .contains("sso_bcl_received_total")
                .contains("outcome=\"accepted\"")
                .contains("outcome=\"rejected\"");
    }

    private void seedCrmAdmin(String subject) {
        Instant now = Instant.now();
        CrmLocalUserEntity admin = new CrmLocalUserEntity(
                UUID.randomUUID(),
                ISSUER,
                subject,
                "cty-b",
                subject + "@cty-b.local",
                "CRM Admin",
                true,
                true,
                true,
                0L,
                0L,
                null,
                now,
                now
        );
        localUserRepository.saveAndFlush(admin);
    }

    private String signAccessToken(String subject, String sid, Instant issuedAt, Instant expiresAt) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(subject)
                .audience(List.of(EXPECTED_AUD))
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt))
                .jwtID(UUID.randomUUID().toString())
                .claim("sid", sid)
                .claim("typ", "Bearer")
                .build();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(testSigningKey.getKeyID())
                .type(JOSEObjectType.JWT)
                .build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(testSigningKey));
        return jwt.serialize();
    }

    private String signBackchannelLogoutToken(String subject, String sid, String jti, Instant iat) throws Exception {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(subject)
                .audience(EXPECTED_AUD)
                .issueTime(Date.from(iat))
                .expirationTime(Date.from(iat.plusSeconds(120)))
                .jwtID(jti)
                .claim("events", Map.of(BackchannelLogoutVerifier.BACKCHANNEL_LOGOUT_EVENT, Map.of()));
        if (sid != null) {
            builder.claim("sid", sid);
        }
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(testSigningKey.getKeyID())
                .type(new JOSEObjectType("logout+jwt"))
                .build();
        SignedJWT jwt = new SignedJWT(header, builder.build());
        jwt.sign(new RSASSASigner(testSigningKey));
        return jwt.serialize();
    }

    private Message buildLifecycleMessage(
            String eventId,
            String eventType,
            String subject,
            long eventVersion,
            String payloadJson
    ) {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setMessageId(eventId);
        props.setHeader("eventId", eventId);
        props.setHeader("tenantId", UUID.randomUUID().toString());
        props.setHeader("tenantSlug", "cty-b");
        props.setHeader("issuer", ISSUER);
        if (subject != null) {
            props.setHeader("subject", subject);
        }
        props.setHeader("eventType", eventType);
        props.setHeader("eventVersion", eventVersion);
        return new Message(payloadJson.getBytes(StandardCharsets.UTF_8), props);
    }
}
