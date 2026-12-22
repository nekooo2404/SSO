package vn.company.sso.management.governance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequestEntity, UUID> {

    Optional<ApprovalRequestEntity> findByOperationId(String operationId);

    List<ApprovalRequestEntity> findAllByOrderByCreatedAtDesc();

    List<ApprovalRequestEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<ApprovalRequestEntity> findByStatusOrderByCreatedAtDesc(ApprovalStatus status);

    long countByStatus(ApprovalStatus status);

    long countByTenantIdAndStatus(UUID tenantId, ApprovalStatus status);
}
