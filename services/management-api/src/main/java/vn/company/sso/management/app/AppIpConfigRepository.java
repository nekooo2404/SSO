package vn.company.sso.management.app;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AppIpConfigRepository extends JpaRepository<AppIpConfigEntity, UUID> {

    List<AppIpConfigEntity> findByApplicationIdOrderByConfigVersionDesc(UUID applicationId);

    List<AppIpConfigEntity> findByApplicationIdInOrderByConfigVersionDesc(Collection<UUID> applicationIds);

    Optional<AppIpConfigEntity> findTopByApplicationIdOrderByConfigVersionDesc(UUID applicationId);

    List<AppIpConfigEntity> findByApplicationIdAndStatus(UUID applicationId, IpConfigStatus status);

    void deleteByApplicationId(UUID applicationId);
}
