package vn.company.sso.management.audit;

import java.util.UUID;

public record AuditRecordCmd(
        String correlationId,
        String operationId,
        String actorIss,
        String actorSub,
        UUID tenantId,
        String action,
        String targetType,
        String targetId,
        String outcome,
        String detailsJson
) {
}
