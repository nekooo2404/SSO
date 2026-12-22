package vn.company.sso.management.identity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IdentityRecordRepository extends JpaRepository<IdentityRecordEntity, UUID> {

    Optional<IdentityRecordEntity> findByTenantIdAndEmployeeCode(UUID tenantId, String employeeCode);

    boolean existsByTenantIdAndEmployeeCode(UUID tenantId, String employeeCode);

    Optional<IdentityRecordEntity> findByIssuerAndSubject(String issuer, String subject);

    List<IdentityRecordEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<IdentityRecordEntity> findAllByOrderByCreatedAtDesc();
}
