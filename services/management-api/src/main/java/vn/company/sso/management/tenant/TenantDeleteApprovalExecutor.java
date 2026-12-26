package vn.company.sso.management.tenant;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.governance.ActionType;
import vn.company.sso.management.governance.ApprovalActionExecutor;
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.governance.OperationEntity;
import vn.company.sso.management.governance.OperationRepository;
import vn.company.sso.management.keycloak.KeycloakOperationException;
import vn.company.sso.management.keycloak.KeycloakProperties;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.CorrelationIdFilter;

import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class TenantDeleteApprovalExecutor implements ApprovalActionExecutor {

    private final TenantRepository tenantRepository;
    private final Map<IsolationMode, TenantProvisioner> provisionersByMode;
    private final OutboxService outboxService;
    private final OperationRepository operationRepository;
    private final AuditService auditService;
    private final KeycloakProperties keycloakProperties;
    private final TransactionTemplate transactionTemplate;

    public TenantDeleteApprovalExecutor(
            TenantRepository tenantRepository,
            List<TenantProvisioner> provisioners,
            OutboxService outboxService,
            OperationRepository operationRepository,
            AuditService auditService,
            KeycloakProperties keycloakProperties,
            PlatformTransactionManager transactionManager
    ) {
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.operationRepository = Objects.requireNonNull(operationRepository);
        this.auditService = Objects.requireNonNull(auditService);
        this.keycloakProperties = Objects.requireNonNull(keycloakProperties);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.provisionersByMode = new EnumMap<>(IsolationMode.class);
        if (provisioners != null) {
            for (TenantProvisioner provisioner : provisioners) {
                this.provisionersByMode.put(provisioner.supportedMode(), provisioner);
            }
        }
    }

    @Override
    public ActionType supportedAction() {
        return ActionType.TENANT_DELETE;
    }

    @Override
    public void execute(ApprovalRequestEntity request, AdminPrincipal actor) {
        executeWithOutcome(request, actor);
    }

    @Override
    public ApprovalStatus executeWithOutcome(ApprovalRequestEntity request, AdminPrincipal actor) {
        TenantEntity tenant = tenantRepository.findById(request.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + request.getTenantId()));

        if (tenant.isLegalHold()) {
            throw new ConflictException("LEGAL_HOLD: Tenant " + tenant.getSlug() + " is under legal hold");
        }
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            String reason = "Tenant " + tenant.getSlug()
                    + " cannot be decommissioned from status=" + tenant.getStatus();
            String correlationId = CorrelationIdFilter.currentCorrelationId();
            transactionTemplate.executeWithoutResult(status ->
                    upsertOperation(request, "FAILED", 1, reason, null, correlationId, Instant.now())
            );
            throw new ConflictException(reason);
        }

        TenantProvisioner provisioner = provisionersByMode.get(tenant.getIsolationMode());
        if (provisioner == null) {
            throw new IllegalStateException("No TenantProvisioner registered for " + tenant.getIsolationMode());
        }

        String correlationId = CorrelationIdFilter.currentCorrelationId();
        try {
            provisioner.disable(tenant);

            OutboxEventEntity outboxEvent = transactionTemplate.execute(status -> {
                Instant now = Instant.now();
                TenantEntity managed = tenantRepository.findById(tenant.getId())
                        .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenant.getId()));
                managed.setStatus(TenantStatus.DECOMMISSIONING);
                managed.setUpdatedAt(now);
                tenantRepository.saveAndFlush(managed);

                Map<String, Object> eventPayload = new LinkedHashMap<>();
                eventPayload.put("tenantId", managed.getId().toString());
                eventPayload.put("tenantSlug", managed.getSlug());
                eventPayload.put("issuer", managed.getIssuerUrl());
                eventPayload.put("operationId", request.getOperationId());
                eventPayload.put("reason", "tenant_decommission");

                OutboxEventEntity enqueued = outboxService.enqueueEvent(
                        managed.getId(),
                        managed.getSlug(),
                        managed.getIssuerUrl(),
                        null,
                        "TENANT_DISABLED",
                        managed.getVersion() != null ? managed.getVersion() + 1 : 1L,
                        eventPayload
                );

                upsertOperation(request, "SUCCEEDED", 1, null, null, correlationId, now);
                return enqueued;
            });

            auditService.record(new AuditRecordCmd(
                    correlationId,
                    request.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    tenant.getId(),
                    ActionType.TENANT_DELETE.name(),
                    "TENANT",
                    tenant.getId().toString(),
                    "DECOMMISSIONING",
                    "{\"slug\":\"" + tenant.getSlug() + "\",\"eventId\":\""
                            + (outboxEvent != null ? outboxEvent.getEventId() : "") + "\"}"
            ));
            return ApprovalStatus.EXECUTED;
        } catch (KeycloakOperationException ex) {
            if (ex.isRetryable()) {
                transactionTemplate.executeWithoutResult(status -> {
                    Instant now = Instant.now();
                    long backoff = keycloakProperties.getReconcileBackoffSeconds();
                    Instant nextRetry = backoff > 0 ? now.plusSeconds(backoff) : now.minusMillis(1);
                    upsertOperation(request, "PENDING_RECONCILE", 1, ex.getMessage(), nextRetry, correlationId, now);
                });

                auditService.record(new AuditRecordCmd(
                        correlationId,
                        request.getOperationId(),
                        actor.issuer(),
                        actor.subject(),
                        tenant.getId(),
                        ActionType.TENANT_DELETE.name(),
                        "TENANT",
                        tenant.getId().toString(),
                        "PENDING_RECONCILE",
                        "{\"slug\":\"" + tenant.getSlug() + "\",\"httpStatus\":" + ex.getHttpStatus() + "}"
                ));
                return ApprovalStatus.PENDING_RECONCILE;
            }
            transactionTemplate.executeWithoutResult(status ->
                    upsertOperation(request, "FAILED", 1, ex.getMessage(), null, correlationId, Instant.now())
            );
            throw ex;
        }
    }

    private void upsertOperation(
            ApprovalRequestEntity request,
            String status,
            int attempts,
            String lastError,
            Instant nextRetryAt,
            String correlationId,
            Instant now
    ) {
        OperationEntity op = operationRepository.findById(request.getOperationId())
                .orElseGet(() -> new OperationEntity(
                        request.getOperationId(),
                        ActionType.TENANT_DELETE.name(),
                        request.getTenantId(),
                        request.getTargetId(),
                        status,
                        attempts,
                        keycloakProperties.getReconcileMaxAttempts(),
                        request.getPayloadJson(),
                        correlationId,
                        now,
                        now
                ));
        op.setStatus(status);
        op.setAttempts(attempts);
        op.setLastError(lastError);
        op.setNextRetryAt(nextRetryAt);
        op.setUpdatedAt(now);
        operationRepository.saveAndFlush(op);
    }
}
