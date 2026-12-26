package vn.company.sso.management.identity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TenantHrmConfigRepository extends JpaRepository<TenantHrmConfigEntity, UUID> {

    Optional<TenantHrmConfigEntity> findByTenantId(UUID tenantId);

    List<TenantHrmConfigEntity> findByEnabledTrueOrderByCreatedAtAsc();

    List<TenantHrmConfigEntity> findAllByOrderByCreatedAtAsc();
}
