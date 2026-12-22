package vn.company.sso.management.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "audit_logs")
public class AuditLogEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "operation_id", length = 128)
    private String operationId;

    @Column(name = "actor_iss", length = 512)
    private String actorIss;

    @Column(name = "actor_sub", length = 255)
    private String actorSub;

    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "action", nullable = false, length = 64)
    private String action;

    @Column(name = "target_type", nullable = false, length = 64)
    private String targetType;

    @Column(name = "target_id", length = 128)
    private String targetId;

    @Column(name = "outcome", nullable = false, length = 32)
    private String outcome;

    @Column(name = "details_json", columnDefinition = "TEXT")
    private String detailsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditLogEntity() {
    }

    public AuditLogEntity(
            UUID id,
            String correlationId,
            String operationId,
            String actorIss,
            String actorSub,
            UUID tenantId,
            String action,
            String targetType,
            String targetId,
            String outcome,
            String detailsJson,
            Instant createdAt
    ) {
        this.id = id;
        this.correlationId = correlationId;
        this.operationId = operationId;
        this.actorIss = actorIss;
        this.actorSub = actorSub;
        this.tenantId = tenantId;
        this.action = action;
        this.targetType = targetType;
        this.targetId = targetId;
        this.outcome = outcome;
        this.detailsJson = detailsJson;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public String getOperationId() {
        return operationId;
    }

    public String getActorIss() {
        return actorIss;
    }

    public String getActorSub() {
        return actorSub;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getAction() {
        return action;
    }

    public String getTargetType() {
        return targetType;
    }

    public String getTargetId() {
        return targetId;
    }

    public String getOutcome() {
        return outcome;
    }

    public String getDetailsJson() {
        return detailsJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
