package vn.company.sso.management.app;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/apps")
public class AppController {

    private final AppRegistryService appRegistryService;
    private final AppClientProvisioningHelper provisioningHelper;
    private final AdminPrincipalResolver adminPrincipalResolver;

    public AppController(
            AppRegistryService appRegistryService,
            AppClientProvisioningHelper provisioningHelper,
            AdminPrincipalResolver adminPrincipalResolver
    ) {
        this.appRegistryService = appRegistryService;
        this.provisioningHelper = provisioningHelper;
        this.adminPrincipalResolver = adminPrincipalResolver;
    }

    @GetMapping
    public List<AppResponse> listApps(
            @RequestParam(value = "tenantId", required = false) UUID tenantId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return appRegistryService.listApps(principal, tenantId).stream()
                .map(this::toAppResponse)
                .toList();
    }

    @PostMapping
    public ResponseEntity<AppApprovalResponse> registerApp(
            @Valid @RequestBody RegisterAppRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        AppRegistryService.AppApprovalSubmission submission = appRegistryService.requestRegisterApp(
                principal,
                new AppRegistryService.RegisterAppCmd(
                        request.tenantId(),
                        request.appCode(),
                        request.environment(),
                        request.clientId(),
                        request.displayName(),
                        request.ownerEmail(),
                        request.fqdn(),
                        request.redirectUris(),
                        request.logoutUri(),
                        request.backchannelLogoutUri(),
                        Boolean.TRUE.equals(request.probeExemptNa()),
                        request.serviceCidrs(),
                        request.egressCidrs(),
                        request.port(),
                        request.healthPath(),
                        Boolean.TRUE.equals(request.sharedVipApproved()),
                        request.operationId()
                )
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(toApprovalResponse(submission));
    }

    @PostMapping("/{id}/finalize-registration")
    public AppResponse finalizeRegistration(
            @PathVariable("id") UUID id,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        ApplicationEntity updated = appRegistryService.finalizeRegistration(principal, id);
        return toAppResponse(appRegistryService.loadWithIpConfigs(updated));
    }

    @PostMapping("/{id}/promote-pilot")
    public AppResponse promotePilot(
            @PathVariable("id") UUID id,
            @Valid @RequestBody VersionRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        ApplicationEntity updated = appRegistryService.promotePilot(principal, id, request.expectedVersion());
        return toAppResponse(appRegistryService.loadWithIpConfigs(updated));
    }

    @PostMapping("/{id}/activate")
    public AppResponse activate(
            @PathVariable("id") UUID id,
            @Valid @RequestBody VersionRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        ApplicationEntity updated = appRegistryService.activate(principal, id, request.expectedVersion());
        return toAppResponse(appRegistryService.loadWithIpConfigs(updated));
    }

    @PostMapping("/{id}/secret-handoff")
    public AppRegistryService.SecretHandoffResult secretHandoff(
            @PathVariable("id") UUID id,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return appRegistryService.secretHandoff(principal, id);
    }

    @PostMapping("/{id}/ip-changes")
    public ResponseEntity<AppApprovalResponse> requestIpChange(
            @PathVariable("id") UUID id,
            @Valid @RequestBody IpChangeRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        AppRegistryService.AppApprovalSubmission submission = appRegistryService.requestIpChange(
                principal,
                id,
                new AppRegistryService.IpChangeCmd(
                        request.serviceCidrs(),
                        request.egressCidrs(),
                        request.port(),
                        request.healthPath(),
                        Boolean.TRUE.equals(request.sharedVipApproved()),
                        request.expectedVersion(),
                        request.operationId()
                )
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(toApprovalResponse(submission));
    }

    @PostMapping("/{id}/ip-changes/{configId}/cutover")
    public AppResponse cutoverIpConfig(
            @PathVariable("id") UUID id,
            @PathVariable("configId") UUID configId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        ApplicationEntity updated = appRegistryService.cutoverIpConfig(principal, id, configId);
        return toAppResponse(appRegistryService.loadWithIpConfigs(updated));
    }

    @PostMapping("/{id}/ip-changes/{configId}/rollback")
    public AppResponse rollbackIpConfig(
            @PathVariable("id") UUID id,
            @PathVariable("configId") UUID configId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        ApplicationEntity updated = appRegistryService.rollbackIpConfig(principal, id, configId);
        return toAppResponse(appRegistryService.loadWithIpConfigs(updated));
    }

    @PostMapping("/{id}/ip-configs/{configId}/retry-probe")
    public AppResponse retryNetworkProbe(
            @PathVariable("id") UUID id,
            @PathVariable("configId") UUID configId,
            @RequestBody(required = false) RetryProbeRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        boolean markExemptNa = request != null && Boolean.TRUE.equals(request.markExemptNa());
        ApplicationEntity updated = appRegistryService.retryNetworkProbe(principal, id, configId, markExemptNa);
        return toAppResponse(appRegistryService.loadWithIpConfigs(updated));
    }

    @PostMapping("/{id}/offboard")
    public ResponseEntity<AppApprovalResponse> requestOffboard(
            @PathVariable("id") UUID id,
            @Valid @RequestBody OffboardRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        AppRegistryService.AppApprovalSubmission submission = appRegistryService.requestOffboard(
                principal, id, request.expectedVersion(), request.operationId()
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(toApprovalResponse(submission));
    }

    @PostMapping("/{id}/finalize-offboard")
    public ResponseEntity<FinalizeOffboardResponse> finalizeOffboard(
            @PathVariable("id") UUID id,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        AppRegistryService.FinalizeOffboardResult result = appRegistryService.finalizeOffboard(principal, id);
        HttpStatus status = result.finalized() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(new FinalizeOffboardResponse(
                result.outcome(),
                result.finalized(),
                toAppResponse(appRegistryService.loadWithIpConfigs(result.app()))
        ));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteDraftApp(
            @PathVariable("id") UUID id,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        appRegistryService.deleteDraftApp(principal, id);
        return ResponseEntity.noContent().build();
    }

    private AppApprovalResponse toApprovalResponse(AppRegistryService.AppApprovalSubmission submission) {
        return new AppApprovalResponse(
                toAppResponse(appRegistryService.loadWithIpConfigs(submission.app())),
                submission.approvalRequest().getId(),
                submission.approvalRequest().getOperationId(),
                submission.approvalRequest().getStatus(),
                submission.approvalRequest().getVersion()
        );
    }

    private AppResponse toAppResponse(AppRegistryService.AppWithIpConfigs bundled) {
        ApplicationEntity entity = bundled.app();
        return new AppResponse(
                entity.getId(),
                entity.getTenantId(),
                entity.getAppCode(),
                entity.getEnvironment(),
                entity.getClientId(),
                entity.getDisplayName(),
                entity.getOwnerEmail(),
                entity.getFqdn(),
                provisioningHelper.parseStringList(entity.getRedirectUris()),
                entity.getLogoutUri(),
                entity.getBackchannelLogoutUri(),
                entity.isProbeExemptNa(),
                entity.isSecretHandedOff(),
                entity.getStatus(),
                entity.getVaultSecretPath(),
                entity.getVersion(),
                entity.getTombstoneAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                bundled.activeIpConfig() != null ? toIpConfigResponse(bundled.activeIpConfig()) : null,
                bundled.stagedIpConfig() != null ? toIpConfigResponse(bundled.stagedIpConfig()) : null,
                bundled.ipConfigs().stream().map(this::toIpConfigResponse).toList()
        );
    }

    private IpConfigResponse toIpConfigResponse(AppIpConfigEntity cfg) {
        return new IpConfigResponse(
                cfg.getId(),
                cfg.getApplicationId(),
                cfg.getConfigVersion(),
                cfg.getStatus(),
                provisioningHelper.parseStringList(cfg.getServiceCidrs()),
                cfg.getEgressCidrs() != null ? provisioningHelper.parseStringList(cfg.getEgressCidrs()) : List.of(),
                cfg.getPort(),
                cfg.getHealthPath(),
                cfg.isSharedVipApproved(),
                cfg.getProbeStatus(),
                cfg.getProbeAttempts(),
                cfg.getProbeLastError(),
                cfg.getCreatedAt(),
                cfg.getUpdatedAt()
        );
    }

    public record RegisterAppRequest(
            UUID tenantId,
            @NotBlank String appCode,
            @NotBlank String environment,
            String clientId,
            @NotBlank String displayName,
            @NotBlank @Email String ownerEmail,
            @NotBlank String fqdn,
            @NotEmpty List<String> redirectUris,
            String logoutUri,
            String backchannelLogoutUri,
            Boolean probeExemptNa,
            @NotEmpty List<String> serviceCidrs,
            List<String> egressCidrs,
            @NotNull Integer port,
            String healthPath,
            Boolean sharedVipApproved,
            String operationId
    ) {
    }

    public record VersionRequest(
            @NotNull Long expectedVersion
    ) {
    }

    public record IpChangeRequest(
            @NotEmpty List<String> serviceCidrs,
            List<String> egressCidrs,
            @NotNull Integer port,
            String healthPath,
            Boolean sharedVipApproved,
            @NotNull Long expectedVersion,
            String operationId
    ) {
    }

    public record OffboardRequest(
            @NotNull Long expectedVersion,
            String operationId
    ) {
    }

    public record RetryProbeRequest(
            Boolean markExemptNa
    ) {
    }

    public record IpConfigResponse(
            UUID id,
            UUID applicationId,
            int configVersion,
            IpConfigStatus status,
            List<String> serviceCidrs,
            List<String> egressCidrs,
            int port,
            String healthPath,
            boolean sharedVipApproved,
            ProbeStatus probeStatus,
            int probeAttempts,
            String probeLastError,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record AppResponse(
            UUID id,
            UUID tenantId,
            String appCode,
            String environment,
            String clientId,
            String displayName,
            String ownerEmail,
            String fqdn,
            List<String> redirectUris,
            String logoutUri,
            String backchannelLogoutUri,
            boolean probeExemptNa,
            boolean secretHandedOff,
            AppStatus status,
            String vaultSecretPath,
            Long version,
            Instant tombstoneAt,
            Instant createdAt,
            Instant updatedAt,
            IpConfigResponse activeIpConfig,
            IpConfigResponse stagedIpConfig,
            List<IpConfigResponse> ipConfigs
    ) {
    }

    public record AppApprovalResponse(
            AppResponse app,
            UUID approvalRequestId,
            String operationId,
            ApprovalStatus approvalStatus,
            Long approvalVersion
    ) {
    }

    public record FinalizeOffboardResponse(
            String status,
            boolean finalized,
            AppResponse app
    ) {
    }
}
