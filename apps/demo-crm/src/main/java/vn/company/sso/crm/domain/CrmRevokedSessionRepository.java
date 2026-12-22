package vn.company.sso.crm.domain;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CrmRevokedSessionRepository extends JpaRepository<CrmRevokedSessionEntity, String> {
}
