package vn.company.sso.management.silo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SiloDeploymentRepository extends JpaRepository<SiloDeploymentEntity, UUID> {

    Optional<SiloDeploymentEntity> findByTenantId(UUID tenantId);

    Optional<SiloDeploymentEntity> findByTenantSlug(String tenantSlug);

    List<SiloDeploymentEntity> findAllByOrderByCreatedAtAsc();
}
