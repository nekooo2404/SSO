package vn.company.sso.crm.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CrmGrantRepository extends JpaRepository<CrmGrantEntity, UUID> {

    List<CrmGrantEntity> findByLocalUserId(UUID localUserId);
}
