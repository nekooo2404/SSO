package vn.company.sso.management.identity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class HrmSyncService {

    private static final Logger log = LoggerFactory.getLogger(HrmSyncService.class);
    public static final List<String> ONBOARDING_REQUIRED_ACTIONS = List.of("UPDATE_PASSWORD", "CONFIGURE_TOTP");

    private final TenantRepository tenantRepository;
    private final IdentityRecordRepository identityRecordRepository;
    private final TenantAdminGuard tenantAdminGuard;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public HrmSyncService(
            TenantRepository tenantRepository,
            IdentityRecordRepository identityRecordRepository,
            TenantAdminGuard tenantAdminGuard,
            KeycloakAdminGateway keycloakAdminGateway,
            OutboxService outboxService,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.tenantAdminGuard = Objects.requireNonNull(tenantAdminGuard);
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    public HrmSyncResult processEvent(HrmIdentityEventRequest request, String idempotencyKey) {
        Objects.requireNonNull(request, "request must not be null");
        if (!StringUtils.hasText(request.tenantSlug())) {
            throw new IllegalArgumentException("tenantSlug must not be blank");
        }
        if (!StringUtils.hasText(request.employeeCode())) {
            throw new IllegalArgumentException("employeeCode must not be blank");
        }
        if (request.eventType() == null) {
            throw new IllegalArgumentException("eventType must not be null");
        }
        if (request.sourceVersion() < 0) {
            throw new IllegalArgumentException("sourceVersion must be >= 0");
        }

        String tenantSlug = request.tenantSlug().trim();
        String employeeCode = request.employeeCode().trim();
        String operationId = resolveOperationId(request.operationId(), idempotencyKey);
        String correlationId = CorrelationIdFilter.currentCorrelationId();
        ActorInfo actor = currentActor();

        TenantEntity tenant = tenantRepository.findBySlug(tenantSlug)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantSlug));

        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            recordAudit(correlationId, operationId, actor, tenant.getId(),
                    "HRM_" + request.eventType().name(), null, "DENIED",
                    Map.of("reason", "tenant_not_active", "tenantSlug", tenantSlug,
                            "tenantStatus", tenant.getStatus().name(), "employeeCode", employeeCode));
            throw new ConflictException(
                    "Tenant " + tenantSlug + " is not ACTIVE (status=" + tenant.getStatus() + ")"
            );
        }

        Optional<IdentityRecordEntity> existingOpt =
                identityRecordRepository.findByTenantIdAndEmployeeCode(tenant.getId(), employeeCode);
        if (existingOpt.isEmpty() && StringUtils.hasText(request.email())) {
            existingOpt = identityRecordRepository.findByTenantIdAndEmailIgnoreCase(
                    tenant.getId(),
                    request.email().trim()
            );
        }

        if (existingOpt.isPresent()) {
            IdentityRecordEntity existing = existingOpt.get();
            if (existing.getIdentitySource() == IdentitySource.HRM
                    && existing.getSourceVersion() >= request.sourceVersion()) {
                recordAudit(correlationId, operationId, actor, tenant.getId(),
                        "HRM_" + request.eventType().name(), existing.getId().toString(),
                        HrmSyncResult.OUTCOME_IGNORED_STALE,
                        Map.of("employeeCode", employeeCode,
                                "existingSourceVersion", existing.getSourceVersion(),
                                "incomingSourceVersion", request.sourceVersion()));
                return new HrmSyncResult(
                        HrmSyncResult.OUTCOME_IGNORED_STALE,
                        operationId,
                        existing.getId(),
                        tenant.getId(),
                        existing.getEmployeeCode(),
                        existing.getIssuer(),
                        existing.getSubject(),
                        existing.getStatus(),
                        existing.getSourceVersion(),
                        null
                );
            }
            if (existing.getStatus() == IdentityStatus.DELETED) {
                throw new ConflictException(
                        "Identity " + employeeCode + " is already DELETED and cannot be modified"
                );
            }
        }

        return switch (request.eventType()) {
            case USER_CREATED -> existingOpt.isPresent()
                    ? handleUserUpdated(tenant, existingOpt, request, employeeCode, operationId, correlationId, actor)
                    : handleUserCreated(tenant, existingOpt, request, employeeCode, operationId, correlationId, actor);
            case USER_UPDATED -> handleUserUpdated(tenant, existingOpt, request, employeeCode, operationId, correlationId, actor);
            case USER_DISABLED -> handleUserDisabled(tenant, existingOpt, request, employeeCode, operationId, correlationId, actor);
            case USER_ENABLED -> handleUserEnabled(tenant, existingOpt, request, employeeCode, operationId, correlationId, actor);
            case USER_DELETED -> handleUserDeleted(tenant, existingOpt, request, employeeCode, operationId, correlationId, actor);
        };
    }

    private HrmSyncResult handleUserCreated(
            TenantEntity tenant,
            Optional<IdentityRecordEntity> existingOpt,
            HrmIdentityEventRequest request,
            String employeeCode,
            String operationId,
            String correlationId,
            ActorInfo actor
    ) {
        if (existingOpt.isPresent()) {
            throw new ConflictException("Identity already exists for employeeCode=" + employeeCode);
        }
        if (!StringUtils.hasText(request.email())) {
            throw new IllegalArgumentException("email must not be blank for USER_CREATED");
        }

        String email = request.email().trim();
        String firstName = trimToEmpty(request.firstName());
        String lastName = trimToEmpty(request.lastName());
        String fullName = composeFullName(firstName, lastName, employeeCode);

        List<String> onboardingActions = "DISABLED".equalsIgnoreCase(tenant.getMfaPolicy())
                ? List.of("UPDATE_PASSWORD")
                : ONBOARDING_REQUIRED_ACTIONS;
        String subject = keycloakAdminGateway.createUser(
                tenant.getSlug(),
                new KeycloakUserRequest(
                        employeeCode,
                        email,
                        firstName,
                        lastName,
                        true,
                        onboardingActions
                )
        );

        try {
            keycloakAdminGateway.sendExecuteActionsEmail(
                    tenant.getSlug(),
                    subject,
                    onboardingActions
            );
        } catch (RuntimeException ex) {
            log.warn("Failed to send Keycloak execute-actions email for tenant={} employeeCode={} sub={}: {}",
                    tenant.getSlug(), employeeCode, subject, ex.getMessage());
            recordAudit(correlationId, operationId, actor, tenant.getId(),
                    "HRM_USER_CREATED_EMAIL", subject, "WARNING",
                    Map.of("employeeCode", employeeCode,
                            "subject", subject,
                            "warning", "execute_actions_email_failed",
                            "error", ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName()));
        }

        PersistedWithOutbox persisted = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            IdentityRecordEntity entity = new IdentityRecordEntity(
                    UUID.randomUUID(),
                    tenant.getId(),
                    employeeCode,
                    tenant.getIssuerUrl(),
                    subject,
                    email,
                    fullName,
                    IdentitySource.HRM,
                    request.sourceVersion(),
                    IdentityStatus.ACTIVE,
                    false,
                    now,
                    now
            );
            entity = identityRecordRepository.saveAndFlush(entity);

            OutboxEventEntity outboxEvent = outboxService.enqueueEvent(
                    tenant.getId(),
                    tenant.getSlug(),
                    entity.getIssuer(),
                    entity.getSubject(),
                    "USER_CREATED",
                    request.sourceVersion(),
                    buildIdentityOutboxPayload(entity, tenant, operationId, "hrm_user_created")
            );
            return new PersistedWithOutbox(entity, outboxEvent);
        }));

        recordAudit(correlationId, operationId, actor, tenant.getId(),
                "HRM_USER_CREATED", persisted.entity().getId().toString(), "SUCCESS",
                Map.of("employeeCode", employeeCode,
                        "subject", subject,
                        "sourceVersion", request.sourceVersion(),
                        "outboxEventId", persisted.outboxEvent().getEventId()));

        return toProcessedResult(operationId, persisted);
    }

    private HrmSyncResult handleUserUpdated(
            TenantEntity tenant,
            Optional<IdentityRecordEntity> existingOpt,
            HrmIdentityEventRequest request,
            String employeeCode,
            String operationId,
            String correlationId,
            ActorInfo actor
    ) {
        IdentityRecordEntity existing = existingOpt.orElseThrow(() ->
                new NotFoundException("Identity not found for employeeCode=" + employeeCode + " in tenant " + tenant.getSlug()));

        if (existing.getStatus() == IdentityStatus.DELETING) {
            throw new ConflictException("Identity " + employeeCode + " is in DELETING status and cannot be updated");
        }

        String updatedEmail = StringUtils.hasText(request.email()) ? request.email().trim() : existing.getEmail();
        String firstName = request.firstName() != null ? request.firstName().trim() : firstPart(existing.getFullName());
        String lastName = request.lastName() != null ? request.lastName().trim() : lastPart(existing.getFullName());
        String updatedFullName = (request.firstName() != null || request.lastName() != null)
                ? composeFullName(firstName, lastName, existing.getFullName())
                : existing.getFullName();

        keycloakAdminGateway.updateUser(
                tenant.getSlug(),
                existing.getSubject(),
                new KeycloakUserRequest(
                        existing.getEmployeeCode(),
                        updatedEmail,
                        firstName,
                        lastName,
                        existing.getStatus() == IdentityStatus.ACTIVE,
                        null
                )
        );

        PersistedWithOutbox persisted = Objects.requireNonNull(transactionTemplate.execute(status -> {
            IdentityRecordEntity managed = identityRecordRepository.findByIdForUpdate(existing.getId())
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + existing.getId()));
            if (managed.getStatus() == IdentityStatus.DELETED || managed.getStatus() == IdentityStatus.DELETING) {
                return PersistedWithOutbox.conflict(
                        managed,
                        "Identity " + employeeCode + " is in " + managed.getStatus() + " status and cannot be updated"
                );
            }
            if (managed.getSourceVersion() >= request.sourceVersion()) {
                return PersistedWithOutbox.stale(managed);
            }
            managed.setEmail(updatedEmail);
            managed.setFullName(updatedFullName);
            managed.setSourceVersion(request.sourceVersion());
            managed.setUpdatedAt(Instant.now());
            managed = identityRecordRepository.saveAndFlush(managed);

            long eventVersion = outboxService.nextEventVersionForSubject(
                    managed.getIssuer(),
                    managed.getSubject(),
                    Math.max(0L, request.sourceVersion() - 1L)
            );
            OutboxEventEntity outboxEvent = outboxService.enqueueEvent(
                    tenant.getId(),
                    tenant.getSlug(),
                    managed.getIssuer(),
                    managed.getSubject(),
                    "USER_UPDATED",
                    eventVersion,
                    buildIdentityOutboxPayload(managed, tenant, operationId, "hrm_user_updated")
            );
            return PersistedWithOutbox.processed(managed, outboxEvent);
        }));

        if (persisted.conflictMessage() != null) {
            reconcileKeycloakEnabledFromState(tenant.getSlug(), persisted.entity());
            throw new ConflictException(persisted.conflictMessage());
        }
        if (persisted.outboxEvent() == null) {
            reconcileKeycloakProfileFromState(tenant.getSlug(), persisted.entity());
            return toStaleResult(operationId, persisted.entity());
        }

        recordAudit(correlationId, operationId, actor, tenant.getId(),
                "HRM_USER_UPDATED", persisted.entity().getId().toString(), "SUCCESS",
                Map.of("employeeCode", employeeCode,
                        "subject", persisted.entity().getSubject(),
                        "sourceVersion", request.sourceVersion(),
                        "outboxEventId", persisted.outboxEvent().getEventId()));

        return toProcessedResult(operationId, persisted);
    }

    private HrmSyncResult handleUserDisabled(
            TenantEntity tenant,
            Optional<IdentityRecordEntity> existingOpt,
            HrmIdentityEventRequest request,
            String employeeCode,
            String operationId,
            String correlationId,
            ActorInfo actor
    ) {
        IdentityRecordEntity existing = existingOpt.orElseThrow(() ->
                new NotFoundException("Identity not found for employeeCode=" + employeeCode + " in tenant " + tenant.getSlug()));

        if (existing.isLegalHold()) {
            recordAudit(correlationId, operationId, actor, tenant.getId(),
                    "HRM_USER_DISABLED", existing.getId().toString(), "DENIED",
                    Map.of("reason", "LEGAL_HOLD", "employeeCode", employeeCode));
            throw new ConflictException(
                    "LEGAL_HOLD: Identity " + employeeCode + " is under legal hold and cannot be disabled by HRM"
            );
        }

        if (tenantAdminGuard.isCompanyOwner(tenant.getId(), existing.getIssuer(), existing.getSubject())) {
            recordAudit(correlationId, operationId, actor, tenant.getId(),
                    "HRM_USER_DISABLED", existing.getId().toString(), "DENIED",
                    Map.of("reason", "COMPANY_OWNER_PROTECTED", "employeeCode", employeeCode));
            throw new ConflictException(
                    "COMPANY_OWNER_PROTECTED: HRM cannot disable an active Company Owner"
            );
        }

        if (tenantAdminGuard.isLastActiveTenantAdmin(tenant.getId(), existing.getIssuer(), existing.getSubject())) {
            recordAudit(correlationId, operationId, actor, tenant.getId(),
                    "HRM_USER_DISABLED", existing.getId().toString(), "DENIED",
                    Map.of("reason", "LAST_ADMIN", "employeeCode", employeeCode));
            throw new ConflictException(
                    "LAST_ADMIN: HRM cannot disable the last active TENANT_ADMIN"
            );
        }

        keycloakAdminGateway.setUserEnabled(tenant.getSlug(), existing.getSubject(), false);
        keycloakAdminGateway.revokeUserSessions(tenant.getSlug(), existing.getSubject());

        PersistedWithOutbox persisted = Objects.requireNonNull(transactionTemplate.execute(status -> {
            IdentityRecordEntity managed = identityRecordRepository.findByIdForUpdate(existing.getId())
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + existing.getId()));
            if (managed.getStatus() == IdentityStatus.DELETED) {
                return PersistedWithOutbox.conflict(
                        managed,
                        "Identity " + employeeCode + " is already DELETED and cannot be disabled"
                );
            }
            if (managed.getSourceVersion() >= request.sourceVersion()) {
                return PersistedWithOutbox.stale(managed);
            }
            if (managed.getStatus() != IdentityStatus.DELETING) {
                managed.setStatus(IdentityStatus.DISABLED);
            }
            managed.setSourceVersion(request.sourceVersion());
            managed.setUpdatedAt(Instant.now());
            managed = identityRecordRepository.saveAndFlush(managed);

            long eventVersion = outboxService.nextEventVersionForSubject(
                    managed.getIssuer(),
                    managed.getSubject(),
                    Math.max(0L, request.sourceVersion() - 1L)
            );
            OutboxEventEntity outboxEvent = outboxService.enqueueEvent(
                    tenant.getId(),
                    tenant.getSlug(),
                    managed.getIssuer(),
                    managed.getSubject(),
                    "USER_DISABLED",
                    eventVersion,
                    buildIdentityOutboxPayload(managed, tenant, operationId, "hrm_user_disabled")
            );
            return PersistedWithOutbox.processed(managed, outboxEvent);
        }));

        if (persisted.conflictMessage() != null) {
            throw new ConflictException(persisted.conflictMessage());
        }
        if (persisted.outboxEvent() == null) {
            reconcileKeycloakEnabledFromState(tenant.getSlug(), persisted.entity());
            return toStaleResult(operationId, persisted.entity());
        }

        recordAudit(correlationId, operationId, actor, tenant.getId(),
                "HRM_USER_DISABLED", persisted.entity().getId().toString(), "SUCCESS",
                Map.of("employeeCode", employeeCode,
                        "subject", persisted.entity().getSubject(),
                        "sourceVersion", request.sourceVersion(),
                        "outboxEventId", persisted.outboxEvent().getEventId()));

        return toProcessedResult(operationId, persisted);
    }

    private HrmSyncResult handleUserEnabled(
            TenantEntity tenant,
            Optional<IdentityRecordEntity> existingOpt,
            HrmIdentityEventRequest request,
            String employeeCode,
            String operationId,
            String correlationId,
            ActorInfo actor
    ) {
        IdentityRecordEntity existing = existingOpt.orElseThrow(() ->
                new NotFoundException("Identity not found for employeeCode=" + employeeCode + " in tenant " + tenant.getSlug()));

        if (existing.getStatus() == IdentityStatus.DELETING) {
            throw new ConflictException("Identity " + employeeCode + " is in DELETING status and cannot be re-enabled");
        }

        // Only re-enable identity in Keycloak; never grant app roles or admin bindings.
        keycloakAdminGateway.setUserEnabled(tenant.getSlug(), existing.getSubject(), true);

        PersistedWithOutbox persisted = Objects.requireNonNull(transactionTemplate.execute(status -> {
            IdentityRecordEntity managed = identityRecordRepository.findByIdForUpdate(existing.getId())
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + existing.getId()));
            if (managed.getStatus() == IdentityStatus.DELETED || managed.getStatus() == IdentityStatus.DELETING) {
                return PersistedWithOutbox.conflict(
                        managed,
                        "Identity " + employeeCode + " is in " + managed.getStatus() + " status and cannot be re-enabled"
                );
            }
            if (managed.getSourceVersion() >= request.sourceVersion()) {
                return PersistedWithOutbox.stale(managed);
            }
            managed.setStatus(IdentityStatus.ACTIVE);
            managed.setSourceVersion(request.sourceVersion());
            managed.setUpdatedAt(Instant.now());
            managed = identityRecordRepository.saveAndFlush(managed);

            long eventVersion = outboxService.nextEventVersionForSubject(
                    managed.getIssuer(),
                    managed.getSubject(),
                    Math.max(0L, request.sourceVersion() - 1L)
            );
            OutboxEventEntity outboxEvent = outboxService.enqueueEvent(
                    tenant.getId(),
                    tenant.getSlug(),
                    managed.getIssuer(),
                    managed.getSubject(),
                    "USER_ENABLED",
                    eventVersion,
                    buildIdentityOutboxPayload(managed, tenant, operationId, "hrm_user_enabled")
            );
            return PersistedWithOutbox.processed(managed, outboxEvent);
        }));

        if (persisted.conflictMessage() != null) {
            reconcileKeycloakEnabledFromState(tenant.getSlug(), persisted.entity());
            throw new ConflictException(persisted.conflictMessage());
        }
        if (persisted.outboxEvent() == null) {
            reconcileKeycloakEnabledFromState(tenant.getSlug(), persisted.entity());
            return toStaleResult(operationId, persisted.entity());
        }

        recordAudit(correlationId, operationId, actor, tenant.getId(),
                "HRM_USER_ENABLED", persisted.entity().getId().toString(), "SUCCESS",
                Map.of("employeeCode", employeeCode,
                        "subject", persisted.entity().getSubject(),
                        "sourceVersion", request.sourceVersion(),
                        "outboxEventId", persisted.outboxEvent().getEventId()));

        return toProcessedResult(operationId, persisted);
    }

    private HrmSyncResult handleUserDeleted(
            TenantEntity tenant,
            Optional<IdentityRecordEntity> existingOpt,
            HrmIdentityEventRequest request,
            String employeeCode,
            String operationId,
            String correlationId,
            ActorInfo actor
    ) {
        IdentityRecordEntity existing = existingOpt.orElseThrow(() ->
                new NotFoundException("Identity not found for employeeCode=" + employeeCode + " in tenant " + tenant.getSlug()));

        if (existing.isLegalHold()) {
            recordAudit(correlationId, operationId, actor, tenant.getId(),
                    "HRM_USER_DELETED", existing.getId().toString(), "DENIED",
                    Map.of("reason", "LEGAL_HOLD", "employeeCode", employeeCode));
            throw new ConflictException(
                    "LEGAL_HOLD: Identity " + employeeCode + " is under legal hold and cannot be deleted"
            );
        }

        if (tenantAdminGuard.isCompanyOwner(tenant.getId(), existing.getIssuer(), existing.getSubject())) {
            recordAudit(correlationId, operationId, actor, tenant.getId(),
                    "HRM_USER_DELETED", existing.getId().toString(), "DENIED",
                    Map.of("reason", "COMPANY_OWNER_PROTECTED", "employeeCode", employeeCode));
            throw new ConflictException(
                    "COMPANY_OWNER_PROTECTED: cannot delete active Company Owner"
            );
        }

        if (tenantAdminGuard.isLastActiveTenantAdmin(tenant.getId(), existing.getIssuer(), existing.getSubject())) {
            recordAudit(correlationId, operationId, actor, tenant.getId(),
                    "HRM_USER_DELETED", existing.getId().toString(), "DENIED",
                    Map.of("reason", "LAST_ADMIN", "employeeCode", employeeCode));
            throw new ConflictException(
                    "LAST_ADMIN: cannot delete last active TENANT_ADMIN"
            );
        }

        keycloakAdminGateway.setUserEnabled(tenant.getSlug(), existing.getSubject(), false);
        keycloakAdminGateway.revokeUserSessions(tenant.getSlug(), existing.getSubject());

        PersistedWithOutbox persisted = Objects.requireNonNull(transactionTemplate.execute(status -> {
            IdentityRecordEntity managed = identityRecordRepository.findByIdForUpdate(existing.getId())
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + existing.getId()));
            if (managed.getStatus() == IdentityStatus.DELETED) {
                return PersistedWithOutbox.conflict(
                        managed,
                        "Identity " + employeeCode + " is already DELETED"
                );
            }
            if (managed.getSourceVersion() >= request.sourceVersion()) {
                return PersistedWithOutbox.stale(managed);
            }
            if (managed.isLegalHold()) {
                return PersistedWithOutbox.conflict(
                        managed,
                        "LEGAL_HOLD: Identity " + employeeCode + " is under legal hold and cannot be deleted"
                );
            }
            if (tenantAdminGuard.isLastActiveTenantAdmin(tenant.getId(), managed.getIssuer(), managed.getSubject())) {
                return PersistedWithOutbox.conflict(
                        managed,
                        "LAST_ADMIN: cannot delete last active TENANT_ADMIN"
                );
            }
            managed.setStatus(IdentityStatus.DELETING);
            managed.setSourceVersion(request.sourceVersion());
            managed.setUpdatedAt(Instant.now());
            managed = identityRecordRepository.saveAndFlush(managed);

            long eventVersion = outboxService.nextEventVersionForSubject(
                    managed.getIssuer(),
                    managed.getSubject(),
                    Math.max(0L, request.sourceVersion() - 1L)
            );
            OutboxEventEntity outboxEvent = outboxService.enqueueEvent(
                    tenant.getId(),
                    tenant.getSlug(),
                    managed.getIssuer(),
                    managed.getSubject(),
                    "USER_DISABLED",
                    eventVersion,
                    buildIdentityOutboxPayload(managed, tenant, operationId, "hrm_user_deleted")
            );
            return PersistedWithOutbox.processed(managed, outboxEvent);
        }));

        if (persisted.conflictMessage() != null) {
            reconcileKeycloakEnabledFromState(tenant.getSlug(), persisted.entity());
            if (persisted.conflictMessage().startsWith("LAST_ADMIN")
                    || persisted.conflictMessage().startsWith("LEGAL_HOLD")) {
                recordAudit(correlationId, operationId, actor, tenant.getId(),
                        "HRM_USER_DELETED", persisted.entity().getId().toString(), "DENIED",
                        Map.of("reason", persisted.conflictMessage().startsWith("LAST_ADMIN") ? "LAST_ADMIN" : "LEGAL_HOLD",
                                "employeeCode", employeeCode));
            }
            throw new ConflictException(persisted.conflictMessage());
        }
        if (persisted.outboxEvent() == null) {
            reconcileKeycloakEnabledFromState(tenant.getSlug(), persisted.entity());
            return toStaleResult(operationId, persisted.entity());
        }

        recordAudit(correlationId, operationId, actor, tenant.getId(),
                "HRM_USER_DELETED", persisted.entity().getId().toString(), "DELETING",
                Map.of("employeeCode", employeeCode,
                        "subject", persisted.entity().getSubject(),
                        "sourceVersion", request.sourceVersion(),
                        "outboxEventId", persisted.outboxEvent().getEventId()));

        return toProcessedResult(operationId, persisted);
    }

    private Map<String, Object> buildIdentityOutboxPayload(
            IdentityRecordEntity entity,
            TenantEntity tenant,
            String operationId,
            String reason
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("identityId", entity.getId().toString());
        payload.put("tenantId", tenant.getId().toString());
        payload.put("tenantSlug", tenant.getSlug());
        payload.put("employeeCode", entity.getEmployeeCode());
        payload.put("issuer", entity.getIssuer());
        payload.put("subject", entity.getSubject());
        payload.put("email", entity.getEmail());
        payload.put("fullName", entity.getFullName());
        payload.put("identitySource", entity.getIdentitySource().name());
        payload.put("sourceVersion", entity.getSourceVersion());
        payload.put("status", entity.getStatus().name());
        payload.put("operationId", operationId);
        payload.put("reason", reason);
        return payload;
    }

    private HrmSyncResult toProcessedResult(String operationId, PersistedWithOutbox persisted) {
        IdentityRecordEntity entity = persisted.entity();
        return new HrmSyncResult(
                HrmSyncResult.OUTCOME_PROCESSED,
                operationId,
                entity.getId(),
                entity.getTenantId(),
                entity.getEmployeeCode(),
                entity.getIssuer(),
                entity.getSubject(),
                entity.getStatus(),
                entity.getSourceVersion(),
                persisted.outboxEvent().getEventId()
        );
    }

    private HrmSyncResult toStaleResult(String operationId, IdentityRecordEntity entity) {
        return new HrmSyncResult(
                HrmSyncResult.OUTCOME_IGNORED_STALE,
                operationId,
                entity.getId(),
                entity.getTenantId(),
                entity.getEmployeeCode(),
                entity.getIssuer(),
                entity.getSubject(),
                entity.getStatus(),
                entity.getSourceVersion(),
                null
        );
    }

    private void recordAudit(
            String correlationId,
            String operationId,
            ActorInfo actor,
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

    private ActorInfo currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            String iss = jwt.getIssuer() != null ? jwt.getIssuer().toString() : jwt.getClaimAsString("iss");
            String sub = jwt.getSubject();
            if (StringUtils.hasText(iss) || StringUtils.hasText(sub)) {
                return new ActorInfo(
                        StringUtils.hasText(iss) ? iss : "hrm:sync",
                        StringUtils.hasText(sub) ? sub : "hrm-inbound"
                );
            }
        }
        return new ActorInfo("hrm:sync", "hrm-inbound");
    }

    private String resolveOperationId(String requestOpId, String idempotencyKey) {
        if (StringUtils.hasText(requestOpId)) {
            return requestOpId.trim();
        }
        if (StringUtils.hasText(idempotencyKey)) {
            return idempotencyKey.trim();
        }
        return UUID.randomUUID().toString();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    public static String composeFullName(String firstName, String lastName, String fallback) {
        String fn = trimToEmpty(firstName);
        String ln = trimToEmpty(lastName);
        if (!fn.isEmpty() && !ln.isEmpty()) {
            return fn + " " + ln;
        }
        if (!fn.isEmpty()) {
            return fn;
        }
        if (!ln.isEmpty()) {
            return ln;
        }
        return fallback;
    }

    public static String firstPart(String fullName) {
        if (!StringUtils.hasText(fullName)) {
            return "";
        }
        String trimmed = fullName.trim();
        int idx = trimmed.indexOf(' ');
        return idx > 0 ? trimmed.substring(0, idx) : trimmed;
    }

    public static String lastPart(String fullName) {
        if (!StringUtils.hasText(fullName)) {
            return "";
        }
        String trimmed = fullName.trim();
        int idx = trimmed.indexOf(' ');
        return idx > 0 ? trimmed.substring(idx + 1).trim() : "";
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private void reconcileKeycloakEnabledFromState(String tenantSlug, IdentityRecordEntity managed) {
        if (managed.getStatus() == IdentityStatus.DELETED) {
            return;
        }
        keycloakAdminGateway.setUserEnabled(
                tenantSlug,
                managed.getSubject(),
                managed.getStatus() == IdentityStatus.ACTIVE
        );
    }

    private void reconcileKeycloakProfileFromState(String tenantSlug, IdentityRecordEntity managed) {
        if (managed.getStatus() == IdentityStatus.DELETED) {
            return;
        }
        keycloakAdminGateway.updateUser(
                tenantSlug,
                managed.getSubject(),
                new KeycloakUserRequest(
                        managed.getEmployeeCode(),
                        managed.getEmail(),
                        firstPart(managed.getFullName()),
                        lastPart(managed.getFullName()),
                        managed.getStatus() == IdentityStatus.ACTIVE,
                        null
                )
        );
    }

    private record ActorInfo(String issuer, String subject) {
    }

    private record PersistedWithOutbox(
            IdentityRecordEntity entity,
            OutboxEventEntity outboxEvent,
            String conflictMessage
    ) {
        PersistedWithOutbox(IdentityRecordEntity entity, OutboxEventEntity outboxEvent) {
            this(entity, outboxEvent, null);
        }

        static PersistedWithOutbox processed(IdentityRecordEntity entity, OutboxEventEntity outboxEvent) {
            return new PersistedWithOutbox(entity, outboxEvent, null);
        }

        static PersistedWithOutbox stale(IdentityRecordEntity entity) {
            return new PersistedWithOutbox(entity, null, null);
        }

        static PersistedWithOutbox conflict(IdentityRecordEntity entity, String message) {
            return new PersistedWithOutbox(entity, null, message);
        }
    }
}
