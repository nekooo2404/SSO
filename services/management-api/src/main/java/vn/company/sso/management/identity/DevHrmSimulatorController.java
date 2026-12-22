package vn.company.sso.management.identity;

import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.HrmHmacFilter;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;

import java.util.UUID;

@RestController
@Profile("dev")
@RequestMapping("/api/v1/admin/dev")
public class DevHrmSimulatorController {

    private final HrmSyncService hrmSyncService;
    private final TenantRepository tenantRepository;
    private final AdminPrincipalResolver adminPrincipalResolver;

    public DevHrmSimulatorController(
            HrmSyncService hrmSyncService,
            TenantRepository tenantRepository,
            AdminPrincipalResolver adminPrincipalResolver
    ) {
        this.hrmSyncService = hrmSyncService;
        this.tenantRepository = tenantRepository;
        this.adminPrincipalResolver = adminPrincipalResolver;
    }

    @PostMapping("/hrm-simulate")
    public ResponseEntity<HrmSyncResult> simulateHrmEvent(
            @Valid @RequestBody HrmIdentityEventRequest request,
            @RequestHeader(value = HrmHmacFilter.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(jwt);
        if (principal.role() != AdminRole.GLOBAL_ADMIN && principal.role() != AdminRole.TENANT_ADMIN) {
            throw new ForbiddenException("Role " + principal.role() + " cannot invoke dev HRM simulator");
        }

        String slug = request.tenantSlug().trim();
        TenantEntity tenant = tenantRepository.findBySlug(slug)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + slug));
        adminPrincipalResolver.assertCanAccessTenant(
                principal, tenant.getId(), "DEV_HRM_SIMULATE", request.operationId()
        );

        String effectiveIdemKey = StringUtils.hasText(idempotencyKey)
                ? idempotencyKey.trim()
                : (StringUtils.hasText(request.operationId()) ? request.operationId().trim() : "dev-sim-" + UUID.randomUUID());

        return ResponseEntity.ok(hrmSyncService.processEvent(request, effectiveIdemKey));
    }
}
