package vn.company.sso.management.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
@RequestMapping("/api/v1/admin/users")
public class UserAdminController {

    private final UserAdminService userAdminService;
    private final AdminPrincipalResolver adminPrincipalResolver;

    public UserAdminController(
            UserAdminService userAdminService,
            AdminPrincipalResolver adminPrincipalResolver
    ) {
        this.userAdminService = userAdminService;
        this.adminPrincipalResolver = adminPrincipalResolver;
    }

    @GetMapping
    public List<UserResponse> listUsers(
            @RequestParam(value = "tenantId", required = false) UUID tenantId,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(jwt);
        return userAdminService.listUsers(principal, tenantId).stream()
                .map(UserResponse::from)
                .toList();
    }

    @PostMapping("/local")
    public ResponseEntity<UserResponse> createLocalUser(
            @Valid @RequestBody CreateLocalUserRequest request,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(jwt);
        IdentityRecordEntity created = userAdminService.createLocalUser(
                principal,
                new UserAdminService.CreateLocalUserCmd(
                        request.tenantId(),
                        request.employeeCode(),
                        request.email(),
                        request.firstName(),
                        request.lastName()
                )
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(UserResponse.from(created));
    }

    @PatchMapping("/{id}")
    public UserResponse updateUser(
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateUserRequest request,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(jwt);
        IdentityRecordEntity updated = userAdminService.updateUser(
                principal,
                id,
                new UserAdminService.UpdateUserCmd(
                        request.email(),
                        request.firstName(),
                        request.lastName(),
                        request.legalHold(),
                        request.expectedVersion()
                )
        );
        return UserResponse.from(updated);
    }

    @PostMapping("/{id}/revoke-sessions")
    public UserAdminService.RevokeSessionsResult revokeSessions(
            @PathVariable("id") UUID id,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(jwt);
        return userAdminService.revokeSessions(principal, id);
    }

    @PostMapping("/{id}/reset-mfa")
    public UserAdminService.ResetMfaResult resetMfa(
            @PathVariable("id") UUID id,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(jwt);
        return userAdminService.resetMfa(principal, id);
    }

    @PostMapping("/{id}/delete-request")
    public ResponseEntity<UserApprovalResponse> requestDelete(
            @PathVariable("id") UUID id,
            @RequestBody(required = false) DeleteUserRequest request,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(jwt);
        String operationId = request != null ? request.operationId() : null;
        UserAdminService.UserApprovalSubmission submission =
                userAdminService.requestDelete(principal, id, operationId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(UserApprovalResponse.from(submission));
    }

    @PostMapping("/{id}/finalize-delete")
    public ResponseEntity<FinalizeUserDeleteResponse> finalizeDelete(
            @PathVariable("id") UUID id,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(jwt);
        UserAdminService.FinalizeUserDeleteResult result = userAdminService.finalizeDelete(principal, id);
        HttpStatus status = result.finalized() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(new FinalizeUserDeleteResponse(
                result.outcome(),
                result.finalized(),
                UserResponse.from(result.user())
        ));
    }

    public record CreateLocalUserRequest(
            UUID tenantId,
            @NotBlank String employeeCode,
            @NotBlank @Email String email,
            @NotBlank String firstName,
            @NotBlank String lastName
    ) {
    }

    public record UpdateUserRequest(
            @Email String email,
            String firstName,
            String lastName,
            Boolean legalHold,
            Long expectedVersion
    ) {
    }

    public record DeleteUserRequest(
            String operationId
    ) {
    }

    public record UserResponse(
            UUID id,
            UUID tenantId,
            String employeeCode,
            String issuer,
            String subject,
            String email,
            String fullName,
            IdentitySource identitySource,
            long sourceVersion,
            IdentityStatus status,
            boolean legalHold,
            Long version,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static UserResponse from(IdentityRecordEntity entity) {
            return new UserResponse(
                    entity.getId(),
                    entity.getTenantId(),
                    entity.getEmployeeCode(),
                    entity.getIssuer(),
                    entity.getSubject(),
                    entity.getEmail(),
                    entity.getFullName(),
                    entity.getIdentitySource(),
                    entity.getSourceVersion(),
                    entity.getStatus(),
                    entity.isLegalHold(),
                    entity.getVersion(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt()
            );
        }
    }

    public record UserApprovalResponse(
            UserResponse user,
            UUID approvalRequestId,
            String operationId,
            ApprovalStatus approvalStatus,
            Long approvalVersion
    ) {
        public static UserApprovalResponse from(UserAdminService.UserApprovalSubmission submission) {
            return new UserApprovalResponse(
                    UserResponse.from(submission.user()),
                    submission.approvalRequest().getId(),
                    submission.approvalRequest().getOperationId(),
                    submission.approvalRequest().getStatus(),
                    submission.approvalRequest().getVersion()
            );
        }
    }

    public record FinalizeUserDeleteResponse(
            String status,
            boolean finalized,
            UserResponse user
    ) {
    }
}
