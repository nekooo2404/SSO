package vn.company.sso.management.entitlement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "product_catalog")
public class ProductCatalogEntity {

    @Id
    @Column(name = "product_code", nullable = false, length = 64)
    private String productCode;

    @Column(name = "display_name", nullable = false, length = 255)
    private String displayName;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "modules_json", nullable = false, columnDefinition = "TEXT")
    private String modulesJson;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ProductCatalogEntity() {
    }

    public ProductCatalogEntity(
            String productCode,
            String displayName,
            String description,
            String modulesJson,
            boolean active,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.productCode = productCode;
        this.displayName = displayName;
        this.description = description;
        this.modulesJson = modulesJson;
        this.active = active;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public String getProductCode() {
        return productCode;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getModulesJson() {
        return modulesJson;
    }

    public void setModulesJson(String modulesJson) {
        this.modulesJson = modulesJson;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
