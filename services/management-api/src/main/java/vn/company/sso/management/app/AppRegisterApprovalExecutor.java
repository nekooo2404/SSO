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
public class AppRegisterApprovalExecutor implements ApprovalActionExecutor {

    private final ApplicationRepository applicationRepository;
    private final AppIpConfigRepository appIpConfigRepository;
    private final TenantRepository tenantRepository;
    private final AppClientProvisioningHelper provisioningHelper;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;

    public AppRegisterApprovalExecutor(
            ApplicationRepository applicationRepository,
            AppIpConfigRepository appIpConfigRepository,
            TenantRepository tenantRepository,
            AppClientProvisioningHelper provisioningHelper,
            AuditService auditService,
            PlatformTransactionManager transactionManager
    ) {
        this.applicationRepository = Objects.requireNonNull(applicationRepository);
        this.appIpConfigRepository = Objects.requireNonNull(appIpConfigRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.provisioningHelper = Objects.requireNonNull(provisioningHelper);
        this.auditService = Objects.requireNonNull(auditService);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    @Override
    public ActionType supportedAction() {
        return ActionType.APP_REGISTER;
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
        if (app.getStatus() != AppStatus.DRAFT) {
            throw new ConflictException("Application " + app.getClientId()
                    + " must be in DRAFT status to execute APP_REGISTER (status=" + app.getStatus() + ")");
        }

        AppIpConfigEntity initialConfig = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(app.getId())
                .orElseThrow(() -> new ConflictException("Initial IP config missing for application: " + app.getId()));

        String correlationId = CorrelationIdFilter.currentCorrelationId();

        if (app.isProbeExemptNa()) {
            TenantEntity tenant = tenantRepository.findById(app.getTenantId())
                    .orElseThrow(() -> new NotFoundException("Tenant not found: " + app.getTenantId()));

            String vaultPath = provisioningHelper.provisionDisabledClient(app, tenant);

            transactionTemplate.executeWithoutResult(status -> {
                Instant now = Instant.now();
                ApplicationEntity managedApp = applicationRepository.findById(appId)
                        .orElseThrow(() -> new NotFoundException("Application not found: " + appId));
                managedApp.setVaultSecretPath(vaultPath);
                managedApp.setStatus(AppStatus.REGISTERED);
                managedApp.setUpdatedAt(now);
                applicationRepository.saveAndFlush(managedApp);

                AppIpConfigEntity managedCfg = appIpConfigRepository.findById(initialConfig.getId())
                        .orElseThrow(() -> new NotFoundException("IP config not found: " + initialConfig.getId()));
                managedCfg.setStatus(IpConfigStatus.ACTIVE);
                managedCfg.setProbeStatus(ProbeStatus.EXEMPT_NA);
                managedCfg.setUpdatedAt(now);
                appIpConfigRepository.saveAndFlush(managedCfg);
            });

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("clientId", app.getClientId());
            details.put("vaultSecretPath", vaultPath);
            details.put("status", AppStatus.REGISTERED.name());
            details.put("probeExemptNa", true);

            auditService.record(new AuditRecordCmd(
                    correlationId,
                    request.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    app.getTenantId(),
                    ActionType.APP_REGISTER.name(),
                    "APPLICATION",
                    app.getId().toString(),
                    "REGISTERED",
                    provisioningHelper.toJson(details)
            ));
        } else {
            transactionTemplate.executeWithoutResult(status -> {
                Instant now = Instant.now();
                ApplicationEntity managedApp = applicationRepository.findById(appId)
                        .orElseThrow(() -> new NotFoundException("Application not found: " + appId));
                managedApp.setStatus(AppStatus.PENDING_NETWORK);
                managedApp.setUpdatedAt(now);
                applicationRepository.saveAndFlush(managedApp);

                AppIpConfigEntity managedCfg = appIpConfigRepository.findById(initialConfig.getId())
                        .orElseThrow(() -> new NotFoundException("IP config not found: " + initialConfig.getId()));
                managedCfg.setStatus(IpConfigStatus.STAGED);
                managedCfg.setProbeStatus(ProbeStatus.PENDING);
                managedCfg.setUpdatedAt(now);
                appIpConfigRepository.saveAndFlush(managedCfg);
            });

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("clientId", app.getClientId());
            details.put("status", AppStatus.PENDING_NETWORK.name());
            details.put("probeStatus", ProbeStatus.PENDING.name());
            details.put("probeExemptNa", false);

            auditService.record(new AuditRecordCmd(
                    correlationId,
                    request.getOperationId(),
                    actor.issuer(),
                    actor.subject(),
                    app.getTenantId(),
                    ActionType.APP_REGISTER.name(),
                    "APPLICATION",
                    app.getId().toString(),
                    "PENDING_NETWORK",
                    provisioningHelper.toJson(details)
            ));
        }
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
