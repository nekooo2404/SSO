package vn.company.sso.management.identity;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IdentityRecordRepository extends JpaRepository<IdentityRecordEntity, UUID> {

    Optional<IdentityRecordEntity> findByTenantIdAndEmployeeCode(UUID tenantId, String employeeCode);

    Optional<IdentityRecordEntity> findByTenantIdAndEmailIgnoreCase(UUID tenantId, String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM IdentityRecordEntity i WHERE i.tenantId = :tenantId AND i.employeeCode = :employeeCode")
    Optional<IdentityRecordEntity> findByTenantIdAndEmployeeCodeForUpdate(
            @Param("tenantId") UUID tenantId,
            @Param("employeeCode") String employeeCode
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM IdentityRecordEntity i WHERE i.id = :id")
    Optional<IdentityRecordEntity> findByIdForUpdate(@Param("id") UUID id);

    boolean existsByTenantIdAndEmployeeCode(UUID tenantId, String employeeCode);

    boolean existsByTenantIdAndEmployeeCodeIgnoreCase(UUID tenantId, String employeeCode);

    boolean existsByTenantIdAndEmailIgnoreCase(UUID tenantId, String email);

    Optional<IdentityRecordEntity> findByIssuerAndSubject(String issuer, String subject);

    List<IdentityRecordEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<IdentityRecordEntity> findAllByOrderByCreatedAtDesc();

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE IdentityRecordEntity i SET i.issuer = :newIssuer WHERE i.tenantId = :tenantId AND i.issuer = :oldIssuer")
    int updateIssuerByTenantId(
            @Param("tenantId") UUID tenantId,
            @Param("oldIssuer") String oldIssuer,
            @Param("newIssuer") String newIssuer
    );
}
