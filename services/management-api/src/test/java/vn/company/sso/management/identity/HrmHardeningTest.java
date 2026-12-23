package vn.company.sso.management.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakOperationException;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HrmHardeningTest {

    private static final String PLATFORM_ISS = "https://login.sso.local/realms/platform";
    private static final String SIGNING_KEY = "test-hrm-hardening-secret";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private HrmBulkThrottleGuard hrmBulkThrottleGuard;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    private TenantEntity tenant;

    @BeforeEach
    void setUp() {
        reset(keycloakAdminGateway, secretStore);
        hrmBulkThrottleGuard.reset();
        when(secretStore.getSecret("sso/hrm/hmac"))
                .thenReturn(Optional.of(Map.of("signing_key", SIGNING_KEY)));

        String slug = "cty-hrm-" + UUID.randomUUID().toString().substring(0, 8);
        Instant now = Instant.now();
        tenant = tenantRepository.saveAndFlush(new TenantEntity(
                UUID.randomUUID(),
                slug,
                "Tenant " + slug,
                IsolationMode.LOGICAL_REALM,
                "https://login.sso.local/realms/" + slug,
                "http://127.0.0.1:18080",
                "sso/tenants/" + slug,
                TenantStatus.ACTIVE,
                false,
                now,
                now
        ));
    }

    @Test
    void hrmPayloadExceeding1MiBRejectedWith413PayloadTooLarge() throws Exception {
        String largePadding = "A".repeat(1_048_600);
        String oversizedBody = """
                {
                  "operationId": "op-huge",
                  "tenantSlug": "%s",
                  "employeeCode": "EMP-HUGE",
                  "sourceVersion": 1,
                  "eventType": "USER_CREATED",
                  "email": "huge@cty.vn",
                  "firstName": "%s",
                  "lastName": "Padding"
                }
                """.formatted(tenant.getSlug(), largePadding);

        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oversizedBody)
                        .header("Idempotency-Key", "idem-huge-1")
                        .header("X-HRM-Signature", "dummy-sig-before-read")
                        .with(hrmJwt()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error").value("PAYLOAD_TOO_LARGE"))
                .andExpect(jsonPath("$.message").value("Request body exceeds maximum allowed size of 1048576 bytes"));
    }

    @Test
    void hrmBatchRejectsEmptyOver500AndMixedTenantsWith400() throws Exception {
        // 1. Empty batch -> 400
        String emptyBody = "[]";
        mockMvc.perform(post("/api/v1/hrm/identity-events/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(emptyBody)
                        .header("Idempotency-Key", "idem-batch-empty")
                        .header("X-HRM-Signature", sign(emptyBody))
                        .with(hrmJwt()))
                .andExpect(status().isBadRequest());

        // 2. Over 500 events (501) -> 400
        List<HrmIdentityEventRequest> overLimit = new ArrayList<>();
        for (int i = 0; i < 501; i++) {
            overLimit.add(new HrmIdentityEventRequest(
                    "op-" + i, tenant.getSlug(), "EMP-" + i, 1L,
                    HrmEventType.USER_CREATED, "u" + i + "@cty.vn", "U", String.valueOf(i)
            ));
        }
        String overLimitBody = objectMapper.writeValueAsString(overLimit);
        assertThat(overLimitBody.getBytes(StandardCharsets.UTF_8).length).isLessThan(1_048_576);

        mockMvc.perform(post("/api/v1/hrm/identity-events/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(overLimitBody)
                        .header("Idempotency-Key", "idem-batch-501")
                        .header("X-HRM-Signature", sign(overLimitBody))
                        .with(hrmJwt()))
                .andExpect(status().isBadRequest());

        // 3. Mixed-tenant batch -> 400
        List<HrmIdentityEventRequest> mixed = List.of(
                new HrmIdentityEventRequest("op-m1", tenant.getSlug(), "EMP-M1", 1L,
                        HrmEventType.USER_CREATED, "m1@cty.vn", "M", "1"),
                new HrmIdentityEventRequest("op-m2", "other-tenant", "EMP-M2", 1L,
                        HrmEventType.USER_CREATED, "m2@other.vn", "M", "2")
        );
        String mixedBody = objectMapper.writeValueAsString(mixed);
        mockMvc.perform(post("/api/v1/hrm/identity-events/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mixedBody)
                        .header("Idempotency-Key", "idem-batch-mixed")
                        .header("X-HRM-Signature", sign(mixedBody))
                        .with(hrmJwt()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void hrmThrottleReturns429WithRetryAfterWhenRateLimitExceeded() throws Exception {
        when(keycloakAdminGateway.createUser(eq(tenant.getSlug()), any(KeycloakUserRequest.class)))
                .thenAnswer(inv -> "kc-sub-" + UUID.randomUUID().toString().substring(0, 8));

        // First exhaust the 600/min quota using 1 full max-sized batch (500) + 1 batch (100) (both under 1 MiB)
        int[] batchSizes = {500, 100};
        int offset = 0;
        for (int batchIdx = 0; batchIdx < batchSizes.length; batchIdx++) {
            int size = batchSizes[batchIdx];
            List<HrmIdentityEventRequest> batch = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                int num = offset + i;
                batch.add(new HrmIdentityEventRequest(
                        "op-t-" + num, tenant.getSlug(), "EMP-T-" + num, 1L,
                        HrmEventType.USER_CREATED, "t" + num + "@cty.vn", "T", String.valueOf(num)
                ));
            }
            offset += size;
            String body = objectMapper.writeValueAsString(batch);
            mockMvc.perform(post("/api/v1/hrm/identity-events/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
                            .header("Idempotency-Key", "idem-throttle-batch-" + batchIdx)
                            .header("X-HRM-Signature", sign(body))
                            .with(hrmJwt()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(size))
                    .andExpect(jsonPath("$.processed").value(size));
        }

        // Next single event exceeds 600/min -> 429 + Retry-After header
        String singleBody = objectMapper.writeValueAsString(new HrmIdentityEventRequest(
                "op-t-over", tenant.getSlug(), "EMP-T-OVER", 1L,
                HrmEventType.USER_CREATED, "over@cty.vn", "Over", "Limit"
        ));
        mockMvc.perform(post("/api/v1/hrm/identity-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(singleBody)
                        .header("Idempotency-Key", "idem-throttle-over")
                        .header("X-HRM-Signature", sign(singleBody))
                        .with(hrmJwt()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.error").value("TOO_MANY_REQUESTS"));

        // Batch endpoint also returns 429 + Retry-After
        String extraBatch = objectMapper.writeValueAsString(List.of(new HrmIdentityEventRequest(
                "op-t-batch-over", tenant.getSlug(), "EMP-T-BOVER", 1L,
                HrmEventType.USER_CREATED, "bover@cty.vn", "Batch", "Over"
        )));
        mockMvc.perform(post("/api/v1/hrm/identity-events/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(extraBatch)
                        .header("Idempotency-Key", "idem-throttle-batch-over")
                        .header("X-HRM-Signature", sign(extraBatch))
                        .with(hrmJwt()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
    }

    @Test
    void defaultHrmBulkThrottleGuardAllowsMax500PermitAcquireWithin600Limit() {
        assertThat(hrmBulkThrottleGuard.getMaxEventsPerMinute()).isEqualTo(600);
        assertThat(hrmBulkThrottleGuard.getMaxBatchSize()).isEqualTo(500);
        assertThat(hrmBulkThrottleGuard.getMaxEventsPerMinute())
                .isGreaterThanOrEqualTo(hrmBulkThrottleGuard.getMaxBatchSize());

        assertThat(hrmBulkThrottleGuard.tryAcquire("tenant-max-batch", 500).allowed()).isTrue();
        assertThat(hrmBulkThrottleGuard.tryAcquire("tenant-max-batch", 101).allowed()).isFalse();
        assertThat(hrmBulkThrottleGuard.tryAcquire("tenant-max-batch", 100).allowed()).isTrue();
        assertThat(hrmBulkThrottleGuard.tryAcquire("tenant-max-batch", 1).allowed()).isFalse();
    }

    @Test
    void hrmBulkThrottleGuardSlidingWindowExpiresAfterOneMinute() {
        Instant[] now = {Instant.parse("2026-12-23T10:00:00Z")};
        Clock mutableClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now[0];
            }
        };

        HrmBulkThrottleGuard guard = new HrmBulkThrottleGuard(true, 10, 500, mutableClock);
        assertThat(guard.tryAcquire("tenant-x", 6).allowed()).isTrue();
        assertThat(guard.tryAcquire("tenant-x", 4).allowed()).isTrue();

        HrmBulkThrottleGuard.ThrottleDecision denied = guard.tryAcquire("tenant-x", 1);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterSeconds()).isGreaterThanOrEqualTo(1L).isLessThanOrEqualTo(60L);

        // Separate tenant has its own independent quota
        assertThat(guard.tryAcquire("tenant-y", 5).allowed()).isTrue();

        // Advance past 1-minute sliding window -> tenant-x allowed again
        now[0] = now[0].plus(Duration.ofSeconds(61));
        assertThat(guard.tryAcquire("tenant-x", 10).allowed()).isTrue();
    }

    @Test
    void hrmBatchWith128CharIdempotencyKeyTruncatesDerivedOperationIdWithinVarchar128() throws Exception {
        when(keycloakAdminGateway.createUser(eq(tenant.getSlug()), any(KeycloakUserRequest.class)))
                .thenReturn("kc-sub-128");

        String maxLenIdemKey = "k".repeat(128);
        List<HrmIdentityEventRequest> batch = List.of(
                new HrmIdentityEventRequest(null, tenant.getSlug(), "EMP-128-0", 1L,
                        HrmEventType.USER_CREATED, "emp128@cty.vn", "Max", "Key")
        );
        String body = objectMapper.writeValueAsString(batch);

        mockMvc.perform(post("/api/v1/hrm/identity-events/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("Idempotency-Key", maxLenIdemKey)
                        .header("X-HRM-Signature", sign(body))
                        .with(hrmJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processed").value(1))
                .andExpect(jsonPath("$.failed").value(0))
                .andExpect(jsonPath("$.results[0].result.operationId").value("k".repeat(126) + ":0"));

        assertThat(HrmSyncController.deriveBatchItemIdempotencyKey(maxLenIdemKey, 499))
                .hasSize(128)
                .endsWith(":499");
    }

    @Test
    void hrmBatchFailsFastWith503OnKeycloakOutageWithoutAmplifyingRemainingItems() throws Exception {
        when(keycloakAdminGateway.createUser(eq(tenant.getSlug()), any(KeycloakUserRequest.class)))
                .thenThrow(new KeycloakOperationException("Keycloak temporarily unavailable", 503, true));

        List<HrmIdentityEventRequest> batch = List.of(
                new HrmIdentityEventRequest("op-out-0", tenant.getSlug(), "EMP-OUT-0", 1L,
                        HrmEventType.USER_CREATED, "out0@cty.vn", "Out", "0"),
                new HrmIdentityEventRequest("op-out-1", tenant.getSlug(), "EMP-OUT-1", 1L,
                        HrmEventType.USER_CREATED, "out1@cty.vn", "Out", "1"),
                new HrmIdentityEventRequest("op-out-2", tenant.getSlug(), "EMP-OUT-2", 1L,
                        HrmEventType.USER_CREATED, "out2@cty.vn", "Out", "2")
        );
        String body = objectMapper.writeValueAsString(batch);

        mockMvc.perform(post("/api/v1/hrm/identity-events/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("Idempotency-Key", "idem-outage-failfast")
                        .header("X-HRM-Signature", sign(body))
                        .with(hrmJwt()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("KEYCLOAK_ERROR"));

        // Must stop immediately on item 0 and NOT hammer Keycloak for items 1 and 2
        verify(keycloakAdminGateway, times(1))
                .createUser(eq(tenant.getSlug()), any(KeycloakUserRequest.class));
    }

    @Test
    void hrmBulkThrottleGuardPreventsIntOverflowAndPrunesExpiredAndCapsTrackedTenants() {
        Instant[] now = {Instant.parse("2026-12-23T10:00:00Z")};
        Clock mutableClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now[0];
            }
        };

        HrmBulkThrottleGuard guard = new HrmBulkThrottleGuard(true, 300, 500, mutableClock, 5);
        assertThat(guard.tryAcquire("tenant-overflow", 10).allowed()).isTrue();

        // Integer.MAX_VALUE permits must NOT overflow int addition to bypass the limit
        HrmBulkThrottleGuard.ThrottleDecision overflowDenied =
                guard.tryAcquire("tenant-overflow", Integer.MAX_VALUE);
        assertThat(overflowDenied.allowed()).isFalse();
        assertThat(overflowDenied.retryAfterSeconds()).isEqualTo(60L);

        // Flood 20 distinct bogus tenants -> tracked tenant count stays strictly <= maxTrackedTenants (5)
        for (int i = 0; i < 20; i++) {
            now[0] = now[0].plusMillis(10);
            assertThat(guard.tryAcquire("bogus-tenant-" + i, 1).allowed()).isTrue();
        }
        assertThat(guard.getTrackedTenantCount()).isLessThanOrEqualTo(5);

        // Advance past 1-minute window and prune -> all expired empty windows are evicted
        now[0] = now[0].plus(Duration.ofSeconds(61));
        guard.pruneExpired();
        assertThat(guard.getTrackedTenantCount()).isZero();
    }

    private org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor hrmJwt() {
        return jwt()
                .authorities(new SimpleGrantedAuthority("SCOPE_hrm:sync"))
                .jwt(j -> j
                        .issuer(PLATFORM_ISS)
                        .audience(List.of("management-api"))
                        .claim("scope", "hrm:sync"));
    }

    private static String sign(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SIGNING_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }
}
