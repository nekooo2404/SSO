package vn.company.sso.management.tenant;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TenantRepository extends JpaRepository<TenantEntity, UUID> {

    Optional<TenantEntity> findBySlug(String slug);

    boolean existsBySlug(String slug);

    List<TenantEntity> findAllByOrderByCreatedAtDesc();

    List<TenantEntity> findByStatusOrderByDisplayNameAsc(TenantStatus status);

    long countByStatus(TenantStatus status);

    long countByStatusNot(TenantStatus status);
}
