package vn.company.sso.management.governance;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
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
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Autowired
    public ApprovalService(
            ApprovalRequestRepository approvalRequestRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            StepUpMfaGuard stepUpMfaGuard,
            AuditService auditService,
            GovernanceProperties governanceProperties,
            List<ApprovalActionExecutor> executors,
            PlatformTransactionManager transactionManager
    ) {
        this(approvalRequestRepository, adminPrincipalResolver, stepUpMfaGuard, auditService,
                governanceProperties, executors, transactionManager, Clock.systemUTC());
    }

    public ApprovalService(
            ApprovalRequestRepository approvalRequestRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            StepUpMfaGuard stepUpMfaGuard,
            AuditService auditService,
            GovernanceProperties governanceProperties,
            List<ApprovalActionExecutor> executors,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.approvalRequestRepository = Objects.requireNonNull(approvalRequestRepository);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.stepUpMfaGuard = Objects.requireNonNull(stepUpMfaGuard);
        this.auditService = Objects.requireNonNull(auditService);
        this.governanceProperties = Objects.requireNonNull(governanceProperties);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.clock = Objects.requireNonNull(clock);
        this.executorsByAction = new EnumMap<>(ActionType.class);
        if (executors != null) {
            for (ApprovalActionExecutor executor : executors) {
                this.executorsByAction.put(executor.supportedAction(), executor);
            }
        }
    }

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

        stepUpMfaGuard.requireStepUp(requester, vn.company.sso.management.security.StepUpOperation.APPROVAL_DECISION);
        enforceMakerEligibility(requester, actionType, tenantId, effectiveOpId);

        String normalizedPayload = (payloadJson == null || payloadJson.isBlank()) ? "{}" : payloadJson;
        boolean autoApprove = governanceProperties.isAutoApproveEnabled();

        // Transaction 1: persist SUBMITTED (and APPROVED if dev auto-approve is enabled)
        ApprovalRequestEntity committed = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Instant now = clock.instant();
            Instant expiresAt = now.plus(Duration.ofHours(governanceProperties.getApprovalTtlHours()));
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

            if (autoApprove) {
                entity.setStatus(ApprovalStatus.APPROVED);
                entity.setApproverIss("system:auto-approve");
                entity.setApproverSub("auto-approve");
                entity.setDecisionReason("Auto-approved (dev governance mode)");
                entity.setUpdatedAt(clock.instant());
                entity = approvalRequestRepository.saveAndFlush(entity);
            }
            return entity;
        }));

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                effectiveOpId,
                requester.issuer(),
                requester.subject(),
                tenantId,
                actionType.name(),
                "APPROVAL_REQUEST",
                committed.getId().toString(),
                "SUBMITTED",
                normalizedPayload
        ));

        if (autoApprove) {
            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    effectiveOpId,
                    requester.issuer(),
                    requester.subject(),
                    tenantId,
                    actionType.name(),
                    "APPROVAL_REQUEST",
                    committed.getId().toString(),
                    "AUTO_APPROVED",
                    normalizedPayload
            ));
            return executeIfRegistered(committed, requester);
        }

        return committed;
    }

    public ApprovalRequestEntity approve(
            UUID requestId,
            AdminPrincipal approver,
            long expectedVersion,
            String reason
    ) {
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(approver, "approver must not be null");

        stepUpMfaGuard.requireStepUp(approver, vn.company.sso.management.security.StepUpOperation.APPROVAL_DECISION);

        // Transaction 1: authorize FIRST, validate state/version, commit APPROVED
        ApprovalRequestEntity approved = Objects.requireNonNull(transactionTemplate.execute(status -> {
            ApprovalRequestEntity request = loadAuthorizedPendingForDecision(
                    requestId, approver, expectedVersion, "APPROVAL_APPROVE"
            );
            request.setStatus(ApprovalStatus.APPROVED);
            request.setApproverIss(approver.issuer());
            request.setApproverSub(approver.subject());
            request.setDecisionReason(reason);
            request.setUpdatedAt(clock.instant());
            return approvalRequestRepository.saveAndFlush(request);
        }));

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                approved.getOperationId(),
                approver.issuer(),
                approver.subject(),
                approved.getTenantId(),
                approved.getActionType().name(),
                "APPROVAL_REQUEST",
                approved.getId().toString(),
                "APPROVED",
                buildDecisionDetails(reason)
        ));

        return executeIfRegistered(approved, approver);
    }

    public ApprovalRequestEntity reject(
            UUID requestId,
            AdminPrincipal approver,
            long expectedVersion,
            String reason
    ) {
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(approver, "approver must not be null");
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Rejection reason is required");
        }
        String trimmedReason = reason.trim();

        stepUpMfaGuard.requireStepUp(approver, vn.company.sso.management.security.StepUpOperation.APPROVAL_DECISION);

        ApprovalRequestEntity rejected = Objects.requireNonNull(transactionTemplate.execute(status -> {
            ApprovalRequestEntity request = loadAuthorizedPendingForDecision(
                    requestId, approver, expectedVersion, "APPROVAL_REJECT"
            );
            request.setStatus(ApprovalStatus.REJECTED);
            request.setApproverIss(approver.issuer());
            request.setApproverSub(approver.subject());
            request.setDecisionReason(trimmedReason);
            request.setUpdatedAt(clock.instant());
            return approvalRequestRepository.saveAndFlush(request);
        }));

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                rejected.getOperationId(),
                approver.issuer(),
                approver.subject(),
                rejected.getTenantId(),
                rejected.getActionType().name(),
                "APPROVAL_REQUEST",
                rejected.getId().toString(),
                "REJECTED",
                buildDecisionDetails(trimmedReason)
        ));

        return rejected;
    }

    /**
     * Allows the original requester to cancel their own PENDING approval request.
     * Deliberately does NOT require Step-up MFA because withdrawal cancels a pending operation
     * without mutating target resources, while keeping a distinct WITHDRAWN audit trail.
     */
    public ApprovalRequestEntity withdraw(
            UUID requestId,
            AdminPrincipal requester,
            long expectedVersion,
            String reason
    ) {
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(requester, "requester must not be null");
        String trimmedReason = (reason != null && !reason.isBlank()) ? reason.trim() : null;

        ApprovalRequestEntity withdrawn = Objects.requireNonNull(transactionTemplate.execute(status -> {
            ApprovalRequestEntity request = approvalRequestRepository.findById(requestId)
                    .orElseThrow(() -> new NotFoundException("Approval request not found: " + requestId));

            boolean sameRequester = Objects.equals(requester.subject(), request.getRequesterSub())
                    && (request.getRequesterIss() == null || Objects.equals(requester.issuer(), request.getRequesterIss()));
            if (!sameRequester) {
                auditDenied(requester, request.getTenantId(), "APPROVAL_WITHDRAW", request.getOperationId(),
                        request.getId().toString(), "not_original_requester");
                throw new ForbiddenException("Only the original requester can withdraw a pending request");
            }
            if (request.getStatus() != ApprovalStatus.PENDING) {
                throw new ConflictException("Approval request is not PENDING (status=" + request.getStatus() + ")");
            }
            if (request.getVersion() == null || request.getVersion() != expectedVersion) {
                throw new ConflictException(
                        "Optimistic lock conflict for approval request " + requestId
                                + ": expected version " + expectedVersion + " but found " + request.getVersion()
                );
            }

            request.setStatus(ApprovalStatus.WITHDRAWN);
            request.setDecisionReason(trimmedReason);
            request.setUpdatedAt(clock.instant());
            return approvalRequestRepository.saveAndFlush(request);
        }));

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                withdrawn.getOperationId(),
                requester.issuer(),
                requester.subject(),
                withdrawn.getTenantId(),
                withdrawn.getActionType().name(),
                "APPROVAL_REQUEST",
                withdrawn.getId().toString(),
                "WITHDRAWN",
                buildDecisionDetails(trimmedReason)
        ));

        return withdrawn;
    }

    @Transactional(readOnly = true)
    public List<ApprovalRequestEntity> listRequests(AdminPrincipal viewer) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        if (viewer.isGlobal()) {
            return approvalRequestRepository.findAllByOrderByCreatedAtDesc();
        }
        return approvalRequestRepository.findByTenantIdOrderByCreatedAtDesc(viewer.tenantId());
    }

    /**
     * Loads the approval request and enforces authorization strictly BEFORE checking state/expiry/version
     * to prevent cross-tenant IDOR state/version leakage and ensure cross-tenant probes emit DENIED audits.
     */
    private ApprovalRequestEntity loadAuthorizedPendingForDecision(
            UUID requestId,
            AdminPrincipal approver,
            long expectedVersion,
            String auditAction
    ) {
        ApprovalRequestEntity request = approvalRequestRepository.findById(requestId)
                .orElseThrow(() -> new NotFoundException("Approval request not found: " + requestId));

        // 1. Tenant scope FIRST (for non-global principals)
        if (!approver.isGlobal()) {
            adminPrincipalResolver.assertCanAccessTenant(
                    approver, request.getTenantId(), auditAction, request.getOperationId()
            );
        }

        // 2. SoD and Checker role eligibility
        enforceCheckerEligibility(request, approver, auditAction);

        // 3. Only AFTER authorization passes, validate status, expiry, and optimistic lock version
        if (request.getStatus() != ApprovalStatus.PENDING) {
            throw new ConflictException("Approval request is not PENDING (status=" + request.getStatus() + ")");
        }
        if (clock.instant().isAfter(request.getExpiresAt())) {
            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    request.getOperationId(),
                    approver.issuer(),
                    approver.subject(),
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
            case APP_IP_CHANGE ->
                    requester.role() == AdminRole.TENANT_ADMIN
                            || requester.role() == AdminRole.GLOBAL_ADMIN
                            || requester.role() == AdminRole.SECURITY_APPROVER;
            case APP_REGISTER, APP_OFFBOARD, USER_DELETE ->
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
    }

    /**
     * Runs the registered executor outside Transaction 1 (after APPROVED/AUTO_APPROVED has committed),
     * then commits EXECUTED or FAILED in Transaction 2 so DB state and audit logs never diverge.
     */
    private ApprovalRequestEntity executeIfRegistered(ApprovalRequestEntity request, AdminPrincipal actor) {
        ApprovalActionExecutor executor = executorsByAction.get(request.getActionType());
        if (executor == null) {
            return request;
        }
        try {
            ApprovalStatus outcomeStatus = executor.executeWithOutcome(request, actor);
            ApprovalStatus finalStatus = outcomeStatus != null ? outcomeStatus : ApprovalStatus.EXECUTED;
            ApprovalRequestEntity executed = Objects.requireNonNull(transactionTemplate.execute(status -> {
                ApprovalRequestEntity reloaded = approvalRequestRepository.findById(request.getId())
                        .orElseThrow(() -> new NotFoundException("Approval request not found: " + request.getId()));
                reloaded.setStatus(finalStatus);
                reloaded.setUpdatedAt(clock.instant());
                return approvalRequestRepository.saveAndFlush(reloaded);
            }));

            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    executed.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    executed.getTenantId(),
                    executed.getActionType().name(),
                    "APPROVAL_REQUEST",
                    executed.getId().toString(),
                    finalStatus.name(),
                    "{\"executor\":\"" + executor.getClass().getSimpleName() + "\"}"
            ));
            return executed;
        } catch (RuntimeException ex) {
            transactionTemplate.executeWithoutResult(status -> {
                approvalRequestRepository.findById(request.getId()).ifPresent(reloaded -> {
                    reloaded.setStatus(ApprovalStatus.FAILED);
                    reloaded.setUpdatedAt(clock.instant());
                    approvalRequestRepository.saveAndFlush(reloaded);
                });
            });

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

    private static final com.fasterxml.jackson.databind.ObjectMapper AUDIT_JSON_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private String buildDecisionDetails(String reason) {
        if (reason == null) {
            return "{}";
        }
        try {
            return AUDIT_JSON_MAPPER.writeValueAsString(Map.of("reason", reason));
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return "{}";
        }
    }

    private String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        try {
            String quoted = AUDIT_JSON_MAPPER.writeValueAsString(value);
            return quoted.length() >= 2 ? quoted.substring(1, quoted.length() - 1) : "";
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return "";
        }
    }
}
