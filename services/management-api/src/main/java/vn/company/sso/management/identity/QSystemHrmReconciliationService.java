package vn.company.sso.management.identity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class QSystemHrmReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(QSystemHrmReconciliationService.class);

    private final HrmProperties hrmProperties;
    private final QSystemHrmGateway qSystemHrmGateway;
    private final HrmSyncService hrmSyncService;
    private final TenantRepository tenantRepository;
    private final IdentityRecordRepository identityRecordRepository;
    private final AdminBindingRepository adminBindingRepository;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Instant lastSyncAt;
    private volatile String lastSyncTrigger;
    private volatile String lastSyncOutcome = "NEVER";
    private volatile ReconcileStats lastStats;
    private volatile String lastError;

    public QSystemHrmReconciliationService(
            HrmProperties hrmProperties,
            QSystemHrmGateway qSystemHrmGateway,
            HrmSyncService hrmSyncService,
            TenantRepository tenantRepository,
            IdentityRecordRepository identityRecordRepository,
            AdminBindingRepository adminBindingRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            AuditService auditService,
            ObjectMapper objectMapper
    ) {
        this.hrmProperties = Objects.requireNonNull(hrmProperties);
        this.qSystemHrmGateway = Objects.requireNonNull(qSystemHrmGateway);
        this.hrmSyncService = Objects.requireNonNull(hrmSyncService);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    public HrmSyncStatusSnapshot getStatus() {
        return new HrmSyncStatusSnapshot(
                hrmProperties.isAuthoritativeOnly(),
                hrmProperties.getQsystem().isEnabled(),
                hrmProperties.getQsystem().getTenantSlug(),
                hrmProperties.getQsystem().getReconcileFixedDelayMs(),
                running.get(),
                lastSyncAt,
                lastSyncTrigger,
                lastSyncOutcome,
                lastStats,
                lastError
        );
    }

    @Scheduled(
            fixedDelayString = "${sso.hrm.qsystem.reconcile-fixed-delay-ms:300000}",
            initialDelayString = "${sso.hrm.qsystem.reconcile-initial-delay-ms:15000}"
    )
    public void scheduledReconcile() {
        if (!hrmProperties.getQsystem().isEnabled()) {
            return;
        }
        try {
            reconcileInternal("SCHEDULED", null);
        } catch (RuntimeException ex) {
            log.warn("Scheduled QSystem HRM reconciliation failed: {}", ex.getMessage());
        }
    }

    public HrmSyncStatusSnapshot triggerManualReconcile(AdminPrincipal actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.TENANT_ADMIN) {
            throw new ForbiddenException("Role " + actor.role() + " is not permitted to trigger HRM sync");
        }
        if (!hrmProperties.getQsystem().isEnabled()) {
            throw new ConflictException("QSystem HRM integration is not enabled on this server");
        }
        String tenantSlug = hrmProperties.getQsystem().getTenantSlug();
        TenantEntity tenant = tenantRepository.findBySlug(tenantSlug)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantSlug));
        if (!actor.isGlobal()) {
            adminPrincipalResolver.assertCanAccessTenant(actor, tenant.getId(), "HRM_QSYSTEM_SYNC", null);
        }
        return reconcileInternal("MANUAL", actor);
    }

    HrmSyncStatusSnapshot reconcileInternal(String trigger, AdminPrincipal actor) {
        if (!running.compareAndSet(false, true)) {
            if ("MANUAL".equals(trigger)) {
                throw new ConflictException("HRM synchronization is already in progress");
            }
            return getStatus();
        }

        String operationId = "hrm-reconcile-" + UUID.randomUUID();
        String correlationId = CorrelationIdFilter.currentCorrelationId();
        String tenantSlug = hrmProperties.getQsystem().getTenantSlug();

        int totalHrmUsers = 0;
        int created = 0;
        int updated = 0;
        int disabled = 0;
        int enabled = 0;
        int unchanged = 0;
        int linked = 0;
        int failed = 0;
        String firstFailure = null;
        UUID tenantId = null;

        try {
            TenantEntity tenant = tenantRepository.findBySlug(tenantSlug)
                    .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantSlug));
            tenantId = tenant.getId();
            if (tenant.getStatus() != TenantStatus.ACTIVE) {
                throw new ConflictException("Tenant " + tenantSlug + " is not ACTIVE (status=" + tenant.getStatus() + ")");
            }

            List<QSystemHrmGateway.QSystemEmployeeRecord> employees = qSystemHrmGateway.fetchEmployees(tenantSlug);
            totalHrmUsers = employees.size();

            List<IdentityRecordEntity> existingList =
                    identityRecordRepository.findByTenantIdOrderByCreatedAtDesc(tenant.getId());
            Map<String, IdentityRecordEntity> byCode = new HashMap<>();
            Map<String, IdentityRecordEntity> bySubject = new HashMap<>();
            Map<String, IdentityRecordEntity> byEmail = new HashMap<>();
            for (IdentityRecordEntity rec : existingList) {
                if (StringUtils.hasText(rec.getEmployeeCode())) {
                    byCode.put(rec.getEmployeeCode().trim(), rec);
                }
                if (StringUtils.hasText(rec.getSubject())) {
                    bySubject.put(rec.getSubject().trim(), rec);
                }
                if (StringUtils.hasText(rec.getEmail())) {
                    byEmail.put(rec.getEmail().trim().toLowerCase(Locale.ROOT), rec);
                }
            }

            Set<UUID> matchedIdentityIds = new HashSet<>();

            for (QSystemHrmGateway.QSystemEmployeeRecord emp : employees) {
                try {
                    String effectiveCode = StringUtils.hasText(emp.employeeCode())
                            ? emp.employeeCode().trim()
                            : "QS-" + emp.userId().trim();
                    String normalizedEmail = emp.email().trim().toLowerCase(Locale.ROOT);
                    String fullName = StringUtils.hasText(emp.fullName())
                            ? emp.fullName().trim()
                            : effectiveCode;
                    String firstName = HrmSyncService.firstPart(fullName);
                    String lastName = HrmSyncService.lastPart(fullName);
                    boolean activeInHrm = "ACTIVE".equalsIgnoreCase(emp.status());
                    long incomingVersion = Math.max(1L, emp.sourceVersion());

                    IdentityRecordEntity existing = resolveExisting(emp, effectiveCode, normalizedEmail, byCode, bySubject, byEmail);

                    if (existing == null) {
                        if (!activeInHrm) {
                            unchanged++;
                            continue;
                        }
                        HrmSyncResult res = hrmSyncService.processEvent(
                                new HrmIdentityEventRequest(
                                        operationId + ":create:" + effectiveCode,
                                        tenantSlug,
                                        effectiveCode,
                                        incomingVersion,
                                        HrmEventType.USER_CREATED,
                                        normalizedEmail,
                                        firstName,
                                        lastName
                                ),
                                operationId + ":create:" + effectiveCode
                        );
                        created++;
                        if (res.identityId() != null) {
                            matchedIdentityIds.add(res.identityId());
                        }
                        if (notifyLinkQuietly(emp.userId(), effectiveCode, res.issuer(), res.subject(), tenantSlug, res.sourceVersion())) {
                            linked++;
                        }
                        continue;
                    }

                    matchedIdentityIds.add(existing.getId());

                    if (existing.getStatus() == IdentityStatus.DELETED
                            || existing.getStatus() == IdentityStatus.DELETING
                            || existing.getIdentitySource() != IdentitySource.HRM) {
                        unchanged++;
                        continue;
                    }

                    boolean mutated = false;
                    long currentVersion = existing.getSourceVersion();

                    boolean profileChanged = !normalizedEmail.equalsIgnoreCase(existing.getEmail())
                            || !fullName.equals(existing.getFullName());
                    if (profileChanged) {
                        long nextVersion = Math.max(incomingVersion, currentVersion + 1L);
                        HrmSyncResult res = hrmSyncService.processEvent(
                                new HrmIdentityEventRequest(
                                        operationId + ":upd:" + existing.getEmployeeCode(),
                                        tenantSlug,
                                        existing.getEmployeeCode(),
                                        nextVersion,
                                        HrmEventType.USER_UPDATED,
                                        normalizedEmail,
                                        firstName,
                                        lastName
                                ),
                                operationId + ":upd:" + existing.getEmployeeCode()
                        );
                        currentVersion = res.sourceVersion();
                        updated++;
                        mutated = true;
                    }

                    if (!activeInHrm && existing.getStatus() == IdentityStatus.ACTIVE) {
                        long nextVersion = Math.max(incomingVersion, currentVersion + 1L);
                        HrmSyncResult res = hrmSyncService.processEvent(
                                new HrmIdentityEventRequest(
                                        operationId + ":dis:" + existing.getEmployeeCode(),
                                        tenantSlug,
                                        existing.getEmployeeCode(),
                                        nextVersion,
                                        HrmEventType.USER_DISABLED,
                                        null,
                                        null,
                                        null
                                ),
                                operationId + ":dis:" + existing.getEmployeeCode()
                        );
                        currentVersion = res.sourceVersion();
                        disabled++;
                        mutated = true;
                    } else if (activeInHrm && existing.getStatus() == IdentityStatus.DISABLED) {
                        long nextVersion = Math.max(incomingVersion, currentVersion + 1L);
                        HrmSyncResult res = hrmSyncService.processEvent(
                                new HrmIdentityEventRequest(
                                        operationId + ":ena:" + existing.getEmployeeCode(),
                                        tenantSlug,
                                        existing.getEmployeeCode(),
                                        nextVersion,
                                        HrmEventType.USER_ENABLED,
                                        null,
                                        null,
                                        null
                                ),
                                operationId + ":ena:" + existing.getEmployeeCode()
                        );
                        currentVersion = res.sourceVersion();
                        enabled++;
                        mutated = true;
                    }

                    boolean needsLinkBack = !Objects.equals(emp.ssoSubject(), existing.getSubject())
                            || !Objects.equals(emp.ssoIssuer(), existing.getIssuer());
                    if (needsLinkBack) {
                        if (notifyLinkQuietly(
                                emp.userId(),
                                existing.getEmployeeCode(),
                                existing.getIssuer(),
                                existing.getSubject(),
                                tenantSlug,
                                currentVersion
                        )) {
                            linked++;
                        }
                    }

                    if (!mutated) {
                        unchanged++;
                    }
                } catch (RuntimeException ex) {
                    failed++;
                    if (firstFailure == null) {
                        firstFailure = "userId=" + emp.userId() + ": " + ex.getMessage();
                    }
                    log.warn("Failed to reconcile QSystem HRM employee userId={} email={}: {}",
                            emp.userId(), emp.email(), ex.getMessage());
                }
            }

            // Disable orphaned active HRM identities removed from QSystem (skip if QSystem returned 0 rows as a safety guard, and never lock out active admin bindings)
            if (totalHrmUsers > 0) {
                for (IdentityRecordEntity rec : existingList) {
                    if (matchedIdentityIds.contains(rec.getId())) {
                        continue;
                    }
                    if (rec.getIdentitySource() != IdentitySource.HRM || rec.getStatus() != IdentityStatus.ACTIVE) {
                        continue;
                    }
                    if (adminBindingRepository.findByIssuerAndSubjectAndActiveTrue(rec.getIssuer(), rec.getSubject()).isPresent()) {
                        continue;
                    }
                    try {
                        hrmSyncService.processEvent(
                                new HrmIdentityEventRequest(
                                        operationId + ":orphan:" + rec.getEmployeeCode(),
                                        tenantSlug,
                                        rec.getEmployeeCode(),
                                        rec.getSourceVersion() + 1L,
                                        HrmEventType.USER_DISABLED,
                                        null,
                                        null,
                                        null
                                ),
                                operationId + ":orphan:" + rec.getEmployeeCode()
                        );
                        disabled++;
                    } catch (RuntimeException ex) {
                        failed++;
                        if (firstFailure == null) {
                            firstFailure = "orphan=" + rec.getEmployeeCode() + ": " + ex.getMessage();
                        }
                        log.warn("Failed to disable orphaned HRM identity employeeCode={}: {}",
                                rec.getEmployeeCode(), ex.getMessage());
                    }
                }
            }

            ReconcileStats stats = new ReconcileStats(
                    totalHrmUsers, created, updated, disabled, enabled, unchanged, linked, failed
            );
            String outcome = failed == 0 ? "SUCCESS" : "PARTIAL";
            this.lastSyncAt = Instant.now();
            this.lastSyncTrigger = trigger;
            this.lastSyncOutcome = outcome;
            this.lastStats = stats;
            this.lastError = firstFailure;

            recordAudit(correlationId, operationId, actor, tenantId, outcome, stats, firstFailure);
            return getStatus();
        } catch (RuntimeException ex) {
            this.lastSyncAt = Instant.now();
            this.lastSyncTrigger = trigger;
            this.lastSyncOutcome = "FAILED";
            this.lastError = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            recordAudit(correlationId, operationId, actor, tenantId, "FAILED", null, this.lastError);
            throw ex;
        } finally {
            running.set(false);
        }
    }

    private IdentityRecordEntity resolveExisting(
            QSystemHrmGateway.QSystemEmployeeRecord emp,
            String effectiveCode,
            String normalizedEmail,
            Map<String, IdentityRecordEntity> byCode,
            Map<String, IdentityRecordEntity> bySubject,
            Map<String, IdentityRecordEntity> byEmail
    ) {
        if (StringUtils.hasText(emp.ssoSubject())) {
            IdentityRecordEntity bySub = bySubject.get(emp.ssoSubject().trim());
            if (bySub != null) {
                return bySub;
            }
        }
        IdentityRecordEntity byEmpCode = byCode.get(effectiveCode);
        if (byEmpCode != null) {
            return byEmpCode;
        }
        return byEmail.get(normalizedEmail);
    }

    private boolean notifyLinkQuietly(
            String userId,
            String employeeCode,
            String issuer,
            String subject,
            String tenantSlug,
            long sourceVersion
    ) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(issuer) || !StringUtils.hasText(subject)) {
            return false;
        }
        try {
            qSystemHrmGateway.notifyIdentityLink(new QSystemHrmGateway.QSystemIdentityLinkPayload(
                    userId,
                    employeeCode,
                    issuer,
                    subject,
                    tenantSlug,
                    sourceVersion
            ));
            return true;
        } catch (RuntimeException ex) {
            log.warn("Failed to notify QSystem identity link for userId={} subject={}: {}",
                    userId, subject, ex.getMessage());
            return false;
        }
    }

    private void recordAudit(
            String correlationId,
            String operationId,
            AdminPrincipal actor,
            UUID tenantId,
            String outcome,
            ReconcileStats stats,
            String error
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("trigger", lastSyncTrigger);
        details.put("tenantSlug", hrmProperties.getQsystem().getTenantSlug());
        if (stats != null) {
            details.put("totalHrmUsers", stats.totalHrmUsers());
            details.put("created", stats.created());
            details.put("updated", stats.updated());
            details.put("disabled", stats.disabled());
            details.put("enabled", stats.enabled());
            details.put("unchanged", stats.unchanged());
            details.put("linked", stats.linked());
            details.put("failed", stats.failed());
        }
        if (error != null) {
            details.put("error", error);
        }
        try {
            auditService.record(new AuditRecordCmd(
                    correlationId,
                    operationId,
                    actor != null ? actor.issuer() : "system:hrm-reconciler",
                    actor != null ? actor.subject() : "qsystem-hrm-reconciler",
                    tenantId,
                    "HRM_QSYSTEM_RECONCILE",
                    "HRM_SYNC",
                    hrmProperties.getQsystem().getTenantSlug(),
                    outcome,
                    toJson(details)
            ));
        } catch (RuntimeException ex) {
            log.warn("Failed to record HRM reconcile audit log: {}", ex.getMessage());
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    public record ReconcileStats(
            int totalHrmUsers,
            int created,
            int updated,
            int disabled,
            int enabled,
            int unchanged,
            int linked,
            int failed
    ) {
    }

    public record HrmSyncStatusSnapshot(
            boolean authoritativeOnly,
            boolean qsystemEnabled,
            String tenantSlug,
            long reconcileIntervalMs,
            boolean running,
            Instant lastSyncAt,
            String lastSyncTrigger,
            String lastSyncOutcome,
            ReconcileStats lastStats,
            String lastError
    ) {
    }
}
