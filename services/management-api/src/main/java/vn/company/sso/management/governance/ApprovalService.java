package vn.company.sso.management.governance;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.security.StepUpMfaGuard;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class ApprovalService {

    private final ApprovalRequestRepository approvalRequestRepository;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final StepUpMfaGuard stepUpMfaGuard;
    private final AuditService auditService;
    private final GovernanceProperties governanceProperties;
    private final Map<ActionType, ApprovalActionExecutor> executorsByAction;
    private final Clock clock;

    @Autowired
    public ApprovalService(
            ApprovalRequestRepository approvalRequestRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            StepUpMfaGuard stepUpMfaGuard,
            AuditService auditService,
            GovernanceProperties governanceProperties,
            List<ApprovalActionExecutor> executors
    ) {
        this(approvalRequestRepository, adminPrincipalResolver, stepUpMfaGuard, auditService,
                governanceProperties, executors, Clock.systemUTC());
    }

    public ApprovalService(
            ApprovalRequestRepository approvalRequestRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            StepUpMfaGuard stepUpMfaGuard,
            AuditService auditService,
            GovernanceProperties governanceProperties,
            List<ApprovalActionExecutor> executors,
            Clock clock
    ) {
        this.approvalRequestRepository = Objects.requireNonNull(approvalRequestRepository);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.stepUpMfaGuard = Objects.requireNonNull(stepUpMfaGuard);
        this.auditService = Objects.requireNonNull(auditService);
        this.governanceProperties = Objects.requireNonNull(governanceProperties);
        this.clock = Objects.requireNonNull(clock);
        this.executorsByAction = new EnumMap<>(ActionType.class);
        if (executors != null) {
            for (ApprovalActionExecutor executor : executors) {
                this.executorsByAction.put(executor.supportedAction(), executor);
            }
        }
    }

    @Transactional
    public ApprovalRequestEntity submitRequest(
            AdminPrincipal requester,
            ActionType actionType,
            UUID tenantId,
            String targetId,
            String payloadJson,
            String operationId
    ) {
        Objects.requireNonNull(requester, "requester must not be null");
        Objects.requireNonNull(actionType, "actionType must not be null");

        String effectiveOpId = (operationId == null || operationId.isBlank())
                ? UUID.randomUUID().toString()
                : operationId.trim();

        stepUpMfaGuard.requireFreshMfa(requester);
        enforceMakerEligibility(requester, actionType, tenantId, effectiveOpId);

        Instant now = clock.instant();
        Instant expiresAt = now.plus(Duration.ofHours(governanceProperties.getApprovalTtlHours()));
        String normalizedPayload = (payloadJson == null || payloadJson.isBlank()) ? "{}" : payloadJson;

        ApprovalRequestEntity entity = new ApprovalRequestEntity(
                UUID.randomUUID(),
                effectiveOpId,
                actionType,
                tenantId,
                targetId,
                normalizedPayload,
                ApprovalStatus.PENDING,
                requester.issuer(),
                requester.subject(),
                expiresAt,
                now,
                now
        );
        entity = approvalRequestRepository.saveAndFlush(entity);

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                effectiveOpId,
                requester.issuer(),
                requester.subject(),
                tenantId,
                actionType.name(),
                "APPROVAL_REQUEST",
                entity.getId().toString(),
                "SUBMITTED",
                normalizedPayload
        ));

        if (governanceProperties.isAutoApproveEnabled()) {
            entity.setStatus(ApprovalStatus.APPROVED);
            entity.setApproverIss("system:auto-approve");
            entity.setApproverSub("auto-approve");
            entity.setDecisionReason("Auto-approved (dev governance mode)");
            entity.setUpdatedAt(clock.instant());
            entity = approvalRequestRepository.saveAndFlush(entity);

            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    effectiveOpId,
                    requester.issuer(),
                    requester.subject(),
                    tenantId,
                    actionType.name(),
                    "APPROVAL_REQUEST",
                    entity.getId().toString(),
                    "AUTO_APPROVED",
                    normalizedPayload
            ));

            entity = executeIfRegistered(entity, requester);
        }

        return entity;
    }

    @Transactional
    public ApprovalRequestEntity approve(
            UUID requestId,
            AdminPrincipal approver,
            long expectedVersion,
            String reason
    ) {
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(approver, "approver must not be null");

        stepUpMfaGuard.requireFreshMfa(approver);

        ApprovalRequestEntity request = loadPendingForDecision(requestId, expectedVersion);
        enforceCheckerEligibility(request, approver, "APPROVAL_APPROVE");

        request.setStatus(ApprovalStatus.APPROVED);
        request.setApproverIss(approver.issuer());
        request.setApproverSub(approver.subject());
        request.setDecisionReason(reason);
        request.setUpdatedAt(clock.instant());
        request = approvalRequestRepository.saveAndFlush(request);

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                request.getOperationId(),
                approver.issuer(),
                approver.subject(),
                request.getTenantId(),
                request.getActionType().name(),
                "APPROVAL_REQUEST",
                request.getId().toString(),
                "APPROVED",
                buildDecisionDetails(reason)
        ));

        return executeIfRegistered(request, approver);
    }

    @Transactional
    public ApprovalRequestEntity reject(
            UUID requestId,
            AdminPrincipal approver,
            long expectedVersion,
            String reason
    ) {
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(approver, "approver must not be null");

        stepUpMfaGuard.requireFreshMfa(approver);

        ApprovalRequestEntity request = loadPendingForDecision(requestId, expectedVersion);
        enforceCheckerEligibility(request, approver, "APPROVAL_REJECT");

        request.setStatus(ApprovalStatus.REJECTED);
        request.setApproverIss(approver.issuer());
        request.setApproverSub(approver.subject());
        request.setDecisionReason(reason);
        request.setUpdatedAt(clock.instant());
        request = approvalRequestRepository.saveAndFlush(request);

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                request.getOperationId(),
                approver.issuer(),
                approver.subject(),
                request.getTenantId(),
                request.getActionType().name(),
                "APPROVAL_REQUEST",
                request.getId().toString(),
                "REJECTED",
                buildDecisionDetails(reason)
        ));

        return request;
    }

    @Transactional(readOnly = true)
    public List<ApprovalRequestEntity> listRequests(AdminPrincipal viewer) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        if (viewer.isGlobal()) {
            return approvalRequestRepository.findAllByOrderByCreatedAtDesc();
        }
        return approvalRequestRepository.findByTenantIdOrderByCreatedAtDesc(viewer.tenantId());
    }

    private ApprovalRequestEntity loadPendingForDecision(UUID requestId, long expectedVersion) {
        ApprovalRequestEntity request = approvalRequestRepository.findById(requestId)
                .orElseThrow(() -> new NotFoundException("Approval request not found: " + requestId));

        if (request.getStatus() != ApprovalStatus.PENDING) {
            throw new ConflictException("Approval request is not PENDING (status=" + request.getStatus() + ")");
        }
        if (clock.instant().isAfter(request.getExpiresAt())) {
            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    request.getOperationId(),
                    null,
                    null,
                    request.getTenantId(),
                    request.getActionType().name(),
                    "APPROVAL_REQUEST",
                    request.getId().toString(),
                    "EXPIRED",
                    "{\"reason\":\"approval_request_expired\"}"
            ));
            throw new ConflictException("Approval request has expired: " + requestId);
        }
        if (request.getVersion() == null || request.getVersion() != expectedVersion) {
            throw new ConflictException(
                    "Optimistic lock conflict for approval request " + requestId
                            + ": expected version " + expectedVersion + " but found " + request.getVersion()
            );
        }
        return request;
    }

    private void enforceMakerEligibility(
            AdminPrincipal requester,
            ActionType actionType,
            UUID tenantId,
            String operationId
    ) {
        boolean roleAllowed = switch (actionType) {
            case TENANT_CREATE, TENANT_DELETE -> requester.role() == AdminRole.GLOBAL_ADMIN;
            case APP_REGISTER, APP_IP_CHANGE, APP_OFFBOARD, USER_DELETE ->
                    requester.role() == AdminRole.TENANT_ADMIN || requester.role() == AdminRole.GLOBAL_ADMIN;
        };

        if (!roleAllowed) {
            auditDenied(requester, tenantId, actionType.name(), operationId, null, "maker_role_not_allowed");
            throw new ForbiddenException("Role " + requester.role() + " cannot request action " + actionType);
        }

        if (requester.role() == AdminRole.TENANT_ADMIN) {
            adminPrincipalResolver.assertCanAccessTenant(requester, tenantId, actionType.name(), operationId);
        }
    }

    private void enforceCheckerEligibility(
            ApprovalRequestEntity request,
            AdminPrincipal approver,
            String auditAction
    ) {
        if (Objects.equals(approver.subject(), request.getRequesterSub())) {
            auditDenied(approver, request.getTenantId(), auditAction, request.getOperationId(),
                    request.getId().toString(), "sod_same_actor");
            throw new ForbiddenException("Separation of duties violation: approver cannot be the same as requester");
        }

        ActionType actionType = request.getActionType();
        boolean roleAllowed = switch (actionType) {
            case TENANT_CREATE, TENANT_DELETE, APP_REGISTER, APP_IP_CHANGE, APP_OFFBOARD ->
                    approver.role() == AdminRole.GLOBAL_ADMIN || approver.role() == AdminRole.SECURITY_APPROVER;
            case USER_DELETE ->
                    approver.role() == AdminRole.TENANT_ADMIN || approver.role() == AdminRole.GLOBAL_ADMIN;
        };

        if (!roleAllowed) {
            auditDenied(approver, request.getTenantId(), auditAction, request.getOperationId(),
                    request.getId().toString(), "checker_role_not_allowed");
            throw new ForbiddenException("Role " + approver.role() + " cannot approve/reject action " + actionType);
        }

        if (approver.role() == AdminRole.TENANT_ADMIN) {
            adminPrincipalResolver.assertCanAccessTenant(
                    approver, request.getTenantId(), auditAction, request.getOperationId()
            );
        }
    }

    private ApprovalRequestEntity executeIfRegistered(ApprovalRequestEntity request, AdminPrincipal actor) {
        ApprovalActionExecutor executor = executorsByAction.get(request.getActionType());
        if (executor == null) {
            return request;
        }
        try {
            executor.execute(request, actor);
            request.setStatus(ApprovalStatus.EXECUTED);
            request.setUpdatedAt(clock.instant());
            request = approvalRequestRepository.saveAndFlush(request);

            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    request.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    request.getTenantId(),
                    request.getActionType().name(),
                    "APPROVAL_REQUEST",
                    request.getId().toString(),
                    "EXECUTED",
                    "{\"executor\":\"" + executor.getClass().getSimpleName() + "\"}"
            ));
            return request;
        } catch (RuntimeException ex) {
            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    request.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    request.getTenantId(),
                    request.getActionType().name(),
                    "APPROVAL_REQUEST",
                    request.getId().toString(),
                    "FAILED",
                    "{\"error\":\"" + escapeJson(ex.getMessage()) + "\"}"
            ));
            throw ex;
        }
    }

    private void auditDenied(
            AdminPrincipal actor,
            UUID tenantId,
            String action,
            String operationId,
            String targetId,
            String reason
    ) {
        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                operationId,
                actor.issuer(),
                actor.subject(),
                tenantId,
                action,
                "APPROVAL_REQUEST",
                targetId,
                "DENIED",
                "{\"reason\":\"" + reason + "\",\"role\":\"" + actor.role().name() + "\"}"
        ));
    }

    private String buildDecisionDetails(String reason) {
        if (reason == null) {
            return "{}";
        }
        return "{\"reason\":\"" + escapeJson(reason) + "\"}";
    }

    private String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }
}
