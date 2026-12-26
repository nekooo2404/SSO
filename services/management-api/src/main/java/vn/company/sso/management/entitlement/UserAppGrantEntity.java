package vn.company.sso.management.entitlement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_app_grants")
public class UserAppGrantEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "identity_id", nullable = false, updatable = false)
    private UUID identityId;

    @Column(name = "product_code", nullable = false, updatable = false, length = 64)
    private String productCode;

    @Column(name = "app_role", nullable = false, length = 64)
    private String appRole;

    @Column(name = "granted_modules_json", nullable = false, columnDefinition = "TEXT")
    private String grantedModulesJson;

    @Column(name = "granted_features_json", nullable = false, columnDefinition = "TEXT")
    private String grantedFeaturesJson;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "updated_by_sub", length = 255)
    private String updatedBySub;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserAppGrantEntity() {
    }

    public UserAppGrantEntity(
            UUID id,
            UUID tenantId,
            UUID identityId,
            String productCode,
            String appRole,
            String grantedModulesJson,
            String grantedFeaturesJson,
            boolean active,
            String updatedBySub,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.identityId = identityId;
        this.productCode = productCode;
        this.appRole = appRole;
        this.grantedModulesJson = grantedModulesJson;
        this.grantedFeaturesJson = grantedFeaturesJson;
        this.active = active;
        this.updatedBySub = updatedBySub;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getIdentityId() {
        return identityId;
    }

    public String getProductCode() {
        return productCode;
    }

    public String getAppRole() {
        return appRole;
    }

    public void setAppRole(String appRole) {
        this.appRole = appRole;
    }

    public String getGrantedModulesJson() {
        return grantedModulesJson;
    }

    public void setGrantedModulesJson(String grantedModulesJson) {
        this.grantedModulesJson = grantedModulesJson;
    }

    public String getGrantedFeaturesJson() {
        return grantedFeaturesJson;
    }

    public void setGrantedFeaturesJson(String grantedFeaturesJson) {
        this.grantedFeaturesJson = grantedFeaturesJson;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public Long getVersion() {
        return version;
    }

    public String getUpdatedBySub() {
        return updatedBySub;
    }

    public void setUpdatedBySub(String updatedBySub) {
        this.updatedBySub = updatedBySub;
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
