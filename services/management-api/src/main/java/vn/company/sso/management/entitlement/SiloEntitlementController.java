package vn.company.sso.management.entitlement;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.entitlement.EntitlementDtos.SiloEntitlementSnapshotResponse;
import vn.company.sso.management.entitlement.EntitlementDtos.SiloSnapshotRequest;

/**
 * Silo-facing Entitlement Snapshot endpoint secured by Platform OAuth2 JWT (SCOPE_hrm.sync)
 * and per-tenant Vault HMAC via HrmHmacFilter (/api/v1/hrm/**).
 */
@RestController
@RequestMapping("/api/v1/hrm/entitlements")
public class SiloEntitlementController {

    private final TenantEntitlementService entitlementService;

    public SiloEntitlementController(TenantEntitlementService entitlementService) {
        this.entitlementService = entitlementService;
    }

    @PostMapping("/snapshot")
    public SiloEntitlementSnapshotResponse getSnapshot(@Valid @RequestBody SiloSnapshotRequest request) {
        return entitlementService.getSiloEntitlementSnapshot(request.tenantSlug(), request.productCode());
    }
}
