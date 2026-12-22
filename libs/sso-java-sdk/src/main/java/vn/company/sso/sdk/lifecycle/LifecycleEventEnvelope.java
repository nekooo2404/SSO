package vn.company.sso.sdk.lifecycle;

import java.util.UUID;

/**
 * Envelope representing a RabbitMQ lifecycle event emitted by {@code sso-worker}'s {@code OutboxRelayScheduler}.
 */
public record LifecycleEventEnvelope(
        String eventId,
        UUID tenantId,
        String tenantSlug,
        String issuer,
        String subject,
        String eventType,
        long eventVersion,
        String payloadJson
) {
    public boolean isSubjectScoped() {
        return issuer != null && !issuer.isBlank() && subject != null && !subject.isBlank();
    }
}
