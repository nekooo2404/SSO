package vn.company.sso.worker.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import vn.company.sso.worker.persistence.WorkerJdbcRepository;

import java.time.Instant;
import java.util.Objects;

@Component
public class DeliveryAckConsumer {

    private static final Logger log = LoggerFactory.getLogger(DeliveryAckConsumer.class);

    private final WorkerJdbcRepository repository;

    public DeliveryAckConsumer(WorkerJdbcRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @RabbitListener(queues = "${sso.worker.rabbit.ack-queue:sso.ack.queue}")
    public void handleAck(DeliveryAckMessage message) {
        if (message == null
                || message.eventId() == null
                || message.eventId().isBlank()
                || message.applicationId() == null) {
            throw new AmqpRejectAndDontRequeueException("Malformed DeliveryAckMessage: missing eventId or applicationId");
        }

        Instant now = Instant.now();
        Instant effectiveAckedAt = (message.ackedAt() != null) ? message.ackedAt() : now;
        boolean updated = repository.markDeliveryAcked(
                message.eventId().trim(),
                message.applicationId(),
                effectiveAckedAt,
                now
        );

        if (updated) {
            log.info("Delivery ACK recorded eventId={} applicationId={} consumer={}",
                    message.eventId(), message.applicationId(), message.consumerAppCode());
        } else {
            log.debug("Ignoring duplicate or unmatched delivery ACK eventId={} applicationId={}",
                    message.eventId(), message.applicationId());
        }
    }
}
