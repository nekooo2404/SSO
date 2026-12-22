package vn.company.sso.management.app;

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
import vn.company.sso.management.outbox.EventDeliveryEntity;
import vn.company.sso.management.outbox.EventDeliveryRepository;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Component
public class AppOffboardApprovalExecutor implements ApprovalActionExecutor {

    private final ApplicationRepository applicationRepository;
    private final TenantRepository tenantRepository;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final OutboxService outboxService;
    private final EventDeliveryRepository eventDeliveryRepository;
    private final AppClientProvisioningHelper provisioningHelper;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;

    public AppOffboardApprovalExecutor(
            ApplicationRepository applicationRepository,
            TenantRepository tenantRepository,
            KeycloakAdminGateway keycloakAdminGateway,
            OutboxService outboxService,
            EventDeliveryRepository eventDeliveryRepository,
            AppClientProvisioningHelper provisioningHelper,
            AuditService auditService,
            PlatformTransactionManager transactionManager
    ) {
        this.applicationRepository = Objects.requireNonNull(applicationRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.eventDeliveryRepository = Objects.requireNonNull(eventDeliveryRepository);
        this.provisioningHelper = Objects.requireNonNull(provisioningHelper);
        this.auditService = Objects.requireNonNull(auditService);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    @Override
    public ActionType supportedAction() {
        return ActionType.APP_OFFBOARD;
    }

    @Override
    public void execute(ApprovalRequestEntity request, AdminPrincipal actor) {
        UUID appId = parseAppId(request.getTargetId());
        ApplicationEntity app = applicationRepository.findById(appId)
                .orElseThrow(() -> new NotFoundException("Application not found: " + appId));

        if (request.getTenantId() != null && !request.getTenantId().equals(app.getTenantId())) {
            throw new ConflictException(
                    "Approval request tenant " + request.getTenantId()
                            + " does not match application tenant " + app.getTenantId()
            );
        }
        if (app.getStatus() != AppStatus.REGISTERED
                && app.getStatus() != AppStatus.PILOT
                && app.getStatus() != AppStatus.ACTIVE) {
            throw new ConflictException("Application " + app.getClientId()
                    + " cannot be offboarded from status=" + app.getStatus());
        }

        TenantEntity tenant = tenantRepository.findById(app.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + app.getTenantId()));

        // Disable ONLY the target tenant's client in Keycloak
        keycloakAdminGateway.setClientEnabled(tenant.getSlug(), app.getClientId(), false);

        OutboxEventEntity outboxEvent = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            ApplicationEntity managed = applicationRepository.findById(appId)
                    .orElseThrow(() -> new NotFoundException("Application not found: " + appId));
            AppStatus previousStatus = managed.getStatus();
            if (previousStatus != AppStatus.REGISTERED
                    && previousStatus != AppStatus.PILOT
                    && previousStatus != AppStatus.ACTIVE) {
                throw new ConflictException("Application " + managed.getClientId()
                        + " cannot be offboarded from status=" + previousStatus);
            }
            boolean wasDeployed = previousStatus == AppStatus.PILOT || previousStatus == AppStatus.ACTIVE;

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("applicationId", managed.getId().toString());
            payload.put("clientId", managed.getClientId());
            payload.put("tenantId", tenant.getId().toString());
            payload.put("tenantSlug", tenant.getSlug());
            payload.put("issuer", tenant.getIssuerUrl());
            payload.put("operationId", request.getOperationId());
            payload.put("reason", "app_offboard");

            long floorVersion = managed.getVersion() != null ? managed.getVersion() : 0L;
            long eventVersion = outboxService.nextEventVersionForSubject(
                    tenant.getIssuerUrl(),
                    managed.getClientId(),
                    floorVersion
            );

            // Enqueue APP_DETACHED before changing status to DETACHED so deployed apps receive a delivery row
            OutboxEventEntity enqueued = outboxService.enqueueEvent(
                    tenant.getId(),
                    tenant.getSlug(),
                    tenant.getIssuerUrl(),
                    managed.getClientId(),
                    "APP_DETACHED",
                    eventVersion,
                    payload
            );

            // Only create a PENDING delivery row for the target app when offboarding from PILOT or ACTIVE.
            // A REGISTERED app was never enabled/deployed, so skipping prevents finalizeOffboard deadlock.
            if (wasDeployed
                    && eventDeliveryRepository.findByEventIdAndApplicationId(enqueued.getEventId(), managed.getId()).isEmpty()) {
                eventDeliveryRepository.saveAndFlush(new EventDeliveryEntity(
                        UUID.randomUUID(),
                        enqueued.getEventId(),
                        managed.getId(),
                        "PENDING",
                        null,
                        0,
                        now,
                        now
                ));
            }

            managed.setStatus(AppStatus.DETACHED);
            managed.setUpdatedAt(now);
            applicationRepository.saveAndFlush(managed);
            return enqueued;
        }));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("clientId", app.getClientId());
        details.put("status", AppStatus.DETACHED.name());
        details.put("eventId", outboxEvent.getEventId());

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                request.getOperationId(),
                actor.issuer(),
                actor.subject(),
                app.getTenantId(),
                ActionType.APP_OFFBOARD.name(),
                "APPLICATION",
                app.getId().toString(),
                "DETACHED",
                provisioningHelper.toJson(details)
        ));
    }

    private UUID parseAppId(String targetId) {
        if (targetId == null || targetId.isBlank()) {
            throw new IllegalArgumentException("Approval request missing application targetId");
        }
        try {
            return UUID.fromString(targetId.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid application targetId UUID: " + targetId, ex);
        }
    }
}
