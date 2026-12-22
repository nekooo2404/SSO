package vn.company.sso.sdk.lifecycle;

import java.time.Instant;
import java.util.UUID;

/**
 * Delivery ACK payload published to {@code sso.ack.queue}.
 * Field names and types match {@code vn.company.sso.worker.outbox.DeliveryAckMessage} verbatim.
 */
public record DeliveryAckPayload(
        String eventId,
        UUID applicationId,
        Instant ackedAt,
        String consumerAppCode
) {
}
