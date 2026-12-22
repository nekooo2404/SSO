package vn.company.sso.crm.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CrmGrantRequestRepository extends JpaRepository<CrmGrantRequestEntity, UUID> {

    List<CrmGrantRequestEntity> findByLocalUserIdOrderByCreatedAtDesc(UUID localUserId);
}
