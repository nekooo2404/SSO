package vn.company.sso.management.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.company.sso.management.identity.HrmBulkThrottleGuard;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.outbox.EventDeliveryEntity;
import vn.company.sso.management.outbox.EventDeliveryRepository;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxEventRepository;
import vn.company.sso.management.secret.SecretStore;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("test")
class PrometheusMetricsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private EventDeliveryRepository eventDeliveryRepository;

    @Autowired
    private HrmBulkThrottleGuard hrmBulkThrottleGuard;

    @Autowired
    private SsoPlatformMetrics ssoPlatformMetrics;

    @MockitoBean
    private KeycloakAdminGateway keycloakAdminGateway;

    @MockitoBean
    private SecretStore secretStore;

    @Test
    void prometheusEndpointReturns200AndExposesCustomSsoPlatformMetrics() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID appId = UUID.randomUUID();
        Instant now = Instant.now();
        String pendingEventId = "evt-prom-pending-" + UUID.randomUUID();
        String failedEventId = "evt-prom-failed-" + UUID.randomUUID();

        OutboxEventEntity pendingOutbox = outboxEventRepository.saveAndFlush(new OutboxEventEntity(
                UUID.randomUUID(),
                pendingEventId,
                tenantId,
                "prom-tenant",
                "https://login.sso.local/realms/prom-tenant",
                "user-1",
                "USER_UPDATED",
                1L,
                "{}",
                "PENDING",
                0,
                now,
                now.minusSeconds(120),
                now
        ));
        OutboxEventEntity failedOutbox = outboxEventRepository.saveAndFlush(new OutboxEventEntity(
                UUID.randomUUID(),
                failedEventId,
                tenantId,
                "prom-tenant",
                "https://login.sso.local/realms/prom-tenant",
                "user-2",
                "USER_REVOKED",
                1L,
                "{}",
                "FAILED",
                5,
                now,
                now.minusSeconds(120),
                now
        ));
        EventDeliveryEntity oldPendingDelivery = eventDeliveryRepository.saveAndFlush(new EventDeliveryEntity(
                UUID.randomUUID(),
                pendingEventId,
                appId,
                "PENDING",
                null,
                0,
                now.minusSeconds(95),
                now.minusSeconds(95)
        ));

        try {
            ssoPlatformMetrics.refresh();

            // Trigger HRM throttle counter via real HrmBulkThrottleGuard wired with SsoPlatformMetrics
            String tenantKey = "prom-throttle-" + UUID.randomUUID();
            int limit = hrmBulkThrottleGuard.getMaxEventsPerMinute();
            assertThat(hrmBulkThrottleGuard.tryAcquire(tenantKey, limit).allowed()).isTrue();
            assertThat(hrmBulkThrottleGuard.tryAcquire(tenantKey, 1).allowed()).isFalse();

            // Internal Prometheus scrape remains reachable (public edge blocked by Nginx/Ingress)
            MvcResult result = mockMvc.perform(get("/actuator/prometheus"))
                    .andExpect(status().isOk())
                    .andReturn();

            String body = result.getResponse().getContentAsString();
            assertThat(body)
                    .contains("sso_outbox_pending_count")
                    .contains("sso_outbox_dlq_count")
                    .contains("sso_delivery_pending_count")
                    .contains("sso_delivery_max_lag_seconds")
                    .contains("sso_hrm_bulk_throttled_total");

            assertThat(extractMetricValue(body, "sso_outbox_pending_count")).isGreaterThanOrEqualTo(1.0);
            assertThat(extractMetricValue(body, "sso_outbox_dlq_count")).isGreaterThanOrEqualTo(1.0);
            assertThat(extractMetricValue(body, "sso_delivery_pending_count")).isGreaterThanOrEqualTo(1.0);
            assertThat(extractMetricValue(body, "sso_delivery_max_lag_seconds")).isGreaterThanOrEqualTo(90.0);
            assertThat(extractMetricValue(body, "sso_hrm_bulk_throttled_total")).isGreaterThanOrEqualTo(1.0);
        } finally {
            eventDeliveryRepository.deleteById(oldPendingDelivery.getId());
            outboxEventRepository.deleteById(pendingOutbox.getId());
            outboxEventRepository.deleteById(failedOutbox.getId());
            hrmBulkThrottleGuard.reset();
            ssoPlatformMetrics.refresh();
        }
    }

    @Test
    void refreshSetsGaugesToNaNOnDatabaseFailureInsteadOfFalseZero() {
        OutboxEventRepository failingOutboxRepo = mock(OutboxEventRepository.class);
        EventDeliveryRepository deliveryRepo = mock(EventDeliveryRepository.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionStatus txStatus = new SimpleTransactionStatus();
        when(txManager.getTransaction(any())).thenReturn(txStatus);
        when(failingOutboxRepo.countByStatus("PENDING"))
                .thenThrow(new DataAccessResourceFailureException("Simulated DB timeout"));

        SsoPlatformMetrics metrics = new SsoPlatformMetrics(
                new SimpleMeterRegistry(),
                failingOutboxRepo,
                deliveryRepo,
                txManager
        );

        metrics.refresh();

        assertThat(metrics.outboxPendingCount()).isNaN();
        assertThat(metrics.outboxDlqCount()).isNaN();
        assertThat(metrics.deliveryPendingCount()).isNaN();
        assertThat(metrics.deliveryMaxLagSeconds()).isNaN();
    }

    private static double extractMetricValue(String prometheusBody, String metricName) {
        for (String line : prometheusBody.split("\\r?\\n")) {
            if (line.startsWith(metricName + " ") || line.startsWith(metricName + "{")) {
                String[] parts = line.trim().split("\\s+");
                return Double.parseDouble(parts[parts.length - 1]);
            }
        }
        throw new AssertionError("Metric not found in Prometheus scrape output: " + metricName);
    }
}
