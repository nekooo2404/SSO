package vn.company.sso.management.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record HrmIdentityEventRequest(
        String operationId,
        @NotBlank String tenantSlug,
        @NotBlank String employeeCode,
        long sourceVersion,
        @NotNull HrmEventType eventType,
        String email,
        String firstName,
        String lastName
) {
}
