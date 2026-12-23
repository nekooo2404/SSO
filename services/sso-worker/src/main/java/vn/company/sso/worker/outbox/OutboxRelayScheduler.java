package vn.company.sso.worker.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.company.sso.worker.config.WorkerProperties;
import vn.company.sso.worker.observability.WorkerMetrics;
import vn.company.sso.worker.persistence.WorkerJdbcRepository;
import vn.company.sso.worker.persistence.WorkerJdbcRepository.OutboxEventRow;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);
    static final long CONFIRM_TIMEOUT_SECONDS = 5L;
    static final long PUBLISHING_LEASE_SECONDS = 60L;

    private final WorkerJdbcRepository repository;
    private final RabbitTemplate rabbitTemplate;
    private final WorkerProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final long confirmTimeoutMillis;
    private volatile WorkerMetrics workerMetrics;

    @Autowired
    public OutboxRelayScheduler(
            WorkerJdbcRepository repository,
            RabbitTemplate rabbitTemplate,
            WorkerProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this(repository, rabbitTemplate, properties, transactionManager,
                TimeUnit.SECONDS.toMillis(CONFIRM_TIMEOUT_SECONDS), null);
    }

    public OutboxRelayScheduler(
            WorkerJdbcRepository repository,
            RabbitTemplate rabbitTemplate,
            WorkerProperties properties,
            PlatformTransactionManager transactionManager,
            long confirmTimeoutMillis
    ) {
        this(repository, rabbitTemplate, properties, transactionManager, confirmTimeoutMillis, null);
    }

    public OutboxRelayScheduler(
            WorkerJdbcRepository repository,
            RabbitTemplate rabbitTemplate,
            WorkerProperties properties,
            PlatformTransactionManager transactionManager,
            long confirmTimeoutMillis,
            WorkerMetrics workerMetrics
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.rabbitTemplate = Objects.requireNonNull(rabbitTemplate, "rabbitTemplate must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null")
        );
        this.confirmTimeoutMillis = Math.max(1L, confirmTimeoutMillis);
        this.workerMetrics = workerMetrics;
    }

    @Autowired(required = false)
    public void setWorkerMetrics(WorkerMetrics workerMetrics) {
        this.workerMetrics = workerMetrics;
    }

    @Scheduled(
            fixedDelayString = "${sso.worker.outbox.fixed-delay-ms:3000}",
            initialDelayString = "${sso.worker.outbox.initial-delay-ms:3000}"
    )
    public int relayPendingBatch() {
        if (!properties.getOutbox().isEnabled()) {
            return 0;
        }
        int batchSize = Math.max(1, properties.getOutbox().getBatchSize());
        int maxAttempts = Math.max(1, properties.getOutbox().getMaxAttempts());
        long baseBackoffSeconds = Math.max(1L, properties.getOutbox().getBaseBackoffSeconds());
        String exchange = properties.getRabbit().getExchange();

        // Tx 1 (short): recover stale PUBLISHING rows, claim due PENDING batch with FOR UPDATE SKIP LOCKED
        Instant claimTime = Instant.now();
        List<OutboxEventRow> claimed = transactionTemplate.execute(status ->
                repository.claimPendingOutboxEvents(
                        batchSize,
                        claimTime,
                        claimTime.minusSeconds(PUBLISHING_LEASE_SECONDS)
                )
        );
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }

        int published = 0;
        for (OutboxEventRow event : claimed) {
            String routingKey = event.tenantSlug() + "." + event.eventType();
            String failureReason = null;
            try {
                // Network I/O strictly outside DB transaction with correlated publisher confirm
                Message message = buildMessage(event);
                CorrelationData correlationData = new CorrelationData(event.eventId());
                rabbitTemplate.send(exchange, routingKey, message, correlationData);
                CorrelationData.Confirm confirm =
                        correlationData.getFuture().get(confirmTimeoutMillis, TimeUnit.MILLISECONDS);
                if (confirm == null || !confirm.isAck()) {
                    failureReason = "Broker NACK: " + (confirm != null ? confirm.getReason() : "null confirm");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                failureReason = "Interrupted waiting for broker confirm: " + ex.getMessage();
            } catch (TimeoutException ex) {
                failureReason = "Timed out waiting for broker confirm after " + confirmTimeoutMillis + "ms";
            } catch (ExecutionException ex) {
                failureReason = "Broker confirm failed: "
                        + (ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage());
            } catch (AmqpException ex) {
                failureReason = ex.getMessage();
            }

            // Tx 2 (short): persist PUBLISHED on ACK, or retry/FAILED on NACK/timeout/AMQP error
            if (failureReason == null) {
                transactionTemplate.executeWithoutResult(status ->
                        repository.markOutboxPublished(event.id(), Instant.now())
                );
                published++;
                WorkerMetrics metrics = this.workerMetrics;
                if (metrics != null) {
                    metrics.incrementOutboxPublished();
                }
                log.debug("Published and confirmed outbox eventId={} exchange={} routingKey={}",
                        event.eventId(), exchange, routingKey);
            } else {
                String finalReason = failureReason;
                transactionTemplate.executeWithoutResult(status ->
                        recordOutboxFailure(event, routingKey, maxAttempts, baseBackoffSeconds, finalReason)
                );
            }
        }
        return published;
    }

    private void recordOutboxFailure(
            OutboxEventRow event,
            String routingKey,
            int maxAttempts,
            long baseBackoffSeconds,
            String reason
    ) {
        int nextAttempts = event.attempts() + 1;
        Instant failureTime = Instant.now();
        if (nextAttempts >= maxAttempts) {
            repository.markOutboxFailed(event.id(), nextAttempts, failureTime);
            log.error("Outbox eventId={} permanently FAILED after {} attempts (routingKey={}): {}",
                    event.eventId(), nextAttempts, routingKey, reason);
        } else {
            long delaySeconds = baseBackoffSeconds * (1L << Math.min(nextAttempts - 1, 6));
            Instant nextRetryAt = failureTime.plusSeconds(delaySeconds);
            repository.recordOutboxRetry(event.id(), nextAttempts, nextRetryAt, failureTime);
            log.warn("Outbox eventId={} publish failed (attempt {}/{}), retry at {}: {}",
                    event.eventId(), nextAttempts, maxAttempts, nextRetryAt, reason);
        }
    }

    private Message buildMessage(OutboxEventRow event) {
        String bodyJson = (event.payloadJson() != null && !event.payloadJson().isBlank())
                ? event.payloadJson()
                : "{}";

        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        props.setMessageId(event.eventId());
        props.setHeader("eventId", event.eventId());
        props.setHeader("tenantId", event.tenantId().toString());
        props.setHeader("tenantSlug", event.tenantSlug());
        props.setHeader("issuer", event.issuer());
        props.setHeader("eventType", event.eventType());
        props.setHeader("eventVersion", event.eventVersion());

        if (event.subject() != null) {
            props.setHeader("subject", event.subject());
        }

        return new Message(bodyJson.getBytes(StandardCharsets.UTF_8), props);
    }
}
