package vn.company.sso.worker.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
public class WorkerMetrics {

    private final Counter probeSsrfBlockedCounter;
    private final Counter outboxPublishedCounter;
    private final Counter ackProcessedCounter;

    public WorkerMetrics(MeterRegistry meterRegistry) {
        Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
        this.probeSsrfBlockedCounter = Counter.builder("sso_probe_ssrf_blocked")
                .description("Total IP probe attempts blocked by anti-SSRF protections")
                .register(meterRegistry);
        this.outboxPublishedCounter = Counter.builder("sso_worker_outbox_published")
                .description("Total lifecycle outbox events published and broker-confirmed by sso-worker")
                .register(meterRegistry);
        this.ackProcessedCounter = Counter.builder("sso_worker_ack_processed")
                .description("Total consumer delivery ACK messages recorded by sso-worker")
                .register(meterRegistry);
    }

    public void incrementSsrfBlocked() {
        probeSsrfBlockedCounter.increment();
    }

    public void incrementOutboxPublished() {
        outboxPublishedCounter.increment();
    }

    public void incrementAckProcessed() {
        ackProcessedCounter.increment();
    }

    public double getSsrfBlockedCount() {
        return probeSsrfBlockedCounter.count();
    }

    public double getOutboxPublishedCount() {
        return outboxPublishedCounter.count();
    }

    public double getAckProcessedCount() {
        return ackProcessedCounter.count();
    }
}
