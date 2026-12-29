package vn.company.sso.management.silo;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.silo.SiloDeploymentService.BootstrapSiloCmd;
import vn.company.sso.management.silo.SiloDeploymentService.SiloBootstrapResult;
import vn.company.sso.management.silo.SiloDeploymentService.SiloDeploymentView;
import vn.company.sso.management.silo.SiloDeploymentService.SiloPushResult;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public class SiloDeploymentController {

    private final SiloDeploymentService siloDeploymentService;
    private final AdminPrincipalResolver adminPrincipalResolver;

    public SiloDeploymentController(
            SiloDeploymentService siloDeploymentService,
            AdminPrincipalResolver adminPrincipalResolver
    ) {
        this.siloDeploymentService = Objects.requireNonNull(siloDeploymentService);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
    }

    @GetMapping("/silos")
    public List<SiloDeploymentView> listSilos(Authentication authentication) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return siloDeploymentService.listSilos(principal);
    }

    @GetMapping("/tenants/{tenantId}/silo")
    public ResponseEntity<SiloDeploymentView> getTenantSilo(
            @PathVariable("tenantId") UUID tenantId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return siloDeploymentService.getTenantSilo(principal, tenantId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/tenants/{tenantId}/silo/bootstrap")
    public SiloBootstrapResult bootstrapSilo(
            @PathVariable("tenantId") UUID tenantId,
            @RequestBody(required = false) BootstrapSiloCmd request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        BootstrapSiloCmd cmd = request != null
                ? request
                : new BootstrapSiloCmd(null, null, null, null, false, null, null);
        return siloDeploymentService.bootstrapSilo(principal, tenantId, cmd);
    }

    @PostMapping("/tenants/{tenantId}/silo/probe")
    public SiloDeploymentView probeSilo(
            @PathVariable("tenantId") UUID tenantId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return siloDeploymentService.probeSilo(principal, tenantId);
    }

    @PostMapping("/tenants/{tenantId}/silo/push-entitlements")
    public SiloPushResult pushEntitlements(
            @PathVariable("tenantId") UUID tenantId,
            @RequestParam(value = "productCode", required = false) String productCode,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return siloDeploymentService.pushEntitlementsNow(principal, tenantId, productCode);
    }

    @PostMapping("/tenants/{tenantId}/silo/rotate-secret")
    public SiloBootstrapResult rotateSiloSecret(
            @PathVariable("tenantId") UUID tenantId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return siloDeploymentService.rotateSiloSecret(principal, tenantId);
    }
}
