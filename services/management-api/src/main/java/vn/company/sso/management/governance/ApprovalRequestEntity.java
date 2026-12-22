package vn.company.sso.management.governance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "approval_requests")
public class ApprovalRequestEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "operation_id", nullable = false, unique = true, length = 128)
    private String operationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 64)
    private ActionType actionType;

    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "target_id", length = 128)
    private String targetId;

    @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT")
    private String payloadJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ApprovalStatus status;

    @Column(name = "requester_iss", nullable = false, length = 512)
    private String requesterIss;

    @Column(name = "requester_sub", nullable = false, length = 255)
    private String requesterSub;

    @Column(name = "approver_iss", length = 512)
    private String approverIss;

    @Column(name = "approver_sub", length = 255)
    private String approverSub;

    @Column(name = "decision_reason", columnDefinition = "TEXT")
    private String decisionReason;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ApprovalRequestEntity() {
    }

    public ApprovalRequestEntity(
            UUID id,
            String operationId,
            ActionType actionType,
            UUID tenantId,
            String targetId,
            String payloadJson,
            ApprovalStatus status,
            String requesterIss,
            String requesterSub,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.operationId = operationId;
        this.actionType = actionType;
        this.tenantId = tenantId;
        this.targetId = targetId;
        this.payloadJson = payloadJson;
        this.status = status;
        this.requesterIss = requesterIss;
        this.requesterSub = requesterSub;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public String getOperationId() {
        return operationId;
    }

    public ActionType getActionType() {
        return actionType;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getTargetId() {
        return targetId;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public ApprovalStatus getStatus() {
        return status;
    }

    public void setStatus(ApprovalStatus status) {
        this.status = status;
    }

    public String getRequesterIss() {
        return requesterIss;
    }

    public String getRequesterSub() {
        return requesterSub;
    }

    public String getApproverIss() {
        return approverIss;
    }

    public void setApproverIss(String approverIss) {
        this.approverIss = approverIss;
    }

    public String getApproverSub() {
        return approverSub;
    }

    public void setApproverSub(String approverSub) {
        this.approverSub = approverSub;
    }

    public String getDecisionReason() {
        return decisionReason;
    }

    public void setDecisionReason(String decisionReason) {
        this.decisionReason = decisionReason;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Long getVersion() {
        return version;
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
