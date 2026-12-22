package vn.company.sso.management.outbox;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEventEntity, UUID> {

    Optional<OutboxEventEntity> findByEventId(String eventId);

    List<OutboxEventEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<OutboxEventEntity> findByTenantIdAndEventTypeOrderByCreatedAtDesc(UUID tenantId, String eventType);
}
