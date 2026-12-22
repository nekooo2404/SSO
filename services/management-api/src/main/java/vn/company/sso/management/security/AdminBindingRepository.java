package vn.company.sso.management.security;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdminBindingRepository extends JpaRepository<AdminBindingEntity, UUID> {

    Optional<AdminBindingEntity> findByIssuerAndSubjectAndActiveTrue(String issuer, String subject);

    List<AdminBindingEntity> findAllByIssuerAndSubjectAndActiveTrue(String issuer, String subject);

    long countByTenantIdAndRoleAndActiveTrue(UUID tenantId, AdminRole role);

    List<AdminBindingEntity> findByTenantIdAndActiveTrue(UUID tenantId);
}
