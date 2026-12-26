package vn.company.sso.management.coordination;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "scheduler_leases")
public class SchedulerLeaseEntity {

    @Id
    @Column(name = "lease_key", length = 128)
    private String leaseKey;

    @Column(name = "owner_id", nullable = false, length = 128)
    private String ownerId;

    @Column(name = "acquired_at", nullable = false)
    private Instant acquiredAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SchedulerLeaseEntity() {
    }

    public SchedulerLeaseEntity(String leaseKey, String ownerId, Instant acquiredAt, Instant expiresAt, Instant updatedAt) {
        this.leaseKey = leaseKey;
        this.ownerId = ownerId;
        this.acquiredAt = acquiredAt;
        this.expiresAt = expiresAt;
        this.updatedAt = updatedAt;
    }

    public String getLeaseKey() {
        return leaseKey;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public Instant getAcquiredAt() {
        return acquiredAt;
    }

    public void setAcquiredAt(Instant acquiredAt) {
        this.acquiredAt = acquiredAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
