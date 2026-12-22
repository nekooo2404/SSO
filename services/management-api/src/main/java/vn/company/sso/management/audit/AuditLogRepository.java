package vn.company.sso.management.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLogEntity, UUID> {

    List<AuditLogEntity> findByCorrelationIdOrderByCreatedAtDesc(String correlationId);

    List<AuditLogEntity> findByOperationIdOrderByCreatedAtDesc(String operationId);

    List<AuditLogEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<AuditLogEntity> findAllByOrderByCreatedAtDesc();

    List<AuditLogEntity> findByTenantIdAndOperationIdOrderByCreatedAtDesc(UUID tenantId, String operationId);

    List<AuditLogEntity> findByTenantIdAndCorrelationIdOrderByCreatedAtDesc(UUID tenantId, String correlationId);
}
