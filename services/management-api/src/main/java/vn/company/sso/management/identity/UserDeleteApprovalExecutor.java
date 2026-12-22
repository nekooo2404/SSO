package vn.company.sso.management.identity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Component
public class UserDeleteApprovalExecutor implements ApprovalActionExecutor {

    private final IdentityRecordRepository identityRecordRepository;
    private final TenantRepository tenantRepository;
    private final AdminBindingRepository adminBindingRepository;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public UserDeleteApprovalExecutor(
            IdentityRecordRepository identityRecordRepository,
            TenantRepository tenantRepository,
            AdminBindingRepository adminBindingRepository,
            KeycloakAdminGateway keycloakAdminGateway,
            OutboxService outboxService,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    @Override
    public ActionType supportedAction() {
        return ActionType.USER_DELETE;
    }

    @Override
    public void execute(ApprovalRequestEntity request, AdminPrincipal actor) {
        UUID userId = parseUserId(request.getTargetId());
        IdentityRecordEntity user = identityRecordRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));

        if (request.getTenantId() != null && !request.getTenantId().equals(user.getTenantId())) {
            throw new ConflictException(
                    "Approval request tenant " + request.getTenantId()
                            + " does not match identity tenant " + user.getTenantId()
            );
        }

        String correlationId = CorrelationIdFilter.currentCorrelationId();

        if (user.isLegalHold()) {
            auditService.record(new AuditRecordCmd(
                    correlationId,
                    request.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    user.getTenantId(),
                    ActionType.USER_DELETE.name(),
                    "IDENTITY",
                    user.getId().toString(),
                    "DENIED",
                    toJson(Map.of("reason", "LEGAL_HOLD", "employeeCode", user.getEmployeeCode()))
            ));
            throw new ConflictException(
                    "LEGAL_HOLD: Identity " + user.getEmployeeCode() + " is under legal hold and cannot be deleted"
            );
        }

        if (isLastActiveTenantAdmin(user)) {
            auditService.record(new AuditRecordCmd(
                    correlationId,
                    request.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    user.getTenantId(),
                    ActionType.USER_DELETE.name(),
                    "IDENTITY",
                    user.getId().toString(),
                    "DENIED",
                    toJson(Map.of("reason", "LAST_ADMIN", "employeeCode", user.getEmployeeCode()))
            ));
            throw new ConflictException(
                    "LAST_ADMIN: Cannot delete the last active TENANT_ADMIN of tenant " + user.getTenantId()
            );
        }

        if (user.getStatus() == IdentityStatus.DELETED) {
            throw new ConflictException("Identity " + user.getEmployeeCode() + " is already DELETED");
        }

        TenantEntity tenant = tenantRepository.findById(user.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + user.getTenantId()));

        keycloakAdminGateway.setUserEnabled(tenant.getSlug(), user.getSubject(), false);
        keycloakAdminGateway.revokeUserSessions(tenant.getSlug(), user.getSubject());

        OutboxEventEntity outboxEvent = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            IdentityRecordEntity managed = identityRecordRepository.findById(userId)
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + userId));
            if (managed.isLegalHold()) {
                throw new ConflictException(
                        "LEGAL_HOLD: Identity " + managed.getEmployeeCode() + " is under legal hold"
                );
            }
            if (managed.getStatus() == IdentityStatus.DELETED) {
                throw new ConflictException("Identity " + managed.getEmployeeCode() + " is already DELETED");
            }
            managed.setStatus(IdentityStatus.DELETING);
            managed.setUpdatedAt(now);
            identityRecordRepository.saveAndFlush(managed);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("identityId", managed.getId().toString());
            payload.put("tenantId", tenant.getId().toString());
            payload.put("tenantSlug", tenant.getSlug());
            payload.put("employeeCode", managed.getEmployeeCode());
            payload.put("issuer", managed.getIssuer());
            payload.put("subject", managed.getSubject());
            payload.put("operationId", request.getOperationId());
            payload.put("reason", "user_delete");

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
                    "USER_DISABLED",
                    eventVersion,
                    payload
            );
        }));

        auditService.record(new AuditRecordCmd(
                correlationId,
                request.getOperationId(),
                actor.issuer(),
                actor.subject(),
                user.getTenantId(),
                ActionType.USER_DELETE.name(),
                "IDENTITY",
                user.getId().toString(),
                "DELETING",
                toJson(Map.of(
                        "employeeCode", user.getEmployeeCode(),
                        "subject", user.getSubject(),
                        "eventId", outboxEvent.getEventId()
                ))
        ));
    }

    private boolean isLastActiveTenantAdmin(IdentityRecordEntity user) {
        List<AdminBindingEntity> activeBindings = adminBindingRepository
                .findAllByIssuerAndSubjectAndActiveTrue(user.getIssuer(), user.getSubject());
        boolean isTenantAdmin = activeBindings.stream()
                .anyMatch(b -> b.getRole() == AdminRole.TENANT_ADMIN
                        && user.getTenantId().equals(b.getTenantId()));
        if (!isTenantAdmin) {
            return false;
        }
        return adminBindingRepository.countByTenantIdAndRoleAndActiveTrue(
                user.getTenantId(), AdminRole.TENANT_ADMIN
        ) <= 1;
    }

    private UUID parseUserId(String targetId) {
        if (targetId == null || targetId.isBlank()) {
            throw new IllegalArgumentException("Approval request missing identity targetId");
        }
        try {
            return UUID.fromString(targetId.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid identity targetId UUID: " + targetId, ex);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }
}
