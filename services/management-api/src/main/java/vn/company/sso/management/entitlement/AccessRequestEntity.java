package vn.company.sso.management.entitlement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "access_requests")
public class AccessRequestEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    /** USER_FEATURE_ACCESS (to Company Owner/App Admin) or TENANT_PACKAGE_UPGRADE (to Global Admin) */
    @Column(name = "request_scope", nullable = false, length = 32)
    private String requestScope;

    @Column(name = "requester_identity_id")
    private UUID requesterIdentityId;

    @Column(name = "requester_email", nullable = false, length = 255)
    private String requesterEmail;

    @Column(name = "requester_name", length = 255)
    private String requesterName;

    @Column(name = "product_code", nullable = false, length = 64)
    private String productCode;

    @Column(name = "module_code", length = 64)
    private String moduleCode;

    @Column(name = "feature_code", length = 128)
    private String featureCode;

    @Column(name = "reason", columnDefinition = "TEXT")
    private String reason;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "decided_by_sub", length = 255)
    private String decidedBySub;

    @Column(name = "decision_note", columnDefinition = "TEXT")
    private String decisionNote;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AccessRequestEntity() {
    }

    public AccessRequestEntity(
            UUID id,
            UUID tenantId,
            String requestScope,
            UUID requesterIdentityId,
            String requesterEmail,
            String requesterName,
            String productCode,
            String moduleCode,
            String featureCode,
            String reason,
            String status,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.requestScope = requestScope;
        this.requesterIdentityId = requesterIdentityId;
        this.requesterEmail = requesterEmail;
        this.requesterName = requesterName;
        this.productCode = productCode;
        this.moduleCode = moduleCode;
        this.featureCode = featureCode;
        this.reason = reason;
        this.status = status;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getRequestScope() {
        return requestScope;
    }

    public UUID getRequesterIdentityId() {
        return requesterIdentityId;
    }

    public String getRequesterEmail() {
        return requesterEmail;
    }

    public String getRequesterName() {
        return requesterName;
    }

    public String getProductCode() {
        return productCode;
    }

    public String getModuleCode() {
        return moduleCode;
    }

    public String getFeatureCode() {
        return featureCode;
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

    public String getDecidedBySub() {
        return decidedBySub;
    }

    public void setDecidedBySub(String decidedBySub) {
        this.decidedBySub = decidedBySub;
    }

    public String getDecisionNote() {
        return decisionNote;
    }

    public void setDecisionNote(String decisionNote) {
        this.decisionNote = decisionNote;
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
