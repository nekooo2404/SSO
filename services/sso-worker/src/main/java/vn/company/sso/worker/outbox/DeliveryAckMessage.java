package vn.company.sso.worker.outbox;

import java.time.Instant;
import java.util.UUID;

public record DeliveryAckMessage(
        String eventId,
        UUID applicationId,
        Instant ackedAt,
        String consumerAppCode
) {
}
