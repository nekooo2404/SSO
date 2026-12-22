package vn.company.sso.crm.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CrmLocalUserRepository extends JpaRepository<CrmLocalUserEntity, UUID> {

    Optional<CrmLocalUserEntity> findByIssuerAndSubject(String issuer, String subject);

    List<CrmLocalUserEntity> findByTenantSlug(String tenantSlug);

    List<CrmLocalUserEntity> findByIssuer(String issuer);
}
