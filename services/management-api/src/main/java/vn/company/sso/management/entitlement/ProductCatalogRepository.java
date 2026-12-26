package vn.company.sso.management.entitlement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProductCatalogRepository extends JpaRepository<ProductCatalogEntity, String> {

    List<ProductCatalogEntity> findAllByOrderByProductCodeAsc();

    List<ProductCatalogEntity> findByActiveTrueOrderByProductCodeAsc();
}
