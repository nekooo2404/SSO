package vn.company.sso.management.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import vn.company.sso.management.outbox.EventDeliveryRepository;
import vn.company.sso.management.outbox.OutboxEventRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Component
public class SsoPlatformMetrics {

    private static final Logger log = LoggerFactory.getLogger(SsoPlatformMetrics.class);
    private static final List<String> DLQ_STATUSES = List.of("FAILED", "DLQ");

    private final OutboxEventRepository outboxEventRepository;
    private final EventDeliveryRepository eventDeliveryRepository;
    private final Counter hrmBulkThrottledCounter;

    public SsoPlatformMetrics(
            MeterRegistry meterRegistry,
            OutboxEventRepository outboxEventRepository,
            EventDeliveryRepository eventDeliveryRepository
    ) {
        Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
        this.outboxEventRepository = Objects.requireNonNull(outboxEventRepository, "outboxEventRepository must not be null");
        this.eventDeliveryRepository = Objects.requireNonNull(eventDeliveryRepository, "eventDeliveryRepository must not be null");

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

    public void incrementHrmBulkThrottled() {
        hrmBulkThrottledCounter.increment();
    }

    public double outboxPendingCount() {
        try {
            return outboxEventRepository.countByStatus("PENDING");
        } catch (RuntimeException ex) {
            log.debug("Unable to read sso_outbox_pending_count: {}", ex.getMessage());
            return 0.0;
        }
    }

    public double outboxDlqCount() {
        try {
            long failedOutbox = outboxEventRepository.countByStatusIn(DLQ_STATUSES);
            long failedDeliveries = eventDeliveryRepository.countByStatusIn(DLQ_STATUSES);
            return failedOutbox + failedDeliveries;
        } catch (RuntimeException ex) {
            log.debug("Unable to read sso_outbox_dlq_count: {}", ex.getMessage());
            return 0.0;
        }
    }

    public double deliveryPendingCount() {
        try {
            return eventDeliveryRepository.countByStatus("PENDING");
        } catch (RuntimeException ex) {
            log.debug("Unable to read sso_delivery_pending_count: {}", ex.getMessage());
            return 0.0;
        }
    }

    public double deliveryMaxLagSeconds() {
        try {
            Optional<Instant> oldest = eventDeliveryRepository.findOldestCreatedAtByStatus("PENDING");
            if (oldest.isEmpty()) {
                return 0.0;
            }
            long seconds = Duration.between(oldest.get(), Instant.now()).getSeconds();
            return Math.max(0.0, (double) seconds);
        } catch (RuntimeException ex) {
            log.debug("Unable to read sso_delivery_max_lag_seconds: {}", ex.getMessage());
            return 0.0;
        }
    }
}
