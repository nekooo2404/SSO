package vn.company.sso.crm;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageListener;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpoint;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.company.sso.crm.domain.CrmGrantEntity;
import vn.company.sso.crm.domain.CrmGrantRepository;
import vn.company.sso.crm.domain.CrmGrantRequestRepository;
import vn.company.sso.crm.domain.CrmLocalUserEntity;
import vn.company.sso.crm.domain.CrmLocalUserRepository;
import vn.company.sso.crm.domain.CrmProcessedEventRepository;
import vn.company.sso.crm.domain.CrmRevokedSessionRepository;
import vn.company.sso.crm.service.CrmGrantStoreAdapter;
import vn.company.sso.crm.service.CrmOfflineSimulator;
import vn.company.sso.crm.service.CrmRabbitLifecycleListener;
import vn.company.sso.crm.service.CrmSessionRevocationService;
import vn.company.sso.sdk.authz.GrantDecision;
import vn.company.sso.sdk.authz.GrantStoreUnavailableException;
import vn.company.sso.sdk.authz.LocalAuthorizationService;
import vn.company.sso.sdk.jwt.JwksProvider;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;
import vn.company.sso.sdk.lifecycle.BackchannelLogoutVerifier;
import vn.company.sso.sdk.lifecycle.DeliveryAckPayload;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = {DemoCrmApplication.class, DemoCrmIntegrationTest.TestJwksConfig.class})
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:demo_crm_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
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
class DemoCrmIntegrationTest {

    private static final String ISSUER = "https://login.sso.local/realms/cty-b";
    private static final String EXPECTED_AUD = "demo-crm";
    private static final UUID APP_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String ADMIN_SUB = "crm-admin-sub";
    private static final String USER_SUB = "crm-user-sub";

    @TestConfiguration
    static class TestJwksConfig {

        @Bean
        RSAKey testSigningKey() throws Exception {
            return new RSAKeyGenerator(2048)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .keyID("crm-test-kid-1")
                    .generate();
        }

        @Bean
        @Primary
        JwksProvider testJwksProvider(RSAKey testSigningKey) {
            JWKSet publicSet = new JWKSet(testSigningKey.toPublicJWK());
            return issuer -> publicSet;
        }

        /**
         * In-memory MessageListenerContainer stub so tests verify RabbitListenerEndpointRegistry
         * start/stop transitions without opening a live socket to 127.0.0.1:5672.
         */
        @Bean("rabbitListenerContainerFactory")
        @Primary
        RabbitListenerContainerFactory<MessageListenerContainer> testRabbitListenerContainerFactory() {
            return new RabbitListenerContainerFactory<>() {
                @Override
                public MessageListenerContainer createListenerContainer(RabbitListenerEndpoint endpoint) {
                    return new StubMessageListenerContainer();
                }

                @Override
                public MessageListenerContainer createListenerContainer() {
                    return new StubMessageListenerContainer();
                }
            };
        }
    }

    static final class StubMessageListenerContainer implements MessageListenerContainer {
        private final AtomicBoolean running = new AtomicBoolean(true);
        private MessageListener messageListener;
        private String listenerId;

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
            this.messageListener = messageListener;
        }

        @Override
        public Object getMessageListener() {
            return messageListener;
        }

        @Override
        public void setQueueNames(String... queueNames) {
        }

        @Override
        public void setAutoStartup(boolean autoStartup) {
        }

        @Override
        public void setListenerId(String id) {
            this.listenerId = id;
        }

