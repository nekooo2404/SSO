package vn.company.sso.management.audit;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.company.sso.management.secret.SecretRedactor;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class AuditService {

    private final AuditLogRepository auditLogRepository;
    private final SecretRedactor secretRedactor;

    public AuditService(AuditLogRepository auditLogRepository, SecretRedactor secretRedactor) {
        this.auditLogRepository = auditLogRepository;
        this.secretRedactor = secretRedactor;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditLogEntity record(AuditRecordCmd cmd) {
        Objects.requireNonNull(cmd, "cmd must not be null");
        String redactedDetails = secretRedactor.redactJson(cmd.detailsJson());
        AuditLogEntity entity = new AuditLogEntity(
                UUID.randomUUID(),
                cmd.correlationId(),
                cmd.operationId(),
                cmd.actorIss(),
                cmd.actorSub(),
                cmd.tenantId(),
                cmd.action(),
                cmd.targetType(),
                cmd.targetId(),
                cmd.outcome(),
                redactedDetails,
                Instant.now()
        );
        return auditLogRepository.save(entity);
    }
}
