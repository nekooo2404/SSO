package vn.company.sso.management.app;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApplicationRepository extends JpaRepository<ApplicationEntity, UUID> {

    Optional<ApplicationEntity> findByClientId(String clientId);

    boolean existsByClientId(String clientId);

    boolean existsByTenantIdAndAppCodeAndEnvironment(UUID tenantId, String appCode, String environment);

    List<ApplicationEntity> findAllByOrderByCreatedAtDesc();

    List<ApplicationEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    long countByStatus(AppStatus status);

    long countByTenantIdAndStatus(UUID tenantId, AppStatus status);

    long countByStatusIn(Collection<AppStatus> statuses);

    long countByTenantIdAndStatusIn(UUID tenantId, Collection<AppStatus> statuses);

    long countByStatusNot(AppStatus status);

    long countByTenantIdAndStatusNot(UUID tenantId, AppStatus status);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ApplicationEntity a SET a.secretHandedOff = true, a.version = a.version + 1, a.updatedAt = :now "
            + "WHERE a.id = :id AND a.secretHandedOff = false")
    int markSecretHandedOffIfUnclaimed(@Param("id") UUID id, @Param("now") Instant now);
}
