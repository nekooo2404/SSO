package vn.company.sso.management.tenant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.governance.ActionType;
import vn.company.sso.management.governance.ApprovalActionExecutor;
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.governance.OperationEntity;
import vn.company.sso.management.governance.OperationRepository;
import vn.company.sso.management.keycloak.KeycloakOperationException;
import vn.company.sso.management.keycloak.KeycloakProperties;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.CorrelationIdFilter;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class TenantCreateApprovalExecutor implements ApprovalActionExecutor {

    private final TenantRepository tenantRepository;
    private final Map<IsolationMode, TenantProvisioner> provisionersByMode;
    private final OperationRepository operationRepository;
    private final AuditService auditService;
    private final KeycloakProperties keycloakProperties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public TenantCreateApprovalExecutor(
            TenantRepository tenantRepository,
            List<TenantProvisioner> provisioners,
            OperationRepository operationRepository,
            AuditService auditService,
            KeycloakProperties keycloakProperties,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.operationRepository = Objects.requireNonNull(operationRepository);
        this.auditService = Objects.requireNonNull(auditService);
        this.keycloakProperties = Objects.requireNonNull(keycloakProperties);
        this.objectMapper = Objects.requireNonNull(objectMapper);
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
        return ActionType.TENANT_CREATE;
    }

    @Override
    public void execute(ApprovalRequestEntity request, AdminPrincipal actor) {
        executeWithOutcome(request, actor);
    }

    @Override
    public ApprovalStatus executeWithOutcome(ApprovalRequestEntity request, AdminPrincipal actor) {
        TenantEntity tenant = tenantRepository.findById(request.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + request.getTenantId()));

        TenantProvisioner provisioner = provisionersByMode.get(tenant.getIsolationMode());
        if (provisioner == null) {
            throw new IllegalStateException("No TenantProvisioner registered for " + tenant.getIsolationMode());
        }

        String initialAdminUsername = "";
        String initialAdminEmail = "";
        String initialAdminFullName = "";
        try {
            JsonNode payload = objectMapper.readTree(request.getPayloadJson());
            initialAdminUsername = payload.path("initialAdminUsername").asText("");
            initialAdminEmail = payload.path("initialAdminEmail").asText("");
            initialAdminFullName = payload.path("initialAdminFullName").asText("");
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid TENANT_CREATE approval payload", e);
        }

        String correlationId = CorrelationIdFilter.currentCorrelationId();
        try {
            provisioner.provision(tenant, initialAdminUsername, initialAdminEmail, initialAdminFullName, request.getOperationId());

            transactionTemplate.executeWithoutResult(status -> {
                Instant now = Instant.now();
                TenantEntity managed = tenantRepository.findById(tenant.getId())
                        .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenant.getId()));
                managed.setVaultSecretPath(tenant.getVaultSecretPath());
                managed.setStatus(TenantStatus.ACTIVE);
                managed.setUpdatedAt(now);
                tenantRepository.saveAndFlush(managed);

                upsertOperation(
                        request,
                        "SUCCEEDED",
                        1,
                        null,
                        null,
                        correlationId,
                        now
                );
            });

            auditService.record(new AuditRecordCmd(
                    correlationId,
                    request.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    tenant.getId(),
                    ActionType.TENANT_CREATE.name(),
                    "TENANT",
                    tenant.getId().toString(),
                    "SUCCESS",
                    "{\"slug\":\"" + tenant.getSlug() + "\",\"status\":\"ACTIVE\"}"
            ));
            return ApprovalStatus.EXECUTED;
        } catch (KeycloakOperationException ex) {
            if (ex.isRetryable()) {
                transactionTemplate.executeWithoutResult(status -> {
                    Instant now = Instant.now();
                    long backoff = keycloakProperties.getReconcileBackoffSeconds();
                    Instant nextRetry = backoff > 0 ? now.plusSeconds(backoff) : now.minusMillis(1);
                    upsertOperation(
                            request,
                            "PENDING_RECONCILE",
                            1,
                            ex.getMessage(),
                            nextRetry,
                            correlationId,
                            now
                    );
                });

                auditService.record(new AuditRecordCmd(
                        correlationId,
                        request.getOperationId(),
                        actor.issuer(),
                        actor.subject(),
                        tenant.getId(),
                        ActionType.TENANT_CREATE.name(),
                        "TENANT",
                        tenant.getId().toString(),
                        "PENDING_RECONCILE",
                        "{\"slug\":\"" + tenant.getSlug() + "\",\"httpStatus\":" + ex.getHttpStatus() + "}"
                ));
                return ApprovalStatus.PENDING_RECONCILE;
            }

            transactionTemplate.executeWithoutResult(status -> {
                Instant now = Instant.now();
                tenantRepository.findById(tenant.getId()).ifPresent(managed -> {
                    managed.setStatus(TenantStatus.FAILED);
                    managed.setUpdatedAt(now);
                    tenantRepository.saveAndFlush(managed);
                });
                upsertOperation(
                        request,
                        "FAILED",
                        1,
                        ex.getMessage(),
                        null,
                        correlationId,
                        now
                );
            });

            auditService.record(new AuditRecordCmd(
                    correlationId,
                    request.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    tenant.getId(),
                    ActionType.TENANT_CREATE.name(),
                    "TENANT",
                    tenant.getId().toString(),
                    "FAILED",
                    "{\"slug\":\"" + tenant.getSlug() + "\",\"httpStatus\":" + ex.getHttpStatus() + "}"
            ));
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
                        ActionType.TENANT_CREATE.name(),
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
