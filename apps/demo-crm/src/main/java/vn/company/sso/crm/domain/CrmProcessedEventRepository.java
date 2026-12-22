package vn.company.sso.crm.domain;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CrmProcessedEventRepository extends JpaRepository<CrmProcessedEventEntity, String> {
}
