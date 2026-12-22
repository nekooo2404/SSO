package vn.company.sso.management.app;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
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
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.CorrelationIdFilter;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Component
public class AppIpChangeApprovalExecutor implements ApprovalActionExecutor {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final ApplicationRepository applicationRepository;
    private final AppIpConfigRepository appIpConfigRepository;
    private final CidrValidator cidrValidator;
    private final AppClientProvisioningHelper provisioningHelper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public AppIpChangeApprovalExecutor(
            ApplicationRepository applicationRepository,
            AppIpConfigRepository appIpConfigRepository,
            CidrValidator cidrValidator,
            AppClientProvisioningHelper provisioningHelper,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.applicationRepository = Objects.requireNonNull(applicationRepository);
        this.appIpConfigRepository = Objects.requireNonNull(appIpConfigRepository);
        this.cidrValidator = Objects.requireNonNull(cidrValidator);
        this.provisioningHelper = Objects.requireNonNull(provisioningHelper);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    @Override
    public ActionType supportedAction() {
        return ActionType.APP_IP_CHANGE;
    }

    @Override
    public void execute(ApprovalRequestEntity request, AdminPrincipal actor) {
        UUID appId = parseAppId(request.getTargetId());

        List<String> serviceCidrs;
        List<String> egressCidrs;
        int port;
        String healthPath;
        boolean sharedVipApproved;
        try {
            JsonNode payload = objectMapper.readTree(request.getPayloadJson());
            serviceCidrs = payload.hasNonNull("serviceCidrs")
                    ? objectMapper.convertValue(payload.get("serviceCidrs"), STRING_LIST_TYPE)
                    : List.of();
            egressCidrs = payload.hasNonNull("egressCidrs")
                    ? objectMapper.convertValue(payload.get("egressCidrs"), STRING_LIST_TYPE)
                    : null;
            port = payload.path("port").asInt(-1);
            healthPath = payload.hasNonNull("healthPath") ? payload.get("healthPath").asText() : null;
            sharedVipApproved = payload.path("sharedVipApproved").asBoolean(false);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid APP_IP_CHANGE approval payload", ex);
        }

        cidrValidator.validateCidrs(serviceCidrs);
        cidrValidator.validateOptionalCidrs(egressCidrs);
        cidrValidator.validatePort(port);

        AppIpConfigEntity staged = Objects.requireNonNull(transactionTemplate.execute(status -> {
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
                throw new ConflictException(
                        "Cannot stage IP change for application " + app.getClientId()
                                + " in status=" + app.getStatus() + " (must be REGISTERED, PILOT, or ACTIVE)"
                );
            }

            int nextVersion = appIpConfigRepository.findTopByApplicationIdOrderByConfigVersionDesc(app.getId())
                    .map(existing -> existing.getConfigVersion() + 1)
                    .orElse(1);

            ProbeStatus probeStatus = app.isProbeExemptNa() ? ProbeStatus.EXEMPT_NA : ProbeStatus.PENDING;
            Instant now = Instant.now();

            AppIpConfigEntity config = new AppIpConfigEntity(
                    UUID.randomUUID(),
                    app.getId(),
                    nextVersion,
                    IpConfigStatus.STAGED,
                    provisioningHelper.toJson(serviceCidrs),
                    egressCidrs != null ? provisioningHelper.toJson(egressCidrs) : null,
                    port,
                    healthPath,
                    sharedVipApproved,
                    probeStatus,
                    0,
                    null,
                    now,
                    now
            );
            return appIpConfigRepository.saveAndFlush(config);
        }));

        ApplicationEntity app = applicationRepository.findById(appId).orElseThrow();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("clientId", app.getClientId());
        details.put("configId", staged.getId().toString());
        details.put("configVersion", staged.getConfigVersion());
        details.put("status", staged.getStatus().name());
        details.put("probeStatus", staged.getProbeStatus().name());

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                request.getOperationId(),
                actor.issuer(),
                actor.subject(),
                app.getTenantId(),
                ActionType.APP_IP_CHANGE.name(),
                "APPLICATION",
                app.getId().toString(),
                "STAGED",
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
