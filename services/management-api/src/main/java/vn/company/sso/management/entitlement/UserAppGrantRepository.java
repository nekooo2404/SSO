package vn.company.sso.management.entitlement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserAppGrantRepository extends JpaRepository<UserAppGrantEntity, UUID> {

    List<UserAppGrantEntity> findByTenantIdAndActiveTrueOrderByProductCodeAsc(UUID tenantId);

    List<UserAppGrantEntity> findByTenantIdAndProductCodeAndActiveTrue(UUID tenantId, String productCode);

    List<UserAppGrantEntity> findByTenantIdAndIdentityIdOrderByProductCodeAsc(UUID tenantId, UUID identityId);

    Optional<UserAppGrantEntity> findByTenantIdAndIdentityIdAndProductCode(
            UUID tenantId,
            UUID identityId,
            String productCode
    );
}
