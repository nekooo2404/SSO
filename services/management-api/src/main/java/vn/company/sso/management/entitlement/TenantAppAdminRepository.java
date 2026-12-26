package vn.company.sso.management.entitlement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TenantAppAdminRepository extends JpaRepository<TenantAppAdminEntity, UUID> {

    List<TenantAppAdminEntity> findByTenantIdAndActiveTrueOrderByProductCodeAscCreatedAtAsc(UUID tenantId);

    List<TenantAppAdminEntity> findByTenantIdAndProductCodeAndActiveTrue(UUID tenantId, String productCode);

    List<TenantAppAdminEntity> findByTenantIdAndProductCode(UUID tenantId, String productCode);

    Optional<TenantAppAdminEntity> findByTenantIdAndProductCodeAndIdentityId(
            UUID tenantId,
            String productCode,
            UUID identityId
    );
}
