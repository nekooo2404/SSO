package vn.company.sso.management.outbox;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EventDeliveryRepository extends JpaRepository<EventDeliveryEntity, UUID> {

    List<EventDeliveryEntity> findByEventIdOrderByCreatedAtAsc(String eventId);

    long countByEventIdAndStatusNot(String eventId, String status);

    Optional<EventDeliveryEntity> findByEventIdAndApplicationId(String eventId, UUID applicationId);
}
