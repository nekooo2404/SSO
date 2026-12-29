package vn.company.sso.management.entitlement;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.entitlement.EntitlementDtos.AccessRequestView;
import vn.company.sso.management.entitlement.EntitlementDtos.CreateCoreHrmEmployeeRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.DecideAccessRequestBody;
import vn.company.sso.management.entitlement.EntitlementDtos.EmployeeGovernanceView;
import vn.company.sso.management.entitlement.EntitlementDtos.ProductCatalogResponse;
import vn.company.sso.management.entitlement.EntitlementDtos.ProvisionCompanyOwnerRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.SetAppAdminsRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.SetTemporaryPasswordRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.TenantGovernanceOverview;
import vn.company.sso.management.entitlement.EntitlementDtos.UpdateCommercialProfileRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpdateCoreHrmEmployeeRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertProductCatalogRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertTenantEntitlementRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertUserGrantRequest;
import org.springframework.web.bind.annotation.RequestParam;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.silo.SiloDeploymentService;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/entitlements")
public class EntitlementAdminController {

    private final TenantEntitlementService entitlementService;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final SiloDeploymentService siloDeploymentService;

    public EntitlementAdminController(
            TenantEntitlementService entitlementService,
            AdminPrincipalResolver adminPrincipalResolver,
            SiloDeploymentService siloDeploymentService
    ) {
        this.entitlementService = entitlementService;
        this.adminPrincipalResolver = adminPrincipalResolver;
        this.siloDeploymentService = siloDeploymentService;
    }

    @GetMapping("/catalog")
    public List<ProductCatalogResponse> listCatalog(Authentication authentication) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return entitlementService.listCatalog(principal);
    }

    @PutMapping("/catalog")
    public ProductCatalogResponse upsertProduct(
            @Valid @RequestBody UpsertProductCatalogRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return entitlementService.upsertProduct(principal, request);
    }

    @GetMapping("/tenants/{tenantId}")
    public TenantGovernanceOverview getTenantOverview(
            @PathVariable("tenantId") UUID tenantId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return entitlementService.getTenantOverview(principal, tenantId);
    }

    @PostMapping("/tenants/{tenantId}/owner")
    public ResponseEntity<TenantGovernanceOverview> provisionCompanyOwner(
            @PathVariable("tenantId") UUID tenantId,
            @Valid @RequestBody ProvisionCompanyOwnerRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantGovernanceOverview overview = entitlementService.provisionCompanyOwner(principal, tenantId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(overview);
    }

    @PutMapping("/tenants/{tenantId}/products/{productCode}")
    public TenantGovernanceOverview upsertTenantEntitlement(
            @PathVariable("tenantId") UUID tenantId,
            @PathVariable("productCode") String productCode,
            @Valid @RequestBody UpsertTenantEntitlementRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantGovernanceOverview result = entitlementService.upsertTenantEntitlement(principal, tenantId, productCode, request);
        siloDeploymentService.pushEntitlementsQuietly(tenantId, productCode, principal);
        return result;
    }

    @PutMapping("/tenants/{tenantId}/products/{productCode}/admins")
    public TenantGovernanceOverview setProductAppAdmins(
            @PathVariable("tenantId") UUID tenantId,
            @PathVariable("productCode") String productCode,
            @Valid @RequestBody SetAppAdminsRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantGovernanceOverview result = entitlementService.setProductAppAdmins(principal, tenantId, productCode, request.identityIds());
        siloDeploymentService.pushEntitlementsQuietly(tenantId, productCode, principal);
        return result;
    }

    @PostMapping("/tenants/{tenantId}/employees")
    public ResponseEntity<EmployeeGovernanceView> createCoreHrmEmployee(
            @PathVariable("tenantId") UUID tenantId,
            @Valid @RequestBody CreateCoreHrmEmployeeRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        EmployeeGovernanceView created = entitlementService.createCoreHrmEmployee(principal, tenantId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PatchMapping("/tenants/{tenantId}/employees/{identityId}")
    public EmployeeGovernanceView updateCoreHrmEmployee(
            @PathVariable("tenantId") UUID tenantId,
            @PathVariable("identityId") UUID identityId,
            @Valid @RequestBody UpdateCoreHrmEmployeeRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return entitlementService.updateCoreHrmEmployee(principal, tenantId, identityId, request);
    }

    @PostMapping("/tenants/{tenantId}/employees/{identityId}/temporary-password")
    public TenantGovernanceOverview setEmployeeTemporaryPassword(
            @PathVariable("tenantId") UUID tenantId,
            @PathVariable("identityId") UUID identityId,
            @Valid @RequestBody SetTemporaryPasswordRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return entitlementService.setEmployeeTemporaryPassword(principal, tenantId, identityId, request);
    }

    @PutMapping("/tenants/{tenantId}/users/{identityId}/grants")
    public TenantGovernanceOverview upsertUserAppGrant(
            @PathVariable("tenantId") UUID tenantId,
            @PathVariable("identityId") UUID identityId,
            @Valid @RequestBody UpsertUserGrantRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantGovernanceOverview result = entitlementService.upsertUserAppGrant(principal, tenantId, identityId, request);
        siloDeploymentService.pushEntitlementsQuietly(tenantId, request.productCode(), principal);
        return result;
    }

    @PutMapping("/tenants/{tenantId}/commercial")
    public TenantGovernanceOverview updateCommercialProfile(
            @PathVariable("tenantId") UUID tenantId,
            @Valid @RequestBody UpdateCommercialProfileRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantGovernanceOverview result = entitlementService.updateCommercialProfile(principal, tenantId, request);
        List<String> activeProducts = result.entitlements() == null
                ? List.of()
                : result.entitlements().stream()
                        .filter(vn.company.sso.management.entitlement.EntitlementDtos.TenantProductEntitlementView::enabled)
                        .map(vn.company.sso.management.entitlement.EntitlementDtos.TenantProductEntitlementView::productCode)
                        .toList();
        if (activeProducts.isEmpty()) {
            siloDeploymentService.pushEntitlementsQuietly(tenantId, null, principal);
        } else {
            for (String productCode : activeProducts) {
                siloDeploymentService.pushEntitlementsQuietly(tenantId, productCode, principal);
            }
        }
        return result;
    }

    @GetMapping("/access-requests")
    public List<AccessRequestView> listAccessRequests(
            @RequestParam(value = "tenantId", required = false) UUID tenantId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return entitlementService.listAccessRequests(principal, tenantId);
    }

    @PostMapping("/access-requests/{id}/decide")
    public AccessRequestView decideAccessRequest(
            @PathVariable("id") UUID id,
            @Valid @RequestBody DecideAccessRequestBody body,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        AccessRequestView decided = entitlementService.decideAccessRequest(principal, id, body);
        if ("APPROVED".equals(decided.status())) {
            siloDeploymentService.pushEntitlementsQuietly(decided.tenantId(), decided.productCode(), principal);
        }
        return decided;
    }
}
