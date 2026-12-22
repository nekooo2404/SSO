package vn.company.sso.worker.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.company.sso.worker.config.WorkerProperties;
import vn.company.sso.worker.persistence.WorkerJdbcRepository;
import vn.company.sso.worker.persistence.WorkerJdbcRepository.OutboxEventRow;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Component
public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final WorkerJdbcRepository repository;
    private final RabbitTemplate rabbitTemplate;
    private final WorkerProperties properties;
    private final TransactionTemplate transactionTemplate;

    public OutboxRelayScheduler(
            WorkerJdbcRepository repository,
            RabbitTemplate rabbitTemplate,
            WorkerProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.rabbitTemplate = Objects.requireNonNull(rabbitTemplate, "rabbitTemplate must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null")
        );
    }

    @Scheduled(
            fixedDelayString = "${sso.worker.outbox.fixed-delay-ms:3000}",
            initialDelayString = "${sso.worker.outbox.initial-delay-ms:3000}"
    )
    public int relayPendingBatch() {
        if (!properties.getOutbox().isEnabled()) {
            return 0;
        }
        Integer publishedCount = transactionTemplate.execute(status -> processLockedBatch());
        return publishedCount != null ? publishedCount : 0;
    }

    private int processLockedBatch() {
        int batchSize = Math.max(1, properties.getOutbox().getBatchSize());
        int maxAttempts = Math.max(1, properties.getOutbox().getMaxAttempts());
        long baseBackoffSeconds = Math.max(1L, properties.getOutbox().getBaseBackoffSeconds());
        String exchange = properties.getRabbit().getExchange();

        Instant now = Instant.now();
        List<OutboxEventRow> events = repository.lockPendingOutboxEvents(batchSize, now);
        int published = 0;

        for (OutboxEventRow event : events) {
            String routingKey = event.tenantSlug() + "." + event.eventType();
            try {
                Message message = buildMessage(event);
                rabbitTemplate.send(exchange, routingKey, message);
                repository.markOutboxPublished(event.id(), Instant.now());
                published++;
                log.debug("Published outbox eventId={} exchange={} routingKey={}",
                        event.eventId(), exchange, routingKey);
            } catch (AmqpException ex) {
                int nextAttempts = event.attempts() + 1;
                Instant failureTime = Instant.now();
                if (nextAttempts >= maxAttempts) {
                    repository.markOutboxFailed(event.id(), nextAttempts, failureTime);
                    log.error("Outbox eventId={} permanently FAILED after {} attempts (routingKey={}): {}",
                            event.eventId(), nextAttempts, routingKey, ex.getMessage());
                } else {
                    long delaySeconds = baseBackoffSeconds * (1L << Math.min(nextAttempts - 1, 6));
                    Instant nextRetryAt = failureTime.plusSeconds(delaySeconds);
                    repository.recordOutboxRetry(event.id(), nextAttempts, nextRetryAt, failureTime);
                    log.warn("Outbox eventId={} publish failed (attempt {}/{}), retry at {}: {}",
                            event.eventId(), nextAttempts, maxAttempts, nextRetryAt, ex.getMessage());
                }
            }
        }
        return published;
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
