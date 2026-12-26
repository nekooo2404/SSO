package vn.company.sso.management.entitlement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AccessRequestRepository extends JpaRepository<AccessRequestEntity, UUID> {

    List<AccessRequestEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<AccessRequestEntity> findByRequestScopeOrderByCreatedAtDesc(String requestScope);

    List<AccessRequestEntity> findAllByOrderByCreatedAtDesc();

    long countByTenantIdAndStatus(UUID tenantId, String status);

    long countByRequestScopeAndStatus(String requestScope, String status);
}
