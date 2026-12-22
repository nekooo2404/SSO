package vn.company.sso.crm.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CrmCustomerRepository extends JpaRepository<CrmCustomerEntity, UUID> {

    Optional<CrmCustomerEntity> findByCode(String code);

    List<CrmCustomerEntity> findAllByOrderByCodeAsc();
}
