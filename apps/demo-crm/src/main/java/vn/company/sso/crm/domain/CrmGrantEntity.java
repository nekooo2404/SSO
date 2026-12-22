package vn.company.sso.crm.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "crm_grants")
public class CrmGrantEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "local_user_id", nullable = false)
    private UUID localUserId;

    @Column(name = "permission", nullable = false, length = 128)
    private String permission;

    @Column(name = "branch", length = 64)
    private String branch;

    @Column(name = "max_amount", precision = 19, scale = 2)
    private BigDecimal maxAmount;

    @Column(name = "valid_from", nullable = false)
    private Instant validFrom;

    @Column(name = "valid_until", nullable = false)
    private Instant validUntil;

    @Column(name = "revoked", nullable = false)
    private boolean revoked;

    @Column(name = "approved_by", length = 255)
    private String approvedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CrmGrantEntity() {
    }

    public CrmGrantEntity(
            UUID id,
            UUID localUserId,
            String permission,
            String branch,
            BigDecimal maxAmount,
            Instant validFrom,
            Instant validUntil,
            boolean revoked,
            String approvedBy,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.localUserId = localUserId;
        this.permission = permission;
        this.branch = branch;
        this.maxAmount = maxAmount;
        this.validFrom = validFrom;
        this.validUntil = validUntil;
        this.revoked = revoked;
        this.approvedBy = approvedBy;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getLocalUserId() {
        return localUserId;
    }

    public String getPermission() {
        return permission;
    }

    public String getBranch() {
        return branch;
    }

    public BigDecimal getMaxAmount() {
        return maxAmount;
    }

    public Instant getValidFrom() {
        return validFrom;
    }

    public Instant getValidUntil() {
        return validUntil;
    }

    public void setValidUntil(Instant validUntil) {
        this.validUntil = validUntil;
    }

    public boolean isRevoked() {
        return revoked;
    }

    public void setRevoked(boolean revoked) {
        this.revoked = revoked;
    }

    public String getApprovedBy() {
        return approvedBy;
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
