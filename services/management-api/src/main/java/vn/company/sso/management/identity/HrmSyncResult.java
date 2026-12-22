package vn.company.sso.management.identity;

import java.util.UUID;

public record HrmSyncResult(
        String outcome,
        String operationId,
        UUID identityId,
        UUID tenantId,
        String employeeCode,
        String issuer,
        String subject,
        IdentityStatus status,
        long sourceVersion,
        String outboxEventId
) {
    public static final String OUTCOME_PROCESSED = "PROCESSED";
    public static final String OUTCOME_IGNORED_STALE = "IGNORED_STALE";
}
