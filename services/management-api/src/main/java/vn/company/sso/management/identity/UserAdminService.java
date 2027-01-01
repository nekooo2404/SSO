package vn.company.sso.management.identity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.governance.ActionType;
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalService;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CompanyOwnerIdentityMatcher;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.security.GlobalAdminIdentityMatcher;
import vn.company.sso.management.security.StepUpMfaGuard;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class UserAdminService {

    private static final Logger log = LoggerFactory.getLogger(UserAdminService.class);
    private static final List<String> MFA_RESET_ACTIONS = List.of("CONFIGURE_TOTP");

    private final IdentityRecordRepository identityRecordRepository;
    private final TenantRepository tenantRepository;
    private final AdminBindingRepository adminBindingRepository;
    private final TenantAdminGuard tenantAdminGuard;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final StepUpMfaGuard stepUpMfaGuard;
    private final ApprovalService approvalService;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final HrmProperties hrmProperties;
    private final IdentityLifecycle identityLifecycle;

    @Autowired
    public UserAdminService(
            IdentityRecordRepository identityRecordRepository,
            TenantRepository tenantRepository,
            AdminBindingRepository adminBindingRepository,
            TenantAdminGuard tenantAdminGuard,
            AdminPrincipalResolver adminPrincipalResolver,
            StepUpMfaGuard stepUpMfaGuard,
            ApprovalService approvalService,
            KeycloakAdminGateway keycloakAdminGateway,
            OutboxService outboxService,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            HrmProperties hrmProperties,
            IdentityLifecycle identityLifecycle
    ) {
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.tenantAdminGuard = Objects.requireNonNull(tenantAdminGuard);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.stepUpMfaGuard = Objects.requireNonNull(stepUpMfaGuard);
        this.approvalService = Objects.requireNonNull(approvalService);
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.hrmProperties = Objects.requireNonNull(hrmProperties);
        this.identityLifecycle = Objects.requireNonNull(identityLifecycle);
    }

    @Transactional(readOnly = true)
    public List<IdentityRecordEntity> listUsers(AdminPrincipal viewer, UUID requestedTenantId) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        if (viewer.isGlobal()) {
            List<IdentityRecordEntity> rows = requestedTenantId != null
                    ? identityRecordRepository.findByTenantIdOrderByCreatedAtDesc(requestedTenantId)
                    : identityRecordRepository.findAllByOrderByCreatedAtDesc();
            return filterCompanyOwnersOnly(rows, requestedTenantId);
        }
        if (requestedTenantId != null) {
            adminPrincipalResolver.assertCanAccessTenant(viewer, requestedTenantId, "USER_LIST", null);
        }
        if (viewer.tenantId() == null) {
            return List.of();
        }
        return filterOutGlobalAdmins(
                identityRecordRepository.findByTenantIdOrderByCreatedAtDesc(viewer.tenantId())
        );
    }

    public IdentityRecordEntity createLocalUser(AdminPrincipal actor, CreateLocalUserCmd cmd) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(cmd, "cmd must not be null");

        requireAdminMutatorRole(actor, cmd.tenantId(), "USER_CREATE_LOCAL", null);
        UUID targetTenantId = resolveTargetTenantId(actor, cmd.tenantId());
        adminPrincipalResolver.assertCanAccessTenant(actor, targetTenantId, "USER_CREATE_LOCAL", null);

        if (actor.isGlobal()) {
            recordAudit(CorrelationIdFilter.currentCorrelationId(), null, actor, targetTenantId,
                    "USER_CREATE_LOCAL", null, "DENIED",
                    Map.of("reason", "tenant_employee_private", "actorRole", actor.role().name()));
            throw new ForbiddenException(
                    "TENANT_EMPLOYEE_PRIVATE: Platform administrators can only provision Company Owners; internal company employees are managed exclusively by each Company Owner"
            );
        }

        if (hrmProperties.isAuthoritativeOnly()) {
            recordAudit(CorrelationIdFilter.currentCorrelationId(), null, actor, targetTenantId,
                    "USER_CREATE_LOCAL", null, "DENIED",
                    Map.of("reason", "HRM_AUTHORITATIVE_MODE"));
            throw new ForbiddenException(
                    "HRM_AUTHORITATIVE_MODE: Manual user creation is disabled; manage employees in QSystem HRM"
            );
        }

        if (!StringUtils.hasText(cmd.employeeCode())) {
            throw new IllegalArgumentException("employeeCode must not be blank");
        }
        if (!StringUtils.hasText(cmd.email())) {
            throw new IllegalArgumentException("email must not be blank");
        }
        if (!StringUtils.hasText(cmd.firstName()) || !StringUtils.hasText(cmd.lastName())) {
            throw new IllegalArgumentException("firstName and lastName must not be blank");
        }

        String employeeCode = cmd.employeeCode().trim();
        String email = cmd.email().trim();
        String firstName = cmd.firstName().trim();
        String lastName = cmd.lastName().trim();

        TenantEntity tenant = tenantRepository.findById(targetTenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + targetTenantId));
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new ConflictException("Tenant " + tenant.getSlug() + " is not ACTIVE (status=" + tenant.getStatus() + ")");
        }

        return identityLifecycle.provision(new IdentityLifecycle.ProvisionCmd(
                actor,
                tenant,
                employeeCode,
                email,
                firstName,
                lastName,
                IdentitySource.LOCAL,
                false,
                "USER_CREATE_LOCAL",
                "local_user_created"
        ));
    }

    public IdentityRecordEntity updateUser(AdminPrincipal actor, UUID userId, UpdateUserCmd cmd) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(cmd, "cmd must not be null");

        boolean hasProfileEdit = cmd.email() != null || cmd.firstName() != null || cmd.lastName() != null;

        // 1. Role check & tenant scope FIRST before any state/source/version check (no cross-tenant IDOR!)
        // SECURITY_APPROVER may toggle legalHold (security control) but NEVER edit identity profiles.
        if (!hasProfileEdit && cmd.legalHold() != null) {
            requireSecurityOrAdminMutatorRole(actor, null, "USER_UPDATE", null);
        } else {
            requireAdminMutatorRole(actor, null, "USER_UPDATE", null);
        }
        IdentityRecordEntity user = identityRecordRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));
        adminPrincipalResolver.assertCanAccessTenant(actor, user.getTenantId(), "USER_UPDATE", null);
        assertCanMutateTargetIdentity(actor, user, "USER_UPDATE", null);

        String correlationId = CorrelationIdFilter.currentCorrelationId();

        // 2. HRM Source-of-Truth read-only guard (must reject profile edits with 403 + DENIED audit without calling Keycloak)
        if (hasProfileEdit && (hrmProperties.isAuthoritativeOnly() || user.getIdentitySource() == IdentitySource.HRM)) {
            String reason = user.getIdentitySource() == IdentitySource.HRM
                    ? "HRM_SOURCE_READ_ONLY"
                    : "HRM_AUTHORITATIVE_MODE";
            recordAudit(correlationId, null, actor, user.getTenantId(), "USER_UPDATE", user.getId().toString(), "DENIED",
                    Map.of("reason", reason,
                            "identitySource", user.getIdentitySource().name(),
                            "employeeCode", user.getEmployeeCode()));
            throw new ForbiddenException(
                    reason + ": Direct profile edits are forbidden; manage employee profiles in QSystem HRM (" + user.getEmployeeCode() + ")"
            );
        }

        // 3. Legal hold toggle requires fresh step-up MFA
        if (cmd.legalHold() != null) {
            stepUpMfaGuard.requireFreshMfa(actor);
        }

        if (user.getStatus() == IdentityStatus.DELETED) {
            throw new ConflictException("Cannot update a DELETED identity: " + userId);
        }

        // 4. Optimistic lock version check
        if (hasProfileEdit && cmd.expectedVersion() == null) {
            throw new ConflictException("expectedVersion is required when updating identity profile: " + userId);
        }
        if (cmd.expectedVersion() != null && !Objects.equals(user.getVersion(), cmd.expectedVersion())) {
            throw new ConflictException(
                    "Optimistic lock conflict for identity " + userId
                            + ": expected version " + cmd.expectedVersion() + " but found " + user.getVersion()
            );
        }

        String updatedEmail = user.getEmail();
        String updatedFullName = user.getFullName();
        TenantEntity tenant = null;

        if (hasProfileEdit) {
            if (cmd.email() != null) {
                if (!StringUtils.hasText(cmd.email())) {
                    throw new IllegalArgumentException("email must not be blank when provided");
                }
                updatedEmail = cmd.email().trim();
            }
            String firstName = cmd.firstName() != null ? cmd.firstName().trim() : HrmSyncService.firstPart(user.getFullName());
            String lastName = cmd.lastName() != null ? cmd.lastName().trim() : HrmSyncService.lastPart(user.getFullName());
            if (cmd.firstName() != null || cmd.lastName() != null) {
                updatedFullName = HrmSyncService.composeFullName(firstName, lastName, user.getFullName());
            }

            tenant = tenantRepository.findById(user.getTenantId())
                    .orElseThrow(() -> new NotFoundException("Tenant not found: " + user.getTenantId()));

            // Update Keycloak user preserving immutable (issuer, subject) and pending requiredActions
            keycloakAdminGateway.updateUser(
                    tenant.getSlug(),
                    user.getSubject(),
                    new KeycloakUserRequest(
                            user.getEmployeeCode(),
                            updatedEmail,
                            firstName,
                            lastName,
                            user.getStatus() == IdentityStatus.ACTIVE,
                            null
                    )
            );
        }

        final String finalEmail = updatedEmail;
        final String finalFullName = updatedFullName;
        final TenantEntity finalTenant = tenant;

        IdentityRecordEntity saved = Objects.requireNonNull(transactionTemplate.execute(status -> {
            IdentityRecordEntity managed = identityRecordRepository.findById(userId)
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));
            if (cmd.expectedVersion() != null && !Objects.equals(managed.getVersion(), cmd.expectedVersion())) {
                throw new ConflictException(
                        "Optimistic lock conflict for identity " + userId
                                + ": expected version " + cmd.expectedVersion() + " but found " + managed.getVersion()
                );
            }
            if (hasProfileEdit) {
                managed.setEmail(finalEmail);
                managed.setFullName(finalFullName);
            }
            if (cmd.legalHold() != null) {
                managed.setLegalHold(cmd.legalHold());
            }
            managed.setUpdatedAt(Instant.now());
            managed = identityRecordRepository.saveAndFlush(managed);

            if (hasProfileEdit && finalTenant != null) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("identityId", managed.getId().toString());
                payload.put("tenantId", finalTenant.getId().toString());
                payload.put("tenantSlug", finalTenant.getSlug());
                payload.put("employeeCode", managed.getEmployeeCode());
                payload.put("issuer", managed.getIssuer());
                payload.put("subject", managed.getSubject());
                payload.put("email", managed.getEmail());
                payload.put("fullName", managed.getFullName());
                payload.put("reason", "local_user_updated");

                long floorVersion = Math.max(
                        managed.getSourceVersion(),
                        managed.getVersion() != null ? managed.getVersion() : 0L
                );
                long eventVersion = outboxService.nextEventVersionForSubject(
                        managed.getIssuer(),
                        managed.getSubject(),
                        floorVersion
                );
                outboxService.enqueueEvent(
                        finalTenant.getId(),
                        finalTenant.getSlug(),
                        managed.getIssuer(),
                        managed.getSubject(),
                        "USER_UPDATED",
                        eventVersion,
                        payload
                );
            }
            return managed;
        }));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("employeeCode", saved.getEmployeeCode());
        details.put("profileUpdated", hasProfileEdit);
        details.put("legalHold", saved.isLegalHold());
        details.put("version", saved.getVersion());

        recordAudit(correlationId, null, actor, saved.getTenantId(), "USER_UPDATE", saved.getId().toString(), "SUCCESS", details);
        return saved;
    }

    public RevokeSessionsResult revokeSessions(AdminPrincipal actor, UUID userId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(userId, "userId must not be null");

        requireSecurityOrAdminMutatorRole(actor, null, "USER_REVOKE_SESSIONS", null);
        IdentityRecordEntity user = identityRecordRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));
        adminPrincipalResolver.assertCanAccessTenant(actor, user.getTenantId(), "USER_REVOKE_SESSIONS", null);
        assertCanMutateTargetIdentity(actor, user, "USER_REVOKE_SESSIONS", null);

        if (user.getStatus() == IdentityStatus.DELETED) {
            throw new ConflictException("Cannot revoke sessions for a DELETED identity: " + userId);
        }

        TenantEntity tenant = tenantRepository.findById(user.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + user.getTenantId()));

        keycloakAdminGateway.revokeUserSessions(tenant.getSlug(), user.getSubject());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("identityId", user.getId().toString());
        payload.put("tenantId", tenant.getId().toString());
        payload.put("tenantSlug", tenant.getSlug());
        payload.put("employeeCode", user.getEmployeeCode());
        payload.put("issuer", user.getIssuer());
        payload.put("subject", user.getSubject());
        payload.put("reason", "admin_revoke_sessions");

        OutboxEventEntity outboxEvent = Objects.requireNonNull(transactionTemplate.execute(status -> {
            IdentityRecordEntity managed = identityRecordRepository.findById(userId)
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));
            long floorVersion = Math.max(
                    managed.getSourceVersion(),
                    managed.getVersion() != null ? managed.getVersion() : 0L
            );
            long eventVersion = outboxService.nextEventVersionForSubject(
                    managed.getIssuer(),
                    managed.getSubject(),
                    floorVersion
            );
            return outboxService.enqueueEvent(
                    tenant.getId(),
                    tenant.getSlug(),
                    managed.getIssuer(),
                    managed.getSubject(),
                    "SESSION_REVOKED",
                    eventVersion,
                    payload
            );
        }));

        recordAudit(CorrelationIdFilter.currentCorrelationId(), null, actor, tenant.getId(),
                "USER_REVOKE_SESSIONS", user.getId().toString(), "SUCCESS",
                Map.of("employeeCode", user.getEmployeeCode(),
                        "subject", user.getSubject(),
                        "outboxEventId", outboxEvent.getEventId()));

        return new RevokeSessionsResult("SESSION_REVOKED", user.getId(), outboxEvent.getEventId());
    }

    public ResetMfaResult resetMfa(AdminPrincipal actor, UUID userId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(userId, "userId must not be null");

        requireSecurityOrAdminMutatorRole(actor, null, "USER_RESET_MFA", null);
        IdentityRecordEntity user = identityRecordRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));
        adminPrincipalResolver.assertCanAccessTenant(actor, user.getTenantId(), "USER_RESET_MFA", null);
        assertCanMutateTargetIdentity(actor, user, "USER_RESET_MFA", null);
        stepUpMfaGuard.requireFreshMfa(actor);

        if (user.getStatus() == IdentityStatus.DELETED) {
            throw new ConflictException("Cannot reset MFA for a DELETED identity: " + userId);
        }

        TenantEntity tenant = tenantRepository.findById(user.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + user.getTenantId()));

        keycloakAdminGateway.revokeUserSessions(tenant.getSlug(), user.getSubject());
        keycloakAdminGateway.sendExecuteActionsEmail(tenant.getSlug(), user.getSubject(), MFA_RESET_ACTIONS);

        recordAudit(CorrelationIdFilter.currentCorrelationId(), null, actor, tenant.getId(),
                "USER_RESET_MFA", user.getId().toString(), "SUCCESS",
                Map.of("employeeCode", user.getEmployeeCode(),
                        "subject", user.getSubject(),
                        "actions", MFA_RESET_ACTIONS));

        return new ResetMfaResult("MFA_RESET_INITIATED", user.getId());
    }

    public UserApprovalSubmission requestDelete(AdminPrincipal requester, UUID userId, String operationId) {
        Objects.requireNonNull(requester, "requester must not be null");
        Objects.requireNonNull(userId, "userId must not be null");

        // 1. Role check & tenant scope FIRST
        requireAdminMutatorRole(requester, null, "USER_DELETE", operationId);
        IdentityRecordEntity user = identityRecordRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));
        adminPrincipalResolver.assertCanAccessTenant(requester, user.getTenantId(), "USER_DELETE", operationId);
        assertCanMutateTargetIdentity(requester, user, "USER_DELETE", operationId);
        stepUpMfaGuard.requireFreshMfa(requester);

        String correlationId = CorrelationIdFilter.currentCorrelationId();

        // 2. Legal hold guard
        if (user.isLegalHold()) {
            recordAudit(correlationId, operationId, requester, user.getTenantId(),
                    "USER_DELETE", user.getId().toString(), "DENIED",
                    Map.of("reason", "LEGAL_HOLD", "employeeCode", user.getEmployeeCode()));
            throw new ConflictException(
                    "LEGAL_HOLD: Identity " + user.getEmployeeCode() + " is under legal hold and cannot be deleted"
            );
        }

        // 3. Last active TENANT_ADMIN guard
        if (isLastActiveTenantAdmin(user)) {
            recordAudit(correlationId, operationId, requester, user.getTenantId(),
                    "USER_DELETE", user.getId().toString(), "DENIED",
                    Map.of("reason", "LAST_ADMIN", "employeeCode", user.getEmployeeCode()));
            throw new ConflictException(
                    "LAST_ADMIN: Cannot delete the last active TENANT_ADMIN of tenant " + user.getTenantId()
            );
        }

        if (user.getStatus() == IdentityStatus.DELETED || user.getStatus() == IdentityStatus.DELETING) {
            throw new ConflictException(
                    "Identity " + user.getEmployeeCode() + " cannot be deleted from status=" + user.getStatus()
            );
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("identityId", user.getId().toString());
        payload.put("tenantId", user.getTenantId().toString());
        payload.put("employeeCode", user.getEmployeeCode());
        payload.put("issuer", user.getIssuer());
        payload.put("subject", user.getSubject());

        ApprovalRequestEntity approval = approvalService.submitRequest(
                requester,
                ActionType.USER_DELETE,
                user.getTenantId(),
                user.getId().toString(),
                toJson(payload),
                operationId
        );

        IdentityRecordEntity reloaded = identityRecordRepository.findById(user.getId()).orElse(user);
        return new UserApprovalSubmission(reloaded, approval);
    }

    public FinalizeUserDeleteResult finalizeDelete(AdminPrincipal actor, UUID userId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(userId, "userId must not be null");

        // 1. Role check & tenant scope FIRST
        requireAdminMutatorRole(actor, null, "USER_DELETE_FINALIZE", null);
        IdentityRecordEntity user = identityRecordRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));
        adminPrincipalResolver.assertCanAccessTenant(actor, user.getTenantId(), "USER_DELETE_FINALIZE", null);
        assertCanMutateTargetIdentity(actor, user, "USER_DELETE_FINALIZE", null);

        if (user.isLegalHold()) {
            throw new ConflictException("LEGAL_HOLD: Identity " + user.getEmployeeCode() + " is under legal hold");
        }
        if (isLastActiveTenantAdmin(user)) {
            throw new ConflictException(
                    "LAST_ADMIN: Cannot finalize deletion of the last active TENANT_ADMIN of tenant " + user.getTenantId()
            );
        }
        if (user.getStatus() != IdentityStatus.DELETING) {
            throw new ConflictException(
                    "Identity " + user.getEmployeeCode()
                            + " must be in DELETING status to finalize deletion (status=" + user.getStatus() + ")"
            );
        }

        List<OutboxEventEntity> subjectDisabledEvents = outboxService.listOutboxEvents(user.getTenantId()).stream()
                .filter(e -> "USER_DISABLED".equals(e.getEventType())
                        && Objects.equals(user.getSubject(), e.getSubject()))
                .toList();

        if (subjectDisabledEvents.isEmpty()) {
            throw new ConflictException("Missing USER_DISABLED outbox event for identity " + userId);
        }

        List<OutboxEventEntity> deleteDisabledEvents = subjectDisabledEvents.stream()
                .filter(e -> isDeleteReason(e.getPayloadJson()))
                .toList();
        List<OutboxEventEntity> eventsToCheck = deleteDisabledEvents.isEmpty()
                ? subjectDisabledEvents
                : deleteDisabledEvents;

        boolean allAcked = eventsToCheck.stream()
                .allMatch(event -> outboxService.areAllDeliveriesAcked(event.getEventId()));

        if (!allAcked) {
            return new FinalizeUserDeleteResult(user, "PENDING_ACK", false);
        }

        TenantEntity tenant = tenantRepository.findById(user.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + user.getTenantId()));

        keycloakAdminGateway.deleteUser(tenant.getSlug(), user.getSubject());

        Instant now = Instant.now();
        IdentityRecordEntity deleted = Objects.requireNonNull(transactionTemplate.execute(status -> {
            List<AdminBindingEntity> activeBindings = adminBindingRepository
                    .findAllByIssuerAndSubjectAndActiveTrue(user.getIssuer(), user.getSubject());
            for (AdminBindingEntity binding : activeBindings) {
                binding.setActive(false);
            }
            if (!activeBindings.isEmpty()) {
                adminBindingRepository.saveAllAndFlush(activeBindings);
            }

            IdentityRecordEntity managed = identityRecordRepository.findById(userId)
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));
            managed.setEmail("deleted-" + managed.getId() + "@anonymized.local");
            managed.setFullName("Deleted User");
            managed.setStatus(IdentityStatus.DELETED);
            managed.setUpdatedAt(now);
            return identityRecordRepository.saveAndFlush(managed);
        }));

        recordAudit(CorrelationIdFilter.currentCorrelationId(), null, actor, deleted.getTenantId(),
                "USER_DELETE_FINALIZE", deleted.getId().toString(), "DELETED",
                Map.of("employeeCode", deleted.getEmployeeCode(),
                        "subject", deleted.getSubject(),
                        "anonymized", true));

        return new FinalizeUserDeleteResult(deleted, "DELETED", true);
    }

    boolean isLastActiveTenantAdmin(IdentityRecordEntity user) {
        return tenantAdminGuard.isLastActiveTenantAdmin(user.getTenantId(), user.getIssuer(), user.getSubject());
    }

    private UUID resolveTargetTenantId(AdminPrincipal actor, UUID requestedTenantId) {
        if (actor.isGlobal()) {
            if (requestedTenantId == null) {
                throw new IllegalArgumentException("tenantId is required for global admins");
            }
            return requestedTenantId;
        }
        return requestedTenantId != null ? requestedTenantId : actor.tenantId();
    }

    private void requireSecurityOrAdminMutatorRole(AdminPrincipal actor, UUID tenantId, String action, String operationId) {
        if (actor.role() != AdminRole.GLOBAL_ADMIN
                && actor.role() != AdminRole.SECURITY_APPROVER
                && actor.role() != AdminRole.TENANT_ADMIN) {
            recordAudit(CorrelationIdFilter.currentCorrelationId(), operationId, actor, tenantId,
                    action, null, "DENIED",
                    Map.of("reason", "admin_role_not_allowed", "role", actor.role().name()));
            throw new ForbiddenException("Role " + actor.role() + " is not permitted for " + action);
        }
    }

    private void requireAdminMutatorRole(AdminPrincipal actor, UUID tenantId, String action, String operationId) {
        if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.TENANT_ADMIN) {
            recordAudit(CorrelationIdFilter.currentCorrelationId(), operationId, actor, tenantId,
                    action, null, "DENIED",
                    Map.of("reason", "admin_role_not_allowed", "role", actor.role().name()));
            throw new ForbiddenException("Role " + actor.role() + " is not permitted for " + action);
        }
    }

    private List<IdentityRecordEntity> filterCompanyOwnersOnly(
            List<IdentityRecordEntity> rows,
            UUID scopedTenantId
    ) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<AdminBindingEntity> activeTenantAdmins = scopedTenantId != null
                ? adminBindingRepository.findByTenantIdAndActiveTrue(scopedTenantId)
                : adminBindingRepository.findByRoleAndActiveTrue(AdminRole.TENANT_ADMIN);
        List<AdminBindingEntity> activeGlobalAdmins = loadActiveGlobalAdmins();
        return rows.stream()
                .filter(identity -> CompanyOwnerIdentityMatcher.isCompanyOwnerIdentity(
                        identity, activeTenantAdmins, activeGlobalAdmins))
                .toList();
    }

    private List<IdentityRecordEntity> filterOutGlobalAdmins(List<IdentityRecordEntity> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<AdminBindingEntity> activeGlobalAdmins = loadActiveGlobalAdmins();
        return rows.stream()
                .filter(identity -> !GlobalAdminIdentityMatcher.isGlobalAdminIdentity(identity, activeGlobalAdmins))
                .toList();
    }

    private void assertCanMutateTargetIdentity(
            AdminPrincipal actor,
            IdentityRecordEntity target,
            String action,
            String operationId
    ) {
        List<AdminBindingEntity> activeGlobalAdmins = loadActiveGlobalAdmins();
        if (actor.isGlobal()) {
            List<AdminBindingEntity> tenantBindings =
                    adminBindingRepository.findByTenantIdAndActiveTrue(target.getTenantId());
            if (!CompanyOwnerIdentityMatcher.isCompanyOwnerIdentity(target, tenantBindings, activeGlobalAdmins)) {
                recordAudit(CorrelationIdFilter.currentCorrelationId(), operationId, actor, target.getTenantId(),
                        action, target.getId().toString(), "DENIED",
                        Map.of(
                                "reason", "tenant_employee_private",
                                "actorRole", actor.role().name(),
                                "employeeCode", target.getEmployeeCode()
                        ));
                throw new ForbiddenException(
                        "TENANT_EMPLOYEE_PRIVATE: Platform administrators can only manage Company Owner accounts; internal company employees are private to their Company Owner"
                );
            }
            return;
        }
        if (GlobalAdminIdentityMatcher.isGlobalAdminIdentity(target, activeGlobalAdmins)) {
            recordAudit(CorrelationIdFilter.currentCorrelationId(), operationId, actor, target.getTenantId(),
                    action, target.getId().toString(), "DENIED",
                    Map.of(
                            "reason", "global_admin_target_forbidden",
                            "actorRole", actor.role().name(),
                            "employeeCode", target.getEmployeeCode()
                    ));
            throw new ForbiddenException(
                    "GLOBAL_ADMIN_PROTECTED: Cannot perform " + action + " on a platform Superadmin account"
            );
        }
    }

    private List<AdminBindingEntity> loadActiveGlobalAdmins() {
        List<AdminBindingEntity> bindings = adminBindingRepository.findByRoleAndActiveTrue(AdminRole.GLOBAL_ADMIN);
        return bindings != null ? bindings : List.of();
    }

    private void recordAudit(
            String correlationId,
            String operationId,
            AdminPrincipal actor,
            UUID tenantId,
            String action,
            String targetId,
            String outcome,
            Map<String, Object> details
    ) {
        auditService.record(new AuditRecordCmd(
                correlationId,
                operationId,
                actor.issuer(),
                actor.subject(),
                tenantId,
                action,
                "IDENTITY",
                targetId,
                outcome,
                toJson(details)
        ));
    }

    private boolean isDeleteReason(String payloadJson) {
        if (!StringUtils.hasText(payloadJson)) {
            return false;
        }
        try {
            String reason = objectMapper.readTree(payloadJson).path("reason").asText("");
            return "user_delete".equals(reason) || "hrm_user_deleted".equals(reason);
        } catch (JsonProcessingException ignored) {
            return false;
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    public record CreateLocalUserCmd(
            UUID tenantId,
            String employeeCode,
            String email,
            String firstName,
            String lastName
    ) {
    }

    public record UpdateUserCmd(
            String email,
            String firstName,
            String lastName,
            Boolean legalHold,
            Long expectedVersion
    ) {
    }

    public record RevokeSessionsResult(
            String status,
            UUID identityId,
            String outboxEventId
    ) {
    }

    public record ResetMfaResult(
            String status,
            UUID identityId
    ) {
    }

    public record UserApprovalSubmission(
            IdentityRecordEntity user,
            ApprovalRequestEntity approvalRequest
    ) {
    }

    public record FinalizeUserDeleteResult(
            IdentityRecordEntity user,
            String outcome,
            boolean finalized
    ) {
    }
}
