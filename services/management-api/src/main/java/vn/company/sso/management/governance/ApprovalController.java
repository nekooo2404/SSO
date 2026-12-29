package vn.company.sso.management.governance;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.entitlement.EntitlementDtos.AccessRequestView;
import vn.company.sso.management.entitlement.EntitlementDtos.SubmitAccessRequestCmd;
import vn.company.sso.management.entitlement.TenantEntitlementService;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.SessionContextService;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
public class ApprovalController {

    private final ApprovalService approvalService;
    private final ApprovalSummaryEnricher approvalSummaryEnricher;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final TenantRepository tenantRepository;
    private final SessionContextService sessionContextService;
    private final TenantEntitlementService entitlementService;

    public ApprovalController(
            ApprovalService approvalService,
            ApprovalSummaryEnricher approvalSummaryEnricher,
            AdminPrincipalResolver adminPrincipalResolver,
            TenantRepository tenantRepository,
            SessionContextService sessionContextService,
            TenantEntitlementService entitlementService
    ) {
        this.approvalService = approvalService;
        this.approvalSummaryEnricher = approvalSummaryEnricher;
        this.adminPrincipalResolver = adminPrincipalResolver;
        this.tenantRepository = tenantRepository;
        this.sessionContextService = sessionContextService;
        this.entitlementService = entitlementService;
    }

    @GetMapping("/api/v1/auth/tenants")
    public List<PublicTenantOption> listActiveTenantsForLogin() {
        return tenantRepository.findByStatusOrderByDisplayNameAsc(TenantStatus.ACTIVE).stream()
                .map(t -> new PublicTenantOption(t.getId(), t.getSlug(), t.getDisplayName()))
                .toList();
    }

    @PostMapping("/api/v1/auth/discover")
    public SessionContextService.EmailDiscoveryResult discoverTenantByEmail(
            @Valid @RequestBody EmailDiscoveryRequest body
    ) {
        return sessionContextService.discoverByEmail(body.email());
    }

    @GetMapping("/api/v1/auth/me")
    public SessionContextService.SessionContextResponse me(Authentication authentication) {
        return sessionContextService.resolveSession(authentication);
    }

    @GetMapping("/api/v1/admin/me")
    public AdminMeResponse adminMe(Authentication authentication) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return new AdminMeResponse(
                principal.issuer(),
                principal.subject(),
                principal.email(),
                principal.role(),
                principal.tenantId(),
                principal.authTime(),
                principal.acr(),
                principal.isGlobal()
        );
    }

    @PostMapping("/api/v1/workspace/access-requests")
    public ResponseEntity<AccessRequestView> submitWorkspaceAccessRequest(
            @Valid @RequestBody WorkspaceAccessRequestBody body,
            Authentication authentication
    ) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        if (session.tenantSlug() == null) {
            throw new IllegalArgumentException("Workspace access requests require an enterprise session");
        }
        AccessRequestView created = entitlementService.submitSiloAccessRequest(new SubmitAccessRequestCmd(
                session.tenantSlug(),
                session.email() != null ? session.email() : session.subject(),
                session.email(),
                body.productCode(),
                body.moduleCode(),
                body.featureCode(),
                body.reason()
        ));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/api/v1/admin/approvals")
    public List<ApprovalRequestResponse> listApprovals(Authentication authentication) {
        AdminPrincipal viewer = adminPrincipalResolver.resolve(authentication);
        return approvalSummaryEnricher.enrichAll(approvalService.listRequests(viewer), viewer);
    }

    @PostMapping("/api/v1/admin/approvals/{id}/approve")
    public ApprovalRequestResponse approve(
            @PathVariable("id") UUID id,
            @Valid @RequestBody ApprovalDecisionRequest body,
            Authentication authentication
    ) {
        AdminPrincipal approver = adminPrincipalResolver.resolve(authentication);
        ApprovalRequestEntity updated = approvalService.approve(id, approver, body.expectedVersion(), body.reason());
        return approvalSummaryEnricher.enrichOne(updated, approver);
    }

    @PostMapping("/api/v1/admin/approvals/{id}/reject")
    public ApprovalRequestResponse reject(
            @PathVariable("id") UUID id,
            @Valid @RequestBody ApprovalDecisionRequest body,
            Authentication authentication
    ) {
        AdminPrincipal approver = adminPrincipalResolver.resolve(authentication);
        ApprovalRequestEntity updated = approvalService.reject(id, approver, body.expectedVersion(), body.reason());
        return approvalSummaryEnricher.enrichOne(updated, approver);
    }

    @PostMapping("/api/v1/admin/approvals/{id}/withdraw")
    public ApprovalRequestResponse withdraw(
            @PathVariable("id") UUID id,
            @Valid @RequestBody ApprovalDecisionRequest body,
            Authentication authentication
    ) {
        AdminPrincipal requester = adminPrincipalResolver.resolve(authentication);
        ApprovalRequestEntity updated = approvalService.withdraw(id, requester, body.expectedVersion(), body.reason());
        return approvalSummaryEnricher.enrichOne(updated, requester);
    }

    public record ApprovalDecisionRequest(
            @NotNull Long expectedVersion,
            String reason
    ) {
    }

    public record EmailDiscoveryRequest(
            @NotBlank String email
    ) {
    }

    public record WorkspaceAccessRequestBody(
            @NotBlank String productCode,
            String moduleCode,
            String featureCode,
            String reason
    ) {
    }

    public record PublicTenantOption(
            UUID id,
            String unitCode,
            String displayName
    ) {
    }

    public record AdminMeResponse(
            String issuer,
            String subject,
            String email,
            AdminRole role,
            UUID tenantId,
            Instant authTime,
            String acr,
            boolean global
    ) {
    }

    public record ApprovalRequestResponse(
            UUID id,
            String operationId,
            ActionType actionType,
            UUID tenantId,
            String targetId,
            String payloadJson,
            ApprovalStatus status,
            String requesterIss,
            String requesterSub,
            String approverIss,
            String approverSub,
            String decisionReason,
            Instant expiresAt,
            Long version,
            Instant createdAt,
            Instant updatedAt,
            String targetDisplayName,
            String targetEmail,
            String targetEmployeeCode,
            String tenantSlug,
            String tenantDisplayName,
            String requesterDisplayName,
            String approverDisplayName,
            String actionImpactSummary,
            boolean selfRequest,
            boolean canApprove,
            boolean canReject,
            boolean canWithdraw
    ) {
        public static ApprovalRequestResponse from(ApprovalRequestEntity entity) {
            return new ApprovalRequestResponse(
                    entity.getId(),
                    entity.getOperationId(),
                    entity.getActionType(),
                    entity.getTenantId(),
                    entity.getTargetId(),
                    entity.getPayloadJson(),
                    entity.getStatus(),
                    entity.getRequesterIss(),
                    entity.getRequesterSub(),
                    entity.getApproverIss(),
                    entity.getApproverSub(),
                    entity.getDecisionReason(),
                    entity.getExpiresAt(),
                    entity.getVersion(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    entity.getRequesterSub(),
                    entity.getApproverSub(),
                    null,
                    false,
                    false,
                    false,
                    false
            );
        }
    }
}