        public String getListenerId() {
            return listenerId;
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

    @MockitoSpyBean
    private LocalAuthorizationService authorizationService;

    @MockitoSpyBean
    private CrmSessionRevocationService sessionRevocationService;

    @MockitoSpyBean
    private CrmGrantStoreAdapter grantStoreAdapter;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CrmRabbitLifecycleListener rabbitLifecycleListener;

    @Autowired
    private CrmOfflineSimulator offlineSimulator;

    @Autowired
    @Qualifier("crmLifecycleQueue")
    private Queue crmLifecycleQueue;

    @Autowired
    @Qualifier("crmLifecycleExchange")
    private TopicExchange crmLifecycleExchange;

    @Autowired
    private Binding crmLifecycleBinding;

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
    void authenticationRejectsMissingInvalidWrongAudAndIdTokenAndJitUserHasZeroDefaultGrants() throws Exception {
        // Actuator health endpoint is accessible without Bearer token
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        // Missing Bearer -> 401
        mockMvc.perform(get("/api/customers"))
                .andExpect(status().isUnauthorized());

        // Malformed Bearer -> 401
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());

        // Valid JWT minted for another app (wrong aud) -> 401
        String wrongAudToken = signAccessToken(USER_SUB, "sid-wrong-aud", List.of("qsystem-api"), Instant.now().plusSeconds(300), null, null);
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + wrongAudToken))
                .andExpect(status().isUnauthorized());

        // ID Token (typ=ID and nonce) -> 401
        String idToken = signAccessToken(USER_SUB, "sid-id-tok", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "ID", "oidc-nonce-1");
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + idToken))
                .andExpect(status().isUnauthorized());

        // Valid JWT for brand-new user -> /api/me JIT-creates local user with ZERO grants
        String validToken = signAccessToken(USER_SUB, "sid-new-user", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);
        mockMvc.perform(get("/api/me")
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issuer").value(ISSUER))
                .andExpect(jsonPath("$.subject").value(USER_SUB))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.grants").isEmpty());

        // Zero default permissions -> /api/customers MUST return 403 directing user to request grant
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.requestGrantEndpoint").value("/api/grants/request"));
    }

    @Test
    void abacBranchAndMaxAmountGrantsEnforceScopeOnCustomerApprove() throws Exception {
        seedCrmAdmin(ADMIN_SUB);
        String adminToken = signAccessToken(ADMIN_SUB, "sid-admin-1", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);
        String userToken = signAccessToken(USER_SUB, "sid-user-abac", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);

        // User requests customer.read via self-service workflow and admin approves it
        MvcResult reqResult = mockMvc.perform(post("/api/grants/request")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permission", "customer.read",
                                "validUntil", Instant.now().plusSeconds(3600).toString(),
                                "reason", "Need CRM customer list"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();

        String requestId = objectMapper.readTree(reqResult.getResponse().getContentAsString()).get("id").asText();

        // Non-admin user cannot approve grant requests -> 403
        mockMvc.perform(post("/api/grants/{requestId}/approve", requestId)
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/grants/{requestId}/approve", requestId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.permission").value("customer.read"));

        // Direct grant for customer.approve scoped to branch B01 and maxAmount 50_000_000
        mockMvc.perform(post("/api/grants/direct")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "issuer", ISSUER,
                                "subject", USER_SUB,
                                "permission", "customer.approve",
                                "branch", "B01",
                                "maxAmount", 50_000_000,
                                "validFrom", Instant.now().minusSeconds(60).toString(),
                                "validUntil", Instant.now().plusSeconds(3600).toString()
                        ))))
                .andExpect(status().isCreated());

        // GET /api/customers now succeeds (200) and returns seeded customers
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));

        // CUST-B01-20M (branch B01, amount 20M <= 50M) -> 200
        mockMvc.perform(post("/api/customers/CUST-B01-20M/approve")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("CUST-B01-20M"))
                .andExpect(jsonPath("$.status").value("APPROVED"));

        // CUST-B02-10M (wrong branch B02) -> 403
        mockMvc.perform(post("/api/customers/CUST-B02-10M/approve")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());

        // CUST-B01-60M (amount 60M > maxAmount 50M) -> 403
        mockMvc.perform(post("/api/customers/CUST-B01-60M/approve")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void expiredExtendedAndRevokedGrantsEnforceImmediateEffectAndRejectExtendingRevokedGrantWith409() throws Exception {
        seedCrmAdmin(ADMIN_SUB);
        String adminToken = signAccessToken(ADMIN_SUB, "sid-admin-ttl", List.of(EXPECTED_AUD), Instant.now().plusSeconds(600), "Bearer", null);
        String sameUserToken = signAccessToken(USER_SUB, "sid-user-ttl", List.of(EXPECTED_AUD), Instant.now().plusSeconds(600), "Bearer", null);

        // Create already-expired grant (validUntil = now - 1m)
        MvcResult createResult = mockMvc.perform(post("/api/grants/direct")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "issuer", ISSUER,
                                "subject", USER_SUB,
                                "permission", "customer.read",
                                "validFrom", Instant.now().minusSeconds(600).toString(),
                                "validUntil", Instant.now().minusSeconds(60).toString()
                        ))))
                .andExpect(status().isCreated())
                .andReturn();

        String grantId = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText();

        // Expired grant MUST return 403 even though JWT is valid
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + sameUserToken))
                .andExpect(status().isForbidden());

        // Extend grant (validUntil = now + 1h) -> SAME JWT immediately returns 200 without re-minting
        mockMvc.perform(post("/api/grants/{grantId}/extend", grantId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "validUntil", Instant.now().plusSeconds(3600).toString()
                        ))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + sameUserToken))
                .andExpect(status().isOk());

        // Revoke grant -> SAME JWT immediately returns 403
        mockMvc.perform(post("/api/grants/{grantId}/revoke", grantId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(true));

        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + sameUserToken))
                .andExpect(status().isForbidden());

        // PDF H17 Step 04: attempting to extend a revoked grant MUST return 409 Conflict
        mockMvc.perform(post("/api/grants/{grantId}/extend", grantId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "validUntil", Instant.now().plusSeconds(7200).toString()
                        ))))
                .andExpect(status().isConflict());
    }

    @Test
    void backchannelLogoutRevokesSessionPreservesLocalGrantsAndBlocksJtiReplay() throws Exception {
        seedCrmAdmin(ADMIN_SUB);
        String adminToken = signAccessToken(ADMIN_SUB, "sid-admin-bcl", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);
        String sidToRevoke = "sid-logout-target-1";
        String userToken = signAccessToken(USER_SUB, sidToRevoke, List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);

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

        // Before logout -> 200
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk());

        // Send RFC 8962 Back-Channel Logout Token as application/x-www-form-urlencoded
        String logoutToken = signBackchannelLogoutToken(USER_SUB, sidToRevoke, "jti-bcl-1", Instant.now());
        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", logoutToken))
                .andExpect(status().isOk());

        // Subsequent API call with revoked sid -> 401
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isUnauthorized());

        // Local crm_grants MUST remain intact (logout never deletes business grants)
        CrmLocalUserEntity user = localUserRepository.findByIssuerAndSubject(ISSUER, USER_SUB).orElseThrow();
        assertThat(grantRepository.findByLocalUserId(user.getId())).hasSize(1);
        assertThat(grantRepository.findByLocalUserId(user.getId()).get(0).isRevoked()).isFalse();

        // A new session (different sid) for the same user still works because local grants were preserved
        String freshSessionToken = signAccessToken(USER_SUB, "sid-fresh-session-2", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + freshSessionToken))
                .andExpect(status().isOk());

        // Replaying the same logout_token jti -> 400
        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", logoutToken))
                .andExpect(status().isBadRequest());

        // Subject-only Back-Channel Logout via JSON (no sid) sets sessions_revoked_before -> 401 for existing token, grants still intact
        String subOnlyLogoutToken = signBackchannelLogoutToken(USER_SUB, null, "jti-bcl-sub-only", Instant.now());
        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("logout_token", subOnlyLogoutToken))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + freshSessionToken))
                .andExpect(status().isUnauthorized());

        assertThat(grantRepository.findByLocalUserId(user.getId())).hasSize(1);
    }

    @Test
    void rabbitLifecycleEventsEnforceMonotonicVersionPublishDeliveryAckAndNeverAutoGrant() throws Exception {
        seedCrmAdmin(ADMIN_SUB);
        String adminToken = signAccessToken(ADMIN_SUB, "sid-admin-lc", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);
        String userToken = signAccessToken(USER_SUB, "sid-user-lc", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);

        // Give user customer.read initially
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

        // 1. USER_DISABLED v5 -> locks local user (active=false), returns 403 with unexpired JWT, publishes ACK
        Message disableMsg = buildLifecycleMessage("evt-disable-5", "USER_DISABLED", USER_SUB, 5L,
                "{\"email\":\"user@cty-b.local\",\"fullName\":\"Nguyen Van B\"}");
        rabbitLifecycleListener.onLifecycleEvent(disableMsg);

        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());

        CrmLocalUserEntity disabledUser = localUserRepository.findByIssuerAndSubject(ISSUER, USER_SUB).orElseThrow();
        assertThat(disabledUser.isActive()).isFalse();
        assertThat(disabledUser.getLastEventVersion()).isEqualTo(5L);

        ArgumentCaptor<DeliveryAckPayload> ackCaptor = ArgumentCaptor.forClass(DeliveryAckPayload.class);
        verify(rabbitTemplate, times(1)).convertAndSend(eq("sso.ack.queue"), ackCaptor.capture());
        DeliveryAckPayload ack1 = ackCaptor.getValue();
        assertThat(ack1.eventId()).isEqualTo("evt-disable-5");
        assertThat(ack1.applicationId()).isEqualTo(APP_ID);
        assertThat(ack1.consumerAppCode()).isEqualTo("demo-crm");
        assertThat(ack1.ackedAt()).isNotNull();

        // 2. Stale USER_ENABLED v3 (< 5) -> ignored, user remains inactive=false, still publishes ACK
        Message staleEnableMsg = buildLifecycleMessage("evt-stale-enable-3", "USER_ENABLED", USER_SUB, 3L, "{}");
        rabbitLifecycleListener.onLifecycleEvent(staleEnableMsg);

        CrmLocalUserEntity stillDisabled = localUserRepository.findByIssuerAndSubject(ISSUER, USER_SUB).orElseThrow();
        assertThat(stillDisabled.isActive()).isFalse();
        assertThat(stillDisabled.getLastEventVersion()).isEqualTo(5L);

        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());

        // 3. Newer USER_ENABLED v6 for a brand-new user (zero grants) -> active=true, ZERO auto-granted permissions,
        //    and pre-disable JWT remains permanently invalid (401 SESSION_REVOKED) even after USER_ENABLED
        String unlockSub = "crm-unlocked-new-sub";
        String preDisableUnlockToken = signAccessToken(unlockSub, "sid-unlock-pre", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);
        Message disableNewUser = buildLifecycleMessage("evt-new-disable-1", "USER_DISABLED", unlockSub, 1L,
                "{\"email\":\"new@cty-b.local\",\"fullName\":\"New User\"}");
        rabbitLifecycleListener.onLifecycleEvent(disableNewUser);

        Message enableNewUser = buildLifecycleMessage("evt-new-enable-2", "USER_ENABLED", unlockSub, 2L,
                "{\"email\":\"new@cty-b.local\",\"fullName\":\"New User\"}");
        rabbitLifecycleListener.onLifecycleEvent(enableNewUser);

        CrmLocalUserEntity unlockedUser = localUserRepository.findByIssuerAndSubject(ISSUER, unlockSub).orElseThrow();
        assertThat(unlockedUser.isActive()).isTrue();
        assertThat(unlockedUser.getSessionsRevokedBefore()).isNotNull();
        assertThat(unlockedUser.getLastEventVersion()).isEqualTo(2L);
        assertThat(grantRepository.findByLocalUserId(unlockedUser.getId())).isEmpty();

        // Pre-disable JWT must stay rejected with 401 SESSION_REVOKED after USER_ENABLED
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + preDisableUnlockToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("SESSION_REVOKED"));

        // Fresh post-enable JWT must still return 403 because unlocking NEVER auto-grants permissions
        String postEnableUnlockToken = signAccessTokenWithIat(unlockSub, "sid-unlock-post", List.of(EXPECTED_AUD),
                Instant.now().plusSeconds(2), Instant.now().plusSeconds(300), "Bearer", null);
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + postEnableUnlockToken))
                .andExpect(status().isForbidden());

        // 4. For USER_SUB (who has customer.read grant): USER_ENABLED v6 rejects pre-disable JWT (401), allows fresh post-enable JWT (200)
        Message enableUserSub = buildLifecycleMessage("evt-enable-6", "USER_ENABLED", USER_SUB, 6L, "{}");
        rabbitLifecycleListener.onLifecycleEvent(enableUserSub);

        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("SESSION_REVOKED"));

        String freshPostEnableUserToken = signAccessTokenWithIat(USER_SUB, "sid-user-post-enable", List.of(EXPECTED_AUD),
                Instant.now().plusSeconds(2), Instant.now().plusSeconds(300), "Bearer", null);
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + freshPostEnableUserToken))
                .andExpect(status().isOk());
    }

    @Test
    void handlesAppDetachedAndSessionRevokedWithoutPhantomUsersAndRejectsLogoutTokenAsBearer() throws Exception {
        seedCrmAdmin(ADMIN_SUB);
        String adminToken = signAccessToken(ADMIN_SUB, "sid-admin-adv", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);
        String userToken = signAccessToken(USER_SUB, "sid-user-adv", List.of(EXPECTED_AUD), Instant.now().plusSeconds(300), "Bearer", null);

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

        // Logout token presented as Authorization: Bearer MUST be rejected with 401
        String logoutToken = signBackchannelLogoutToken(USER_SUB, "sid-user-adv", "jti-bearer-sub-1", Instant.now());
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + logoutToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("LOGOUT_TOKEN_NOT_ALLOWED"));

        // Active user succeeds initially
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk());

        long userCountBefore = localUserRepository.count();

        // 1. SESSION_REVOKED revokes existing JWT immediately with 401 without creating phantom users
        Message sessionRevokedMsg = buildLifecycleMessage(
                "evt-session-revoked-1",
                "SESSION_REVOKED",
                USER_SUB,
                2L,
                "{\"identityId\":\"" + UUID.randomUUID() + "\",\"subject\":\"" + USER_SUB + "\",\"reason\":\"admin_revoke_sessions\"}"
        );
        rabbitLifecycleListener.onLifecycleEvent(sessionRevokedMsg);

        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("SESSION_REVOKED"));

        // Fresh token issued after SESSION_REVOKED succeeds
        String postSessionRevokeToken = signAccessTokenWithIat(USER_SUB, "sid-user-after-sr", List.of(EXPECTED_AUD),
                Instant.now().plusSeconds(2), Instant.now().plusSeconds(300), "Bearer", null);
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + postSessionRevokeToken))
                .andExpect(status().isOk());

        // SESSION_REVOKED for unknown user does not create a phantom row
        Message unknownSessionRevoked = buildLifecycleMessage(
                "evt-session-revoked-unknown",
                "SESSION_REVOKED",
                "unknown-sub-never-seen",
                1L,
                "{\"sid\":\"sid-unknown-revoked\"}"
        );
        rabbitLifecycleListener.onLifecycleEvent(unknownSessionRevoked);
        assertThat(localUserRepository.findByIssuerAndSubject(ISSUER, "unknown-sub-never-seen")).isEmpty();
        assertThat(revokedSessionRepository.existsById("sid-unknown-revoked")).isTrue();
        assertThat(localUserRepository.count()).isEqualTo(userCountBefore);

        // 2. APP_DETACHED for another app (qsystem-pilot) -> ignored cleanly, NO phantom user row, demo-crm users unaffected
        Message otherAppDetached = buildLifecycleMessage(
                "evt-app-detach-other",
                "APP_DETACHED",
                "qsystem-pilot",
                1L,
                "{\"applicationId\":\"99999999-9999-9999-9999-999999999999\",\"clientId\":\"qsystem-pilot\",\"tenantSlug\":\"cty-b\"}"
        );
        rabbitLifecycleListener.onLifecycleEvent(otherAppDetached);

        assertThat(localUserRepository.findByIssuerAndSubject(ISSUER, "qsystem-pilot")).isEmpty();
        assertThat(localUserRepository.count()).isEqualTo(userCountBefore);
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + postSessionRevokeToken))
                .andExpect(status().isOk());

        // 3. APP_DETACHED for demo-crm -> disables all users for issuer with 403 TENANT_INACTIVE, NO phantom user row
        Message crmAppDetached = buildLifecycleMessage(
                "evt-app-detach-crm",
                "APP_DETACHED",
                "demo-crm",
                1L,
                "{\"applicationId\":\"" + APP_ID + "\",\"clientId\":\"demo-crm\",\"tenantSlug\":\"cty-b\"}"
        );
        rabbitLifecycleListener.onLifecycleEvent(crmAppDetached);

        assertThat(localUserRepository.findByIssuerAndSubject(ISSUER, "demo-crm")).isEmpty();
        assertThat(localUserRepository.count()).isEqualTo(userCountBefore);
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + postSessionRevokeToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("TENANT_INACTIVE"));

        // Even a subsequent USER_ENABLED cannot reverse APP_DETACHED
        Message userEnableAfterDetach = buildLifecycleMessage(
                "evt-enable-after-detach",
                "USER_ENABLED",
                USER_SUB,
                3L,
                "{}"
        );
        rabbitLifecycleListener.onLifecycleEvent(userEnableAfterDetach);
        String freshAfterDetach = signAccessTokenWithIat(USER_SUB, "sid-after-detach", List.of(EXPECTED_AUD),
                Instant.now().plusSeconds(5), Instant.now().plusSeconds(300), "Bearer", null);
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + freshAfterDetach))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("TENANT_INACTIVE"));
    }

    @Test
    void offlineSimulatorReturns503OnBackchannelLogoutWhenOfflineAndRecoversWhenOnline() throws Exception {
        // Verify RabbitMQ topology declarations match spec
        assertThat(crmLifecycleExchange.getName()).isEqualTo("sso.lifecycle.exchange");
        assertThat(crmLifecycleExchange.isDurable()).isTrue();
        assertThat(crmLifecycleQueue.getName()).isEqualTo("sso.app.crm.events");
        assertThat(crmLifecycleQueue.isDurable()).isTrue();
        assertThat(crmLifecycleQueue.getArguments()).containsEntry("x-dead-letter-exchange", "sso.lifecycle.dlx");
        assertThat(crmLifecycleBinding.getExchange()).isEqualTo("sso.lifecycle.exchange");
        assertThat(crmLifecycleBinding.getDestination()).isEqualTo("sso.app.crm.events");
        assertThat(crmLifecycleBinding.getRoutingKey()).isEqualTo("cty-b.#");

        // Toggle offline=true via dev simulation endpoint -> stops listener container
        mockMvc.perform(post("/api/dev/simulate-offline")
                        .param("offline", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offline").value(true))
                .andExpect(jsonPath("$.listenerRunning").value(false));

        String logoutToken = signBackchannelLogoutToken(USER_SUB, "sid-offline-1", "jti-offline-1", Instant.now());

        // While offline, backchannel-logout MUST return 503 (without consuming jti!)
        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", logoutToken))
                .andExpect(status().isServiceUnavailable());

        // Toggle back online -> restarts listener container
        mockMvc.perform(post("/api/dev/simulate-offline")
                        .param("offline", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offline").value(false))
                .andExpect(jsonPath("$.listenerRunning").value(true));

        // Now the same logout_token succeeds with 200
        mockMvc.perform(post("/api/sso/backchannel-logout")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", logoutToken))
                .andExpect(status().isOk());
    }

    @Test
    void localDatabaseOutageFailsClosedWith503InSessionRevocationFilterAndGrantStore() throws Exception {
        // 1. Direct CrmGrantStoreAdapter test: CannotCreateTransactionException from PlatformTransactionManager
        //    MUST be translated to GrantStoreUnavailableException so LocalAuthorizationService returns 503.
        PlatformTransactionManager brokenTxManager = mock(PlatformTransactionManager.class);
        when(brokenTxManager.getTransaction(any()))
                .thenThrow(new CannotCreateTransactionException("Simulated Postgres connection refused"));

        CrmGrantStoreAdapter adapterWithBrokenDb =
                new CrmGrantStoreAdapter(localUserRepository, grantRepository, brokenTxManager);
        assertThatThrownBy(() -> adapterWithBrokenDb.loadUserAndGrants(ISSUER, USER_SUB))
                .isInstanceOf(GrantStoreUnavailableException.class);

        LocalAuthorizationService isolatedAuthz = new LocalAuthorizationService(adapterWithBrokenDb);
        VerifiedPrincipal principal = new VerifiedPrincipal(
                ISSUER, USER_SUB, "sid-db-down", List.of(EXPECTED_AUD),
                Instant.now().minusSeconds(5), Instant.now().plusSeconds(300), "jti-db-down", null
        );
        GrantDecision decision = isolatedAuthz.authorize(principal, "customer.read", Map.of());
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.httpStatus()).isEqualTo(503);
        assertThat(decision.reason()).isEqualTo("GRANT_STORE_UNAVAILABLE");

        // 2. End-to-end MockMvc test: CannotCreateTransactionException in CrmBearerAuthFilter's
        //    session revocation check MUST fail closed with HTTP 503 (never 500).
        String validToken = signAccessToken(USER_SUB, "sid-db-outage-1", List.of(EXPECTED_AUD),
                Instant.now().plusSeconds(300), "Bearer", null);
        try {
            doThrow(new CannotCreateTransactionException("Simulated DB pool exhaustion"))
                    .when(sessionRevocationService).isSessionRevoked(any(VerifiedPrincipal.class));

            mockMvc.perform(get("/api/customers")
                            .header("Authorization", "Bearer " + validToken))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.error").value("SESSION_STORE_UNAVAILABLE"));
        } finally {
            doCallRealMethod().when(sessionRevocationService).isSessionRevoked(any(VerifiedPrincipal.class));
        }

        // 3. End-to-end MockMvc test: DataAccessResourceFailureException / GrantStoreUnavailableException
        //    during grant lookup MUST fail closed with HTTP 503 (never 500).
        authorizationService.invalidateUser(ISSUER, USER_SUB);
        try {
            doThrow(new GrantStoreUnavailableException(
                    "Simulated Postgres outage", new DataAccessResourceFailureException("Connection reset")))
                    .when(grantStoreAdapter).loadUserAndGrants(ISSUER, USER_SUB);

            mockMvc.perform(get("/api/customers")
                            .header("Authorization", "Bearer " + validToken))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.error").value("GRANT_STORE_UNAVAILABLE"));
        } finally {
            doCallRealMethod().when(grantStoreAdapter).loadUserAndGrants(ISSUER, USER_SUB);
        }
    }

    @Test
    void cacheInvalidationExecutesStrictlyAfterDatabaseTransactionCommits() throws Exception {
        seedCrmAdmin(ADMIN_SUB);
        String adminToken = signAccessToken(ADMIN_SUB, "sid-admin-tx", List.of(EXPECTED_AUD),
                Instant.now().plusSeconds(300), "Bearer", null);

        // Create grant for USER_SUB
        MvcResult createResult = mockMvc.perform(post("/api/grants/direct")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "issuer", ISSUER,
                                "subject", USER_SUB,
                                "permission", "customer.read",
                                "validFrom", Instant.now().minusSeconds(60).toString(),
                                "validUntil", Instant.now().plusSeconds(3600).toString()
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID grantId = UUID.fromString(
                objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText());

        TransactionTemplate requiresNewTx = new TransactionTemplate(transactionManager);
        requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        requiresNewTx.setReadOnly(true);

        // 1. Verify CrmGrantController.revokeGrant invalidates cache ONLY AFTER commit:
        //    A concurrent REQUIRES_NEW transaction reading DB inside invalidateUser MUST already see revoked=true.
        List<Boolean> observedRevokedInSeparateTx = new ArrayList<>();
        try {
            doAnswer(inv -> {
                Boolean revokedCommitted = requiresNewTx.execute(status ->
                        grantRepository.findById(grantId).map(CrmGrantEntity::isRevoked).orElse(false));
                observedRevokedInSeparateTx.add(revokedCommitted);
                return inv.callRealMethod();
            }).when(authorizationService).invalidateUser(ISSUER, USER_SUB);

            mockMvc.perform(post("/api/grants/{grantId}/revoke", grantId)
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk());
        } finally {
            doCallRealMethod().when(authorizationService).invalidateUser(ISSUER, USER_SUB);
        }
        assertThat(observedRevokedInSeparateTx).isNotEmpty().containsOnly(true);

        // 2. Verify CrmRabbitLifecycleListener + CrmLifecycleService invalidate cache ONLY AFTER commit:
        //    A concurrent REQUIRES_NEW transaction reading DB inside invalidateUser MUST already see active=false.
        List<Boolean> observedActiveInSeparateTx = new ArrayList<>();
        try {
            doAnswer(inv -> {
                Boolean activeCommitted = requiresNewTx.execute(status ->
                        localUserRepository.findByIssuerAndSubject(ISSUER, USER_SUB)
                                .map(CrmLocalUserEntity::isActive)
                                .orElse(true));
                observedActiveInSeparateTx.add(activeCommitted);
                return inv.callRealMethod();
            }).when(authorizationService).invalidateUser(ISSUER, USER_SUB);

            Message disableMsg = buildLifecycleMessage("evt-post-commit-10", "USER_DISABLED", USER_SUB, 10L, "{}");
            rabbitLifecycleListener.onLifecycleEvent(disableMsg);
        } finally {
            doCallRealMethod().when(authorizationService).invalidateUser(ISSUER, USER_SUB);
        }
        assertThat(observedActiveInSeparateTx).isNotEmpty().containsOnly(false);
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

    private String signAccessToken(
            String subject,
            String sid,
            List<String> audiences,
            Instant expiresAt,
            String bodyTyp,
            String nonce
    ) throws Exception {
        return signAccessTokenWithIat(subject, sid, audiences, Instant.now().minusSeconds(5), expiresAt, bodyTyp, nonce);
    }

    private String signAccessTokenWithIat(
            String subject,
            String sid,
            List<String> audiences,
            Instant issuedAt,
            Instant expiresAt,
            String bodyTyp,
            String nonce
    ) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(subject)
                .audience(audiences)
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt))
                .jwtID(UUID.randomUUID().toString())
                .claim("sid", sid)
                .claim("email", subject + "@cty-b.local")
                .claim("name", "User " + subject);
        if (bodyTyp != null) {
            claims.claim("typ", bodyTyp);
        }
        if (nonce != null) {
            claims.claim("nonce", nonce);
        }
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(testSigningKey.getKeyID())
                .type(JOSEObjectType.JWT)
                .build();
        SignedJWT jwt = new SignedJWT(header, claims.build());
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
        props.setHeader("subject", subject);
        props.setHeader("eventType", eventType);
        props.setHeader("eventVersion", eventVersion);
        return new Message(payloadJson.getBytes(StandardCharsets.UTF_8), props);
    }
}
