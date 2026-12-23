package vn.company.sso.management.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EventDeliveryRepository extends JpaRepository<EventDeliveryEntity, UUID> {

    List<EventDeliveryEntity> findByEventIdOrderByCreatedAtAsc(String eventId);

    List<EventDeliveryEntity> findByEventIdInOrderByCreatedAtAsc(Collection<String> eventIds);

    long countByEventIdAndStatusNot(String eventId, String status);

    Optional<EventDeliveryEntity> findByEventIdAndApplicationId(String eventId, UUID applicationId);

    long countByStatus(String status);

    long countByStatusIn(Collection<String> statuses);

    @Query("SELECT MIN(d.createdAt) FROM EventDeliveryEntity d WHERE d.status = :status")
    Optional<Instant> findOldestCreatedAtByStatus(@Param("status") String status);

    @Query("SELECT COUNT(d) FROM EventDeliveryEntity d JOIN OutboxEventEntity e ON d.eventId = e.eventId "
            + "WHERE e.tenantId = :tenantId AND d.status = :status")
    long countByTenantIdAndStatus(@Param("tenantId") UUID tenantId, @Param("status") String status);

    @Query("SELECT COUNT(d) FROM EventDeliveryEntity d JOIN OutboxEventEntity e ON d.eventId = e.eventId "
            + "WHERE e.tenantId = :tenantId AND d.status IN :statuses")
    long countByTenantIdAndStatusIn(@Param("tenantId") UUID tenantId, @Param("statuses") Collection<String> statuses);
}
