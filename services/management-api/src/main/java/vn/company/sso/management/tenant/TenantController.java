package vn.company.sso.management.tenant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.entitlement.TenantEntitlementService;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/tenants")
public class TenantController {

    private final TenantService tenantService;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final TenantEntitlementService tenantEntitlementService;

    public TenantController(
            TenantService tenantService,
            AdminPrincipalResolver adminPrincipalResolver,
            KeycloakAdminGateway keycloakAdminGateway,
            TenantEntitlementService tenantEntitlementService
    ) {
        this.tenantService = tenantService;
        this.adminPrincipalResolver = adminPrincipalResolver;
        this.keycloakAdminGateway = keycloakAdminGateway;
        this.tenantEntitlementService = tenantEntitlementService;
    }

    @GetMapping
    public List<TenantResponse> listTenants(Authentication authentication) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return tenantService.listTenants(principal).stream()
                .map(TenantResponse::from)
                .toList();
    }

    @PostMapping
    public ResponseEntity<TenantApprovalResponse> createTenant(
            @Valid @RequestBody CreateTenantRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantService.TenantApprovalSubmission submission = tenantService.requestCreateTenant(
                principal,
                new TenantService.CreateTenantCmd(
                        request.slug(),
                        request.displayName(),
                        request.isolationMode(),
                        request.initialAdminUsername(),
                        request.initialAdminEmail(),
                        request.initialAdminFullName(),
                        request.operationId()
                )
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(TenantApprovalResponse.from(submission));
    }

    @PatchMapping("/{id}")
    public TenantResponse updateTenant(
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateTenantRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantEntity updated = tenantService.updateTenant(
                principal,
                id,
                new TenantService.UpdateTenantCmd(
                        request.displayName(),
                        request.legalHold(),
                        request.expectedVersion(),
                        request.slug()
                )
        );
        return TenantResponse.from(updated);
    }

    @PatchMapping("/{id}/branding")
    public TenantResponse updateTenantBranding(
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateTenantBrandingRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantEntity updated = tenantService.updateTenantBranding(
                principal,
                id,
                new TenantService.UpdateTenantBrandingCmd(
                        request.logoUrl(),
                        request.primaryColor(),
                        request.mfaPolicy()
                )
        );
        if (updated.getStatus() == TenantStatus.ACTIVE) {
            tenantEntitlementService.broadcastTenantSnapshotUpdate(updated);
        }
        return TenantResponse.from(updated);
    }

    @RequestMapping(path = "/{id}/mfa-policy", method = {RequestMethod.PUT, RequestMethod.PATCH})
    public TenantResponse updateTenantMfaPolicy(
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateTenantMfaPolicyRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantService.MfaPolicyUpdateResult result = tenantService.updateTenantMfaPolicy(
                principal,
                id,
                request.mfaPolicy()
        );
        TenantEntity updated = result.tenant();
        if (updated.getStatus() == TenantStatus.ACTIVE) {
            keycloakAdminGateway.syncRealmMfaPolicy(
                    updated.getSlug(),
                    updated.getMfaPolicy(),
                    result.protectedAdminSubjects()
            );
            tenantEntitlementService.broadcastTenantSnapshotUpdate(updated);
        }
        return TenantResponse.from(updated);
    }

    @PostMapping("/{id}/decommission")
    public ResponseEntity<TenantApprovalResponse> decommissionTenant(
            @PathVariable("id") UUID id,
            @RequestBody(required = false) DecommissionRequest request,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        String operationId = request != null ? request.operationId() : null;
        TenantService.TenantApprovalSubmission submission =
                tenantService.requestDecommission(principal, id, operationId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(TenantApprovalResponse.from(submission));
    }

    @PostMapping("/{id}/finalize-decommission")
    public ResponseEntity<FinalizeDecommissionResponse> finalizeDecommission(
            @PathVariable("id") UUID id,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        TenantService.FinalizeDecommissionResult result = tenantService.finalizeDecommission(principal, id);
        HttpStatus status = result.finalized() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(new FinalizeDecommissionResponse(
                result.outcome(),
                result.finalized(),
                TenantResponse.from(result.tenant())
        ));
    }

    public record CreateTenantRequest(
            String slug,
            @NotBlank String displayName,
            IsolationMode isolationMode,
            String initialAdminUsername,
            @NotBlank @Email String initialAdminEmail,
            String initialAdminFullName,
            String operationId
    ) {
    }

    public record UpdateTenantRequest(
            String slug,
            String displayName,
            Boolean legalHold,
            @NotNull Long expectedVersion
    ) {
    }

    public record UpdateTenantBrandingRequest(
            String logoUrl,
            String primaryColor,
            String mfaPolicy
    ) {
    }

    public record UpdateTenantMfaPolicyRequest(
            @NotBlank String mfaPolicy
    ) {
    }

    public record DecommissionRequest(
            String operationId
    ) {
    }

    public record TenantResponse(
            UUID id,
            String slug,
            String displayName,
            IsolationMode isolationMode,
            String issuerUrl,
            String keycloakEndpoint,
            String vaultSecretPath,
            TenantStatus status,
            boolean legalHold,
            Long version,
            Instant tombstoneAt,
            Instant createdAt,
            Instant updatedAt,
            String logoUrl,
            String primaryColor,
            String mfaPolicy
    ) {
        public static TenantResponse from(TenantEntity entity) {
            return new TenantResponse(
                    entity.getId(),
                    entity.getSlug(),
                    entity.getDisplayName(),
                    entity.getIsolationMode(),
                    entity.getIssuerUrl(),
                    entity.getKeycloakEndpoint(),
                    entity.getVaultSecretPath(),
                    entity.getStatus(),
                    entity.isLegalHold(),
                    entity.getVersion(),
                    entity.getTombstoneAt(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt(),
                    entity.getLogoUrl(),
                    entity.getPrimaryColor(),
                    entity.getMfaPolicy()
            );
        }
    }

    public record TenantApprovalResponse(
            TenantResponse tenant,
            UUID approvalRequestId,
            String operationId,
            ApprovalStatus approvalStatus,
            Long approvalVersion
    ) {
        public static TenantApprovalResponse from(TenantService.TenantApprovalSubmission submission) {
            return new TenantApprovalResponse(
                    TenantResponse.from(submission.tenant()),
                    submission.approvalRequest().getId(),
                    submission.approvalRequest().getOperationId(),
                    submission.approvalRequest().getStatus(),
                    submission.approvalRequest().getVersion()
            );
        }
    }

    public record FinalizeDecommissionResponse(
            String status,
            boolean finalized,
            TenantResponse tenant
    ) {
    }
}
