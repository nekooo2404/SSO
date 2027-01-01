package vn.company.sso.management.keycloak;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.coordination.SchedulerLeaseService;
import vn.company.sso.management.governance.ActionType;
import vn.company.sso.management.governance.ApprovalRequestRepository;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.governance.OperationEntity;
import vn.company.sso.management.governance.OperationRepository;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.tenant.IsolationMode;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantProvisioner;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class KeycloakReconciliationScheduler {

    private static final Logger log = LoggerFactory.getLogger(KeycloakReconciliationScheduler.class);
    private static final String STATUS_PENDING_RECONCILE = "PENDING_RECONCILE";

    private final OperationRepository operationRepository;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final TenantRepository tenantRepository;
    private final Map<IsolationMode, TenantProvisioner> provisionersByMode;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final KeycloakProperties keycloakProperties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final SchedulerLeaseService schedulerLeaseService;

    @Autowired
    public KeycloakReconciliationScheduler(
            OperationRepository operationRepository,
            ApprovalRequestRepository approvalRequestRepository,
            TenantRepository tenantRepository,
            List<TenantProvisioner> provisioners,
            KeycloakAdminGateway keycloakAdminGateway,
            OutboxService outboxService,
            AuditService auditService,
            KeycloakProperties keycloakProperties,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            SchedulerLeaseService schedulerLeaseService
    ) {
        this.operationRepository = Objects.requireNonNull(operationRepository);
        this.approvalRequestRepository = Objects.requireNonNull(approvalRequestRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.auditService = Objects.requireNonNull(auditService);
        this.keycloakProperties = Objects.requireNonNull(keycloakProperties);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.schedulerLeaseService = schedulerLeaseService;
        this.provisionersByMode = new EnumMap<>(IsolationMode.class);
        if (provisioners != null) {
            for (TenantProvisioner provisioner : provisioners) {
                this.provisionersByMode.put(provisioner.supportedMode(), provisioner);
            }
        }
    }

    public KeycloakReconciliationScheduler(
            OperationRepository operationRepository,
            ApprovalRequestRepository approvalRequestRepository,
            TenantRepository tenantRepository,
            List<TenantProvisioner> provisioners,
            KeycloakAdminGateway keycloakAdminGateway,
            OutboxService outboxService,
            AuditService auditService,
            KeycloakProperties keycloakProperties,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this(operationRepository, approvalRequestRepository, tenantRepository, provisioners,
                keycloakAdminGateway, outboxService, auditService, keycloakProperties,
                objectMapper, transactionManager, null);
    }

    @Scheduled(
            fixedDelayString = "${sso.keycloak.reconcile-fixed-delay-ms:30000}",
            initialDelayString = "${sso.keycloak.reconcile-initial-delay-ms:30000}"
    )
    public void reconcilePendingOperations() {
        Instant now = Instant.now();
        List<OperationEntity> pendingOps =
                operationRepository.findByStatusAndNextRetryAtLessThanEqual(STATUS_PENDING_RECONCILE, now);

        for (OperationEntity op : pendingOps) {
            String leaseKey = "kc-reconcile:" + op.getOperationId();
            boolean leaseAcquired = false;
            if (schedulerLeaseService != null) {
                leaseAcquired = schedulerLeaseService.tryAcquire(leaseKey, Duration.ofMinutes(2));
                if (!leaseAcquired) {
                    continue;
                }
            }
            try {
                reconcileSingle(op);
            } catch (UnsupportedOperationException ex) {
                log.warn("Unsupported error reconciling operation {}: {}", op.getOperationId(), ex.getMessage());
                TenantEntity tenant = op.getTenantId() != null
                        ? tenantRepository.findById(op.getTenantId()).orElse(null)
                        : null;
                markFailed(op, tenant, ex.getMessage());
            } catch (Exception ex) {
                log.warn("Unexpected error reconciling operation {}: {}", op.getOperationId(), ex.getMessage());
                handleUnexpectedFailure(op, ex);
            } finally {
                if (leaseAcquired && schedulerLeaseService != null) {
                    schedulerLeaseService.release(leaseKey);
                }
            }
        }
    }

    private void reconcileSingle(OperationEntity op) {
        if (ActionType.TENANT_CREATE.name().equals(op.getActionType())) {
            reconcileTenantCreate(op);
        } else if (ActionType.TENANT_DELETE.name().equals(op.getActionType())) {
            reconcileTenantDelete(op);
        }
    }

    private void reconcileTenantCreate(OperationEntity op) {
        TenantEntity tenant = op.getTenantId() != null
                ? tenantRepository.findById(op.getTenantId()).orElse(null)
                : null;
        if (tenant == null) {
            markFailed(op, null, "Tenant not found for reconciliation: " + op.getTenantId());
            return;
        }

        TenantProvisioner provisioner = provisionersByMode.get(tenant.getIsolationMode());
        if (provisioner == null) {
            markFailed(op, tenant, "No TenantProvisioner for mode " + tenant.getIsolationMode());
            return;
        }

        String initialAdminUsername = "";
        String initialAdminEmail = "";
        String initialAdminFullName = "";
        try {
            if (op.getPayloadJson() != null && !op.getPayloadJson().isBlank()) {
                JsonNode payload = objectMapper.readTree(op.getPayloadJson());
                initialAdminUsername = payload.path("initialAdminUsername").asText("");
                initialAdminEmail = payload.path("initialAdminEmail").asText("");
                initialAdminFullName = payload.path("initialAdminFullName").asText("");
            }
        } catch (Exception ex) {
            markFailed(op, tenant, "Invalid payload JSON: " + ex.getMessage());
            return;
        }

        try {
            // LogicalRealmProvisioner checks realmExists(slug) before createRealmFromJson,
            // preventing duplicate realm creation when a previous attempt timed out after Keycloak succeeded.
            provisioner.provision(tenant, initialAdminUsername, initialAdminEmail, initialAdminFullName, op.getOperationId());

            transactionTemplate.executeWithoutResult(status -> {
                Instant now = Instant.now();
                TenantEntity managedTenant = tenantRepository.findById(tenant.getId()).orElseThrow();
                managedTenant.setVaultSecretPath(tenant.getVaultSecretPath());
                managedTenant.setStatus(TenantStatus.ACTIVE);
                managedTenant.setUpdatedAt(now);
                tenantRepository.saveAndFlush(managedTenant);

                OperationEntity managedOp = operationRepository.findById(op.getOperationId()).orElseThrow();
                managedOp.setAttempts(managedOp.getAttempts() + 1);
                managedOp.setStatus("SUCCEEDED");
                managedOp.setLastError(null);
                managedOp.setNextRetryAt(null);
                managedOp.setUpdatedAt(now);
                operationRepository.saveAndFlush(managedOp);
                syncApprovalStatus(op.getOperationId(), ApprovalStatus.EXECUTED, now);
            });

            auditService.record(new AuditRecordCmd(
                    op.getCorrelationId(),
                    op.getOperationId(),
                    "system:reconciler",
                    "keycloak-reconciliation-scheduler",
                    tenant.getId(),
                    "TENANT_CREATE_RECONCILE",
                    "TENANT",
                    tenant.getId().toString(),
                    "SUCCESS",
                    "{\"slug\":\"" + tenant.getSlug() + "\",\"status\":\"ACTIVE\"}"
            ));
        } catch (KeycloakOperationException ex) {
            handleKeycloakFailure(op, tenant, "TENANT_CREATE_RECONCILE", ex);
        }
    }

    private void reconcileTenantDelete(OperationEntity op) {
        TenantEntity tenant = op.getTenantId() != null
                ? tenantRepository.findById(op.getTenantId()).orElse(null)
                : null;
        if (tenant == null) {
            markFailed(op, null, "Tenant not found for delete reconciliation: " + op.getTenantId());
            return;
        }
        if (tenant.isLegalHold()) {
            markFailed(op, tenant, "LEGAL_HOLD prevents tenant decommission");
            return;
        }
        if (tenant.getStatus() == TenantStatus.DELETED) {
            markFailed(op, tenant, "Tenant " + tenant.getSlug() + " is already DELETED");
            return;
        }
        if (tenant.getStatus() != TenantStatus.ACTIVE && tenant.getStatus() != TenantStatus.DECOMMISSIONING) {
            markFailed(op, tenant, "Tenant " + tenant.getSlug() + " cannot be decommissioned from status=" + tenant.getStatus());
            return;
        }

        TenantProvisioner provisioner = provisionersByMode.get(tenant.getIsolationMode());
        if (provisioner == null) {
            markFailed(op, tenant, "No TenantProvisioner for mode " + tenant.getIsolationMode());
            return;
        }

        try {
            if (keycloakAdminGateway.realmExists(tenant.getSlug())) {
                provisioner.disable(tenant);
            }

            boolean skippedDeleted = Boolean.TRUE.equals(transactionTemplate.execute(status -> {
                Instant now = Instant.now();
                TenantEntity managedTenant = tenantRepository.findById(tenant.getId()).orElseThrow();
                if (managedTenant.getStatus() == TenantStatus.DELETED) {
                    OperationEntity managedOp = operationRepository.findById(op.getOperationId()).orElseThrow();
                    managedOp.setAttempts(managedOp.getAttempts() + 1);
                    managedOp.setStatus("FAILED");
                    managedOp.setLastError("Tenant " + managedTenant.getSlug() + " is already DELETED");
                    managedOp.setNextRetryAt(null);
                    managedOp.setUpdatedAt(now);
                    operationRepository.saveAndFlush(managedOp);
                    syncApprovalStatus(op.getOperationId(), ApprovalStatus.FAILED, now);
                    return true;
                }
                managedTenant.setStatus(TenantStatus.DECOMMISSIONING);
                managedTenant.setUpdatedAt(now);
                tenantRepository.saveAndFlush(managedTenant);

                boolean alreadyEnqueued = outboxService.listOutboxEvents(managedTenant.getId()).stream()
                        .anyMatch(e -> "TENANT_DISABLED".equals(e.getEventType()));
                if (!alreadyEnqueued) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("tenantId", managedTenant.getId().toString());
                    payload.put("tenantSlug", managedTenant.getSlug());
                    payload.put("issuer", managedTenant.getIssuerUrl());
                    payload.put("operationId", op.getOperationId());
                    payload.put("reason", "tenant_decommission");
                    outboxService.enqueueEvent(
                            managedTenant.getId(),
                            managedTenant.getSlug(),
                            managedTenant.getIssuerUrl(),
                            null,
                            "TENANT_DISABLED",
                            managedTenant.getVersion() != null ? managedTenant.getVersion() + 1 : 1L,
                            payload
                    );
                }

                OperationEntity managedOp = operationRepository.findById(op.getOperationId()).orElseThrow();
                managedOp.setAttempts(managedOp.getAttempts() + 1);
                managedOp.setStatus("SUCCEEDED");
                managedOp.setLastError(null);
                managedOp.setNextRetryAt(null);
                managedOp.setUpdatedAt(now);
                operationRepository.saveAndFlush(managedOp);
                syncApprovalStatus(op.getOperationId(), ApprovalStatus.EXECUTED, now);
                return false;
            }));

            if (!skippedDeleted) {
                auditService.record(new AuditRecordCmd(
                        op.getCorrelationId(),
                        op.getOperationId(),
                        "system:reconciler",
                        "keycloak-reconciliation-scheduler",
                        tenant.getId(),
                        "TENANT_DELETE_RECONCILE",
                        "TENANT",
                        tenant.getId().toString(),
                        "DECOMMISSIONING",
                        "{\"slug\":\"" + tenant.getSlug() + "\"}"
                ));
            }
        } catch (KeycloakOperationException ex) {
            handleKeycloakFailure(op, tenant, "TENANT_DELETE_RECONCILE", ex);
        }
    }

    private void handleKeycloakFailure(
            OperationEntity op,
            TenantEntity tenant,
            String auditAction,
            KeycloakOperationException ex
    ) {
        int nextAttempts = op.getAttempts() + 1;
        boolean exhausted = !ex.isRetryable() || nextAttempts >= op.getMaxAttempts();

        transactionTemplate.executeWithoutResult(status -> {
            Instant now = Instant.now();
            OperationEntity managedOp = operationRepository.findById(op.getOperationId()).orElseThrow();
            managedOp.setAttempts(nextAttempts);
            managedOp.setLastError(ex.getMessage());
            managedOp.setUpdatedAt(now);
            if (exhausted) {
                managedOp.setStatus("FAILED");
                managedOp.setNextRetryAt(null);
                syncApprovalStatus(op.getOperationId(), ApprovalStatus.FAILED, now);
                if (tenant != null && ActionType.TENANT_CREATE.name().equals(op.getActionType())) {
                    tenantRepository.findById(tenant.getId()).ifPresent(managedTenant -> {
                        if (managedTenant.getStatus() == TenantStatus.PROVISIONING) {
                            managedTenant.setStatus(TenantStatus.FAILED);
                            managedTenant.setUpdatedAt(now);
                            tenantRepository.saveAndFlush(managedTenant);
                        }
                    });
                }
            } else {
                managedOp.setStatus(STATUS_PENDING_RECONCILE);
                long backoff = keycloakProperties.getReconcileBackoffSeconds();
                managedOp.setNextRetryAt(backoff > 0 ? now.plusSeconds(backoff) : now.minusMillis(1));
            }
            operationRepository.saveAndFlush(managedOp);
        });

        auditService.record(new AuditRecordCmd(
                op.getCorrelationId(),
                op.getOperationId(),
                "system:reconciler",
                "keycloak-reconciliation-scheduler",
                tenant != null ? tenant.getId() : op.getTenantId(),
                auditAction,
                "TENANT",
                tenant != null ? tenant.getId().toString() : op.getTargetId(),
                exhausted ? "FAILED" : "RETRY_SCHEDULED",
                "{\"attempts\":" + nextAttempts + ",\"maxAttempts\":" + op.getMaxAttempts()
                        + ",\"httpStatus\":" + ex.getHttpStatus() + "}"
        ));
    }

    private void handleUnexpectedFailure(OperationEntity op, Exception ex) {
        String errorMessage = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        int nextAttempts = op.getAttempts() + 1;
        boolean exhausted = nextAttempts >= op.getMaxAttempts();

        transactionTemplate.executeWithoutResult(status -> {
            Instant now = Instant.now();
            OperationEntity managedOp = operationRepository.findById(op.getOperationId()).orElseThrow();
            managedOp.setAttempts(nextAttempts);
            managedOp.setLastError(errorMessage);
            managedOp.setUpdatedAt(now);
            if (exhausted) {
                managedOp.setStatus("FAILED");
                managedOp.setNextRetryAt(null);
                syncApprovalStatus(op.getOperationId(), ApprovalStatus.FAILED, now);
                if (op.getTenantId() != null && ActionType.TENANT_CREATE.name().equals(op.getActionType())) {
                    tenantRepository.findById(op.getTenantId()).ifPresent(managedTenant -> {
                        if (managedTenant.getStatus() == TenantStatus.PROVISIONING) {
                            managedTenant.setStatus(TenantStatus.FAILED);
                            managedTenant.setUpdatedAt(now);
                            tenantRepository.saveAndFlush(managedTenant);
                        }
                    });
                }
            } else {
                managedOp.setStatus(STATUS_PENDING_RECONCILE);
                long backoff = keycloakProperties.getReconcileBackoffSeconds();
                managedOp.setNextRetryAt(backoff > 0 ? now.plusSeconds(backoff) : now.minusMillis(1));
            }
            operationRepository.saveAndFlush(managedOp);
        });

        auditService.record(new AuditRecordCmd(
                op.getCorrelationId(),
                op.getOperationId(),
                "system:reconciler",
                "keycloak-reconciliation-scheduler",
                op.getTenantId(),
                op.getActionType() + "_RECONCILE",
                "TENANT",
                op.getTargetId(),
                exhausted ? "FAILED" : "RETRY_SCHEDULED",
                "{\"attempts\":" + nextAttempts + ",\"maxAttempts\":" + op.getMaxAttempts() + "}"
        ));
    }

    private void markFailed(OperationEntity op, TenantEntity tenant, String reason) {
        transactionTemplate.executeWithoutResult(status -> {
            Instant now = Instant.now();
            OperationEntity managedOp = operationRepository.findById(op.getOperationId()).orElseThrow();
            managedOp.setAttempts(managedOp.getAttempts() + 1);
            managedOp.setStatus("FAILED");
            managedOp.setLastError(reason);
            managedOp.setNextRetryAt(null);
            managedOp.setUpdatedAt(now);
            operationRepository.saveAndFlush(managedOp);
            syncApprovalStatus(op.getOperationId(), ApprovalStatus.FAILED, now);

            if (tenant != null && ActionType.TENANT_CREATE.name().equals(op.getActionType())) {
                tenantRepository.findById(tenant.getId()).ifPresent(managedTenant -> {
                    if (managedTenant.getStatus() == TenantStatus.PROVISIONING) {
                        managedTenant.setStatus(TenantStatus.FAILED);
                        managedTenant.setUpdatedAt(now);
                        tenantRepository.saveAndFlush(managedTenant);
                    }
                });
            }
        });
    }

    private void syncApprovalStatus(String operationId, ApprovalStatus status, Instant now) {
        if (operationId == null || operationId.isBlank()) {
            return;
        }
        approvalRequestRepository.findByOperationId(operationId).ifPresent(req -> {
            req.setStatus(status);
            req.setUpdatedAt(now);
            approvalRequestRepository.saveAndFlush(req);
        });
    }
}
