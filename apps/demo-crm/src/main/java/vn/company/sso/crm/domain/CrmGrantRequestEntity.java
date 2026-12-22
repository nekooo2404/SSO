package vn.company.sso.crm.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "crm_grant_requests")
public class CrmGrantRequestEntity {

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

    @Column(name = "requested_valid_until", nullable = false)
    private Instant requestedValidUntil;

    @Column(name = "reason", columnDefinition = "TEXT")
    private String reason;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "decided_by", length = 255)
    private String decidedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CrmGrantRequestEntity() {
    }

    public CrmGrantRequestEntity(
            UUID id,
            UUID localUserId,
            String permission,
            String branch,
            BigDecimal maxAmount,
            Instant requestedValidUntil,
            String reason,
            String status,
            String decidedBy,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.localUserId = localUserId;
        this.permission = permission;
        this.branch = branch;
        this.maxAmount = maxAmount;
        this.requestedValidUntil = requestedValidUntil;
        this.reason = reason;
        this.status = status;
        this.decidedBy = decidedBy;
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

    public Instant getRequestedValidUntil() {
        return requestedValidUntil;
    }

    public String getReason() {
        return reason;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getDecidedBy() {
        return decidedBy;
    }

    public void setDecidedBy(String decidedBy) {
        this.decidedBy = decidedBy;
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
