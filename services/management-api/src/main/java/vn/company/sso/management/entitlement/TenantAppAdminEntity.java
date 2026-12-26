package vn.company.sso.management.entitlement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenant_app_admins")
public class TenantAppAdminEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "product_code", nullable = false, updatable = false, length = 64)
    private String productCode;

    @Column(name = "identity_id", nullable = false, updatable = false)
    private UUID identityId;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "auto_inherited", nullable = false)
    private boolean autoInherited;

    @Column(name = "granted_by_sub", length = 255)
    private String grantedBySub;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TenantAppAdminEntity() {
    }

    public TenantAppAdminEntity(
            UUID id,
            UUID tenantId,
            String productCode,
            UUID identityId,
            boolean active,
            boolean autoInherited,
            String grantedBySub,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.productCode = productCode;
        this.identityId = identityId;
        this.active = active;
        this.autoInherited = autoInherited;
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

    public UUID getIdentityId() {
        return identityId;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean isAutoInherited() {
        return autoInherited;
    }

    public void setAutoInherited(boolean autoInherited) {
        this.autoInherited = autoInherited;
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
