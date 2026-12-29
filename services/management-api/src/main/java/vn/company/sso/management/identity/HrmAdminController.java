package vn.company.sso.management.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/hrm")
public class HrmAdminController {

    private final QSystemHrmReconciliationService reconciliationService;
    private final AdminPrincipalResolver adminPrincipalResolver;

    public HrmAdminController(
            QSystemHrmReconciliationService reconciliationService,
            AdminPrincipalResolver adminPrincipalResolver
    ) {
        this.reconciliationService = reconciliationService;
        this.adminPrincipalResolver = adminPrincipalResolver;
    }

    @GetMapping("/status")
    public QSystemHrmReconciliationService.HrmSyncStatusSnapshot getStatus(
            @RequestParam(value = "tenantId", required = false) UUID tenantId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return reconciliationService.getStatus(principal, tenantId);
    }

    @PostMapping("/sync")
    public QSystemHrmReconciliationService.HrmSyncStatusSnapshot triggerSync(
            @RequestParam(value = "tenantId", required = false) UUID tenantId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return reconciliationService.triggerManualReconcile(principal, tenantId);
    }

    @GetMapping("/configs")
    public List<QSystemHrmReconciliationService.TenantHrmConfigView> listConfigs(Authentication authentication) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return reconciliationService.listConfigs(principal);
    }

    @PutMapping("/configs/{tenantId}")
    public QSystemHrmReconciliationService.UpsertTenantHrmConfigResult upsertConfig(
            @PathVariable("tenantId") UUID tenantId,
            @Valid @RequestBody UpsertHrmConfigRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return reconciliationService.upsertTenantConfig(
                principal,
                tenantId,
                new QSystemHrmReconciliationService.UpsertTenantHrmConfigCmd(
                        request.baseUrl(),
                        request.externalTenantSlug(),
                        request.enabled(),
                        request.reconcileIntervalSeconds(),
                        request.rotateSecret()
                )
        );
    }

    @PostMapping("/configs/{tenantId}/rotate-secret")
    public QSystemHrmReconciliationService.UpsertTenantHrmConfigResult rotateSecret(
            @PathVariable("tenantId") UUID tenantId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return reconciliationService.rotateTenantSecret(principal, tenantId);
    }

    public record UpsertHrmConfigRequest(
            @NotBlank String baseUrl,
            String externalTenantSlug,
            Boolean enabled,
            Integer reconcileIntervalSeconds,
            Boolean rotateSecret
    ) {
    }
}
