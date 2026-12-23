package vn.company.sso.management.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEventEntity, UUID> {

    Optional<OutboxEventEntity> findByEventId(String eventId);

    List<OutboxEventEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<OutboxEventEntity> findByTenantIdAndEventTypeOrderByCreatedAtDesc(UUID tenantId, String eventType);

    List<OutboxEventEntity> findAllByOrderByCreatedAtDesc();

    long countByStatus(String status);

    long countByStatusIn(Collection<String> statuses);

    long countByTenantIdAndStatus(UUID tenantId, String status);

    @Query("SELECT COALESCE(MAX(e.eventVersion), 0) FROM OutboxEventEntity e WHERE e.issuer = :issuer AND e.subject = :subject")
    long findMaxEventVersionByIssuerAndSubject(@Param("issuer") String issuer, @Param("subject") String subject);
}
