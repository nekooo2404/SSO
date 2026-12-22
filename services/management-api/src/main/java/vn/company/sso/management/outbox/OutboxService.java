package vn.company.sso.management.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class OutboxService {

    private final OutboxEventRepository outboxEventRepository;
    private final EventDeliveryRepository eventDeliveryRepository;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public OutboxService(
            OutboxEventRepository outboxEventRepository,
            EventDeliveryRepository eventDeliveryRepository,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper
    ) {
        this.outboxEventRepository = Objects.requireNonNull(outboxEventRepository);
        this.eventDeliveryRepository = Objects.requireNonNull(eventDeliveryRepository);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Transactional
    public OutboxEventEntity enqueueEvent(
            UUID tenantId,
            String tenantSlug,
            String issuer,
            String subject,
            String eventType,
            long eventVersion,
            Map<String, Object> payload
    ) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(tenantSlug, "tenantSlug must not be null");
        Objects.requireNonNull(issuer, "issuer must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");

        Instant now = Instant.now();
        String eventId = "evt-" + UUID.randomUUID();
        String payloadJson = serializePayload(payload);

        OutboxEventEntity event = new OutboxEventEntity(
                UUID.randomUUID(),
                eventId,
                tenantId,
                tenantSlug,
                issuer,
                subject,
                eventType,
                eventVersion,
                payloadJson,
                "PENDING",
                0,
                now,
                now,
                now
        );
        OutboxEventEntity saved = outboxEventRepository.saveAndFlush(event);

        List<UUID> targetAppIds = jdbcTemplate.query(
                "SELECT id FROM applications WHERE tenant_id = ? AND status IN ('ACTIVE', 'PILOT')",
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                tenantId
        );

        for (UUID appId : targetAppIds) {
            if (appId == null) {
                continue;
            }
            EventDeliveryEntity delivery = new EventDeliveryEntity(
                    UUID.randomUUID(),
                    eventId,
                    appId,
                    "PENDING",
                    null,
                    0,
                    now,
                    now
            );
            eventDeliveryRepository.save(delivery);
        }
        eventDeliveryRepository.flush();
        return saved;
    }

    @Transactional(readOnly = true)
    public long nextEventVersionForSubject(String issuer, String subject, long floorVersion) {
        Objects.requireNonNull(issuer, "issuer must not be null");
        long maxExisting = (subject != null)
                ? outboxEventRepository.findMaxEventVersionByIssuerAndSubject(issuer, subject)
                : 0L;
        return Math.max(maxExisting, floorVersion) + 1L;
    }

    @Transactional(readOnly = true)
    public boolean areAllDeliveriesAcked(String eventId) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        return eventDeliveryRepository.countByEventIdAndStatusNot(eventId, "ACKED") == 0;
    }

    @Transactional(readOnly = true)
    public List<OutboxEventEntity> listOutboxEvents(UUID tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        return outboxEventRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
    }

    @Transactional(readOnly = true)
    public List<EventDeliveryEntity> listDeliveries(String eventId) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        return eventDeliveryRepository.findByEventIdOrderByCreatedAtAsc(eventId);
    }

    private String serializePayload(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload != null ? payload : Map.of());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize outbox payload", e);
        }
    }
}
