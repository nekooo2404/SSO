package vn.company.sso.management.entitlement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TenantEntitlementRepository extends JpaRepository<TenantEntitlementEntity, UUID> {

    List<TenantEntitlementEntity> findByTenantIdOrderByProductCodeAsc(UUID tenantId);

    List<TenantEntitlementEntity> findByTenantIdAndEnabledTrueOrderByProductCodeAsc(UUID tenantId);

    Optional<TenantEntitlementEntity> findByTenantIdAndProductCode(UUID tenantId, String productCode);
}
