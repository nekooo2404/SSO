package vn.company.sso.management.security;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdminBindingRepository extends JpaRepository<AdminBindingEntity, UUID> {

    Optional<AdminBindingEntity> findByIssuerAndSubjectAndActiveTrue(String issuer, String subject);

    List<AdminBindingEntity> findAllByIssuerAndSubjectAndActiveTrue(String issuer, String subject);

    long countByTenantIdAndRoleAndActiveTrue(UUID tenantId, AdminRole role);

    @Query("""
            SELECT COUNT(b) FROM AdminBindingEntity b
            WHERE b.tenantId = :tenantId
              AND b.role = vn.company.sso.management.security.AdminRole.TENANT_ADMIN
              AND b.active = true
              AND NOT (b.issuer = :issuer AND b.subject = :subject)
              AND NOT EXISTS (
                  SELECT 1 FROM IdentityRecordEntity i
                  WHERE i.issuer = b.issuer
                    AND i.subject = b.subject
                    AND i.status IN (
                        vn.company.sso.management.identity.IdentityStatus.DELETING,
                        vn.company.sso.management.identity.IdentityStatus.DELETED
                    )
              )
            """)
    long countOtherEffectiveActiveTenantAdmins(
            @Param("tenantId") UUID tenantId,
            @Param("issuer") String issuer,
            @Param("subject") String subject
    );

    List<AdminBindingEntity> findByTenantIdAndActiveTrue(UUID tenantId);

    List<AdminBindingEntity> findByRoleAndActiveTrue(AdminRole role);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE AdminBindingEntity b SET b.issuer = :newIssuer WHERE b.tenantId = :tenantId AND b.issuer = :oldIssuer")
    int updateIssuerByTenantId(
            @Param("tenantId") UUID tenantId,
            @Param("oldIssuer") String oldIssuer,
            @Param("newIssuer") String newIssuer
    );
}
