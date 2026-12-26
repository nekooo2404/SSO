package vn.company.sso.management.entitlement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenant_entitlements")
public class TenantEntitlementEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "product_code", nullable = false, updatable = false, length = 64)
    private String productCode;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "enabled_modules_json", nullable = false, columnDefinition = "TEXT")
    private String enabledModulesJson;

    @Column(name = "enabled_features_json", nullable = false, columnDefinition = "TEXT")
    private String enabledFeaturesJson;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "granted_by_sub", length = 255)
    private String grantedBySub;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TenantEntitlementEntity() {
    }

    public TenantEntitlementEntity(
            UUID id,
            UUID tenantId,
            String productCode,
            boolean enabled,
            String enabledModulesJson,
            String enabledFeaturesJson,
            String grantedBySub,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.productCode = productCode;
        this.enabled = enabled;
        this.enabledModulesJson = enabledModulesJson;
        this.enabledFeaturesJson = enabledFeaturesJson;
        this.grantedBySub = grantedBySub;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getProductCode() {
        return productCode;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getEnabledModulesJson() {
        return enabledModulesJson;
    }

    public void setEnabledModulesJson(String enabledModulesJson) {
        this.enabledModulesJson = enabledModulesJson;
    }

    public String getEnabledFeaturesJson() {
        return enabledFeaturesJson;
    }

    public void setEnabledFeaturesJson(String enabledFeaturesJson) {
        this.enabledFeaturesJson = enabledFeaturesJson;
    }

    public Long getVersion() {
        return version;
    }

    public String getGrantedBySub() {
        return grantedBySub;
    }

    public void setGrantedBySub(String grantedBySub) {
        this.grantedBySub = grantedBySub;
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
