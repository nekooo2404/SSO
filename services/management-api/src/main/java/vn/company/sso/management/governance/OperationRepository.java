package vn.company.sso.management.governance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OperationRepository extends JpaRepository<OperationEntity, String> {

    List<OperationEntity> findByStatusAndNextRetryAtLessThanEqual(String status, Instant now);

    List<OperationEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
}
