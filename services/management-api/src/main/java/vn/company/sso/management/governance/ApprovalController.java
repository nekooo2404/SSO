package vn.company.sso.management.governance;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
public class ApprovalController {

    private final ApprovalService approvalService;
    private final AdminPrincipalResolver adminPrincipalResolver;

    public ApprovalController(
            ApprovalService approvalService,
            AdminPrincipalResolver adminPrincipalResolver
    ) {
        this.approvalService = approvalService;
        this.adminPrincipalResolver = adminPrincipalResolver;
    }

    @GetMapping("/api/v1/auth/me")
    public AdminMeResponse me(@AuthenticationPrincipal Jwt jwt) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(jwt);
        return new AdminMeResponse(
                principal.issuer(),
                principal.subject(),
                principal.email(),
                principal.role(),
                principal.tenantId(),
                principal.authTime(),
                principal.isGlobal()
        );
    }

    @GetMapping("/api/v1/admin/approvals")
    public List<ApprovalRequestResponse> listApprovals(@AuthenticationPrincipal Jwt jwt) {
        AdminPrincipal viewer = adminPrincipalResolver.resolve(jwt);
        return approvalService.listRequests(viewer).stream()
                .map(ApprovalRequestResponse::from)
                .toList();
    }

    @PostMapping("/api/v1/admin/approvals/{id}/approve")
    public ApprovalRequestResponse approve(
            @PathVariable("id") UUID id,
            @Valid @RequestBody ApprovalDecisionRequest body,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal approver = adminPrincipalResolver.resolve(jwt);
        ApprovalRequestEntity updated = approvalService.approve(id, approver, body.expectedVersion(), body.reason());
        return ApprovalRequestResponse.from(updated);
    }

    @PostMapping("/api/v1/admin/approvals/{id}/reject")
    public ApprovalRequestResponse reject(
            @PathVariable("id") UUID id,
            @Valid @RequestBody ApprovalDecisionRequest body,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal approver = adminPrincipalResolver.resolve(jwt);
        ApprovalRequestEntity updated = approvalService.reject(id, approver, body.expectedVersion(), body.reason());
        return ApprovalRequestResponse.from(updated);
    }

    public record ApprovalDecisionRequest(
            @NotNull Long expectedVersion,
            String reason
    ) {
    }

    public record AdminMeResponse(
            String issuer,
            String subject,
            String email,
            AdminRole role,
            UUID tenantId,
            Instant authTime,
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
            Instant updatedAt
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
                    entity.getUpdatedAt()
            );
        }
    }
}
