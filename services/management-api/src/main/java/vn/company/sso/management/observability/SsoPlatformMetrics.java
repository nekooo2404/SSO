package vn.company.sso.management.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.company.sso.management.outbox.EventDeliveryRepository;
import vn.company.sso.management.outbox.OutboxEventRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class SsoPlatformMetrics {

    private static final Logger log = LoggerFactory.getLogger(SsoPlatformMetrics.class);
    private static final List<String> DLQ_STATUSES = List.of("FAILED", "DLQ");
    private static final int REFRESH_TX_TIMEOUT_SECONDS = 2;

    private final OutboxEventRepository outboxEventRepository;
    private final EventDeliveryRepository eventDeliveryRepository;
    private final TransactionTemplate readOnlyTransactionTemplate;
    private final Counter hrmBulkThrottledCounter;
    private final AtomicReference<MetricsSnapshot> snapshot = new AtomicReference<>(MetricsSnapshot.INITIAL);

    public SsoPlatformMetrics(
            MeterRegistry meterRegistry,
            OutboxEventRepository outboxEventRepository,
            EventDeliveryRepository eventDeliveryRepository,
            PlatformTransactionManager transactionManager
    ) {
        Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
        this.outboxEventRepository = Objects.requireNonNull(outboxEventRepository, "outboxEventRepository must not be null");
        this.eventDeliveryRepository = Objects.requireNonNull(eventDeliveryRepository, "eventDeliveryRepository must not be null");
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.setReadOnly(true);
        txTemplate.setTimeout(REFRESH_TX_TIMEOUT_SECONDS);
        this.readOnlyTransactionTemplate = txTemplate;

        Gauge.builder("sso_outbox_pending_count", this, SsoPlatformMetrics::outboxPendingCount)
                .description("Current number of pending lifecycle outbox events")
                .register(meterRegistry);

        Gauge.builder("sso_outbox_dlq_count", this, SsoPlatformMetrics::outboxDlqCount)
                .description("Current number of failed or DLQ outbox events and deliveries")
                .register(meterRegistry);

        Gauge.builder("sso_delivery_pending_count", this, SsoPlatformMetrics::deliveryPendingCount)
                .description("Current number of pending per-application event deliveries")
                .register(meterRegistry);

        Gauge.builder("sso_delivery_max_lag_seconds", this, SsoPlatformMetrics::deliveryMaxLagSeconds)
                .description("Age in seconds of the oldest pending event delivery")
                .register(meterRegistry);

        this.hrmBulkThrottledCounter = Counter.builder("sso_hrm_bulk_throttled")
                .description("Total HRM inbound identity sync requests rejected by per-tenant throttling")
                .register(meterRegistry);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        refresh();
    }

    @Scheduled(
            fixedDelayString = "${sso.metrics.refresh-delay-ms:15000}",
            initialDelayString = "${sso.metrics.refresh-initial-delay-ms:5000}"
    )
    public void refresh() {
        try {
            MetricsSnapshot fresh = readOnlyTransactionTemplate.execute(status -> {
                double outboxPending = outboxEventRepository.countByStatus("PENDING");
                double outboxDlq = outboxEventRepository.countByStatusIn(DLQ_STATUSES)
                        + eventDeliveryRepository.countByStatusIn(DLQ_STATUSES);
                double deliveryPending = eventDeliveryRepository.countByStatus("PENDING");
                Optional<Instant> oldest = eventDeliveryRepository.findOldestCreatedAtByStatus("PENDING");
                double maxLagSeconds = oldest
                        .map(createdAt -> Math.max(0.0, (double) Duration.between(createdAt, Instant.now()).getSeconds()))
                        .orElse(0.0);
                return new MetricsSnapshot(outboxPending, outboxDlq, deliveryPending, maxLagSeconds);
            });
            snapshot.set(fresh != null ? fresh : MetricsSnapshot.UNAVAILABLE);
        } catch (RuntimeException ex) {
            log.warn("Failed to refresh SSO platform DB metrics; marking gauges NaN until next refresh: {}",
                    ex.getMessage());
            snapshot.set(MetricsSnapshot.UNAVAILABLE);
        }
    }

    public void incrementHrmBulkThrottled() {
        hrmBulkThrottledCounter.increment();
    }

    public double outboxPendingCount() {
        return snapshot.get().outboxPending();
    }

    public double outboxDlqCount() {
        return snapshot.get().outboxDlq();
    }

    public double deliveryPendingCount() {
        return snapshot.get().deliveryPending();
    }

    public double deliveryMaxLagSeconds() {
        return snapshot.get().deliveryMaxLagSeconds();
    }

    private record MetricsSnapshot(
            double outboxPending,
            double outboxDlq,
            double deliveryPending,
            double deliveryMaxLagSeconds
    ) {
        private static final MetricsSnapshot INITIAL = new MetricsSnapshot(0.0, 0.0, 0.0, 0.0);
        private static final MetricsSnapshot UNAVAILABLE =
                new MetricsSnapshot(Double.NaN, Double.NaN, Double.NaN, Double.NaN);
    }
}
