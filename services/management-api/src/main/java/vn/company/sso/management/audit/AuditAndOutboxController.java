package vn.company.sso.management.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.app.AppStatus;
import vn.company.sso.management.app.ApplicationRepository;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.governance.ApprovalRequestRepository;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.outbox.EventDeliveryEntity;
import vn.company.sso.management.outbox.EventDeliveryRepository;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxEventRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public class AuditAndOutboxController {

    private static final List<String> DLQ_STATUSES = List.of("FAILED", "DLQ");

    private final TenantRepository tenantRepository;
    private final ApplicationRepository applicationRepository;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final AuditLogRepository auditLogRepository;
    private final AuditService auditService;
    private final OutboxEventRepository outboxEventRepository;
    private final EventDeliveryRepository eventDeliveryRepository;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public AuditAndOutboxController(
            TenantRepository tenantRepository,
            ApplicationRepository applicationRepository,
            ApprovalRequestRepository approvalRequestRepository,
            AuditLogRepository auditLogRepository,
            AuditService auditService,
            OutboxEventRepository outboxEventRepository,
            EventDeliveryRepository eventDeliveryRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.applicationRepository = Objects.requireNonNull(applicationRepository);
        this.approvalRequestRepository = Objects.requireNonNull(approvalRequestRepository);
        this.auditLogRepository = Objects.requireNonNull(auditLogRepository);
        this.auditService = Objects.requireNonNull(auditService);
        this.outboxEventRepository = Objects.requireNonNull(outboxEventRepository);
        this.eventDeliveryRepository = Objects.requireNonNull(eventDeliveryRepository);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    @GetMapping("/dashboard/summary")
    @Transactional(readOnly = true)
    public DashboardSummaryResponse dashboardSummary(Authentication authentication) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        if (principal.isGlobal()) {
            long totalTenants = tenantRepository.countByStatusNot(TenantStatus.DELETED);
            long activeTenants = tenantRepository.countByStatus(TenantStatus.ACTIVE);
            long totalApps = applicationRepository.countByStatusNot(AppStatus.DELETED);
            long activeApps = applicationRepository.countByStatus(AppStatus.ACTIVE);
            List<vn.company.sso.management.governance.ApprovalRequestEntity> pendingList =
                    approvalRequestRepository.findByStatusOrderByCreatedAtDesc(ApprovalStatus.PENDING);
            long pendingApprovals = pendingList.size();
            long pendingSubmittedByMe = pendingList.stream()
                    .filter(r -> isOwnPendingRequest(r, principal))
                    .count();
            long pendingForMe = pendingApprovals - pendingSubmittedByMe;
            Instant oldestPendingAt = pendingList.stream()
                    .map(vn.company.sso.management.governance.ApprovalRequestEntity::getCreatedAt)
                    .filter(Objects::nonNull)
                    .min(Instant::compareTo)
                    .orElse(null);
            long pendingOutboxEvents = outboxEventRepository.countByStatus("PENDING");
            long failedOutboxEvents = outboxEventRepository.countByStatus("FAILED");
            long pendingDeliveries = eventDeliveryRepository.countByStatus("PENDING");
            long dlqDeliveries = eventDeliveryRepository.countByStatusIn(DLQ_STATUSES);
            List<TenantEntity> allTenants = tenantRepository.findAllByOrderByCreatedAtDesc().stream()
                    .filter(t -> t.getStatus() != TenantStatus.DELETED)
                    .toList();
            long mfaEnforcedTenants = allTenants.stream()
                    .filter(t -> !"OPTIONAL".equalsIgnoreCase(t.getMfaPolicy())
                            && !"DISABLED".equalsIgnoreCase(t.getMfaPolicy()))
                    .count();
            long brandedTenants = allTenants.stream()
                    .filter(t -> StringUtils.hasText(t.getLogoUrl()) || StringUtils.hasText(t.getPrimaryColor()))
                    .count();
            int healthScore = computeSecurityHealthScore(
                    activeTenants, totalTenants, activeApps, pendingApprovals,
                    failedOutboxEvents, dlqDeliveries, mfaEnforcedTenants
            );
            return new DashboardSummaryResponse(
                    totalTenants,
                    activeTenants,
                    totalApps,
                    activeApps,
                    pendingApprovals,
                    pendingOutboxEvents,
                    failedOutboxEvents,
                    pendingDeliveries,
                    dlqDeliveries,
                    healthScore,
                    mfaEnforcedTenants,
                    brandedTenants,
                    pendingForMe,
                    pendingSubmittedByMe,
                    oldestPendingAt,
                    Instant.now()
            );
        }

        UUID tenantId = principal.tenantId();
        if (tenantId == null) {
            return new DashboardSummaryResponse(0, 0, 0, 0, 0, 0, 0, 0, 0, 100, 0, 0, 0, 0, null, Instant.now());
        }
        Optional<TenantEntity> tenantOpt = tenantRepository.findById(tenantId);
        long totalTenants = tenantOpt.filter(t -> t.getStatus() != TenantStatus.DELETED).isPresent() ? 1L : 0L;
        long activeTenants = tenantOpt.filter(t -> t.getStatus() == TenantStatus.ACTIVE).isPresent() ? 1L : 0L;
        long totalApps = applicationRepository.countByTenantIdAndStatusNot(tenantId, AppStatus.DELETED);
        long activeApps = applicationRepository.countByTenantIdAndStatus(tenantId, AppStatus.ACTIVE);
        List<vn.company.sso.management.governance.ApprovalRequestEntity> tenantPendingList =
                approvalRequestRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                        .filter(r -> r.getStatus() == ApprovalStatus.PENDING)
                        .toList();
        long pendingApprovals = tenantPendingList.size();
        long pendingSubmittedByMe = tenantPendingList.stream()
                .filter(r -> isOwnPendingRequest(r, principal))
                .count();
        long pendingForMe = pendingApprovals - pendingSubmittedByMe;
        Instant oldestPendingAt = tenantPendingList.stream()
                .map(vn.company.sso.management.governance.ApprovalRequestEntity::getCreatedAt)
                .filter(Objects::nonNull)
                .min(Instant::compareTo)
                .orElse(null);
        long pendingOutboxEvents = outboxEventRepository.countByTenantIdAndStatus(tenantId, "PENDING");
        long failedOutboxEvents = outboxEventRepository.countByTenantIdAndStatus(tenantId, "FAILED");
        long pendingDeliveries = eventDeliveryRepository.countByTenantIdAndStatus(tenantId, "PENDING");
        long dlqDeliveries = eventDeliveryRepository.countByTenantIdAndStatusIn(tenantId, DLQ_STATUSES);
        long mfaEnforcedTenants = tenantOpt
                .filter(t -> !"OPTIONAL".equalsIgnoreCase(t.getMfaPolicy())
                        && !"DISABLED".equalsIgnoreCase(t.getMfaPolicy()))
                .isPresent() ? 1L : 0L;
        long brandedTenants = tenantOpt
                .filter(t -> StringUtils.hasText(t.getLogoUrl()) || StringUtils.hasText(t.getPrimaryColor()))
                .isPresent() ? 1L : 0L;
        int healthScore = computeSecurityHealthScore(
                activeTenants, totalTenants, activeApps, pendingApprovals,
                failedOutboxEvents, dlqDeliveries, mfaEnforcedTenants
        );

        return new DashboardSummaryResponse(
                totalTenants,
                activeTenants,
                totalApps,
                activeApps,
                pendingApprovals,
                pendingOutboxEvents,
                failedOutboxEvents,
                pendingDeliveries,
                dlqDeliveries,
                healthScore,
                mfaEnforcedTenants,
                brandedTenants,
                pendingForMe,
                pendingSubmittedByMe,
                oldestPendingAt,
                Instant.now()
        );
    }

    private static boolean isOwnPendingRequest(
            vn.company.sso.management.governance.ApprovalRequestEntity req,
            AdminPrincipal viewer
    ) {
        return Objects.equals(viewer.subject(), req.getRequesterSub())
                && (req.getRequesterIss() == null || Objects.equals(viewer.issuer(), req.getRequesterIss()));
    }

    private int computeSecurityHealthScore(
            long activeTenants,
            long totalTenants,
            long activeApps,
            long pendingApprovals,
            long failedOutbox,
            long dlqDeliveries,
            long mfaEnforcedTenants
    ) {
        int score = 100;
        if (failedOutbox > 0) {
            score -= Math.min(20, (int) failedOutbox * 5);
        }
        if (dlqDeliveries > 0) {
            score -= Math.min(20, (int) dlqDeliveries * 5);
        }
        if (pendingApprovals > 5) {
            score -= Math.min(10, (int) (pendingApprovals - 5) * 2);
        }
        if (totalTenants > 0 && mfaEnforcedTenants < totalTenants) {
            long unguarded = totalTenants - mfaEnforcedTenants;
            score -= Math.min(15, (int) unguarded * 5);
        }
        if (totalTenants > 0 && activeTenants == 0 && activeApps == 0) {
            score -= 5;
        }
        return Math.max(35, Math.min(100, score));
    }

    @GetMapping("/audit-logs")
    @Transactional(readOnly = true)
    public List<AuditLogResponse> listAuditLogs(
            @RequestParam(value = "operationId", required = false) String operationId,
            @RequestParam(value = "correlationId", required = false) String correlationId,
            @RequestParam(value = "tenantId", required = false) UUID tenantId,
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "outcome", required = false) String outcome,
            @RequestParam(value = "action", required = false) String actionFilter,
            @RequestParam(value = "q", required = false) String queryText,
            @RequestParam(value = "from", required = false) String fromIso,
            @RequestParam(value = "to", required = false) String toIso,
            @RequestParam(value = "limit", required = false, defaultValue = "100") int limit,
            @RequestParam(value = "offset", required = false, defaultValue = "0") int offset,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        List<AuditLogEntity> logs = filterAuditLogs(
                queryAuditLogs(principal, operationId, correlationId, tenantId),
                source, outcome, actionFilter, queryText,
                parseOptionalInstant(fromIso, "from"),
                parseOptionalInstant(toIso, "to")
        );
        if (logs.isEmpty()) {
            return List.of();
        }
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.min(Math.max(1, limit), 200);
        return logs.stream()
                .skip(safeOffset)
                .limit(safeLimit)
                .map(AuditLogResponse::from)
                .toList();
    }

    private List<AuditLogEntity> filterAuditLogs(
            List<AuditLogEntity> base,
            String source,
            String outcome,
            String actionFilter,
            String queryText,
            Instant fromInstant,
            Instant toInstant
    ) {
        String normalizedSource = StringUtils.hasText(source) ? source.trim().toUpperCase(java.util.Locale.ROOT) : "ALL";
        String normalizedOutcome = StringUtils.hasText(outcome) ? outcome.trim().toUpperCase(java.util.Locale.ROOT) : null;
        String normalizedAction = StringUtils.hasText(actionFilter) ? actionFilter.trim().toUpperCase(java.util.Locale.ROOT) : null;
        String normalizedQuery = StringUtils.hasText(queryText) ? queryText.trim().toLowerCase(java.util.Locale.ROOT) : null;

        return base.stream()
                .filter(item -> {
                    boolean automated = isAutomatedAudit(item);
                    if ("MANUAL".equals(normalizedSource)) return !automated;
                    if ("AUTOMATED".equals(normalizedSource)) return automated;
                    return true;
                })
                .filter(item -> normalizedOutcome == null
                        || (item.getOutcome() != null && item.getOutcome().equalsIgnoreCase(normalizedOutcome)))
                .filter(item -> normalizedAction == null
                        || (item.getAction() != null && item.getAction().toUpperCase(java.util.Locale.ROOT).contains(normalizedAction)))
                .filter(item -> fromInstant == null
                        || (item.getCreatedAt() != null && !item.getCreatedAt().isBefore(fromInstant)))
                .filter(item -> toInstant == null
                        || (item.getCreatedAt() != null && !item.getCreatedAt().isAfter(toInstant)))
                .filter(item -> normalizedQuery == null || matchesAuditQuery(item, normalizedQuery))
                .toList();
    }

    private static boolean isAutomatedAudit(AuditLogEntity item) {
        String act = item.getAction() != null ? item.getAction().toUpperCase(java.util.Locale.ROOT) : "";
        String iss = item.getActorIss() != null ? item.getActorIss().toUpperCase(java.util.Locale.ROOT) : "";
        return act.startsWith("HRM_RECONCILE") || act.equals("HRM_SYNC_RUN") || iss.startsWith("SYSTEM:");
    }

    private static boolean matchesAuditQuery(AuditLogEntity item, String q) {
        return containsIgnoreCase(item.getAction(), q)
                || containsIgnoreCase(item.getActorSub(), q)
                || containsIgnoreCase(item.getTargetId(), q)
                || containsIgnoreCase(item.getOperationId(), q)
                || containsIgnoreCase(item.getCorrelationId(), q)
                || containsIgnoreCase(item.getDetailsJson(), q);
    }

    private static boolean containsIgnoreCase(String value, String loweredNeedle) {
        return value != null && value.toLowerCase(java.util.Locale.ROOT).contains(loweredNeedle);
    }

    private List<AuditLogEntity> queryAuditLogs(
            AdminPrincipal principal,
            String operationId,
            String correlationId,
            UUID tenantId
    ) {
        List<AuditLogEntity> logs;
        if (principal.isGlobal()) {
            if (StringUtils.hasText(operationId)) {
                logs = auditLogRepository.findByOperationIdOrderByCreatedAtDesc(operationId.trim());
            } else if (StringUtils.hasText(correlationId)) {
                logs = auditLogRepository.findByCorrelationIdOrderByCreatedAtDesc(correlationId.trim());
            } else if (tenantId != null) {
                logs = auditLogRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
            } else {
                logs = auditLogRepository.findAllByOrderByCreatedAtDesc();
            }

            if (StringUtils.hasText(correlationId) && StringUtils.hasText(operationId)) {
                String corr = correlationId.trim();
                logs = logs.stream().filter(l -> corr.equals(l.getCorrelationId())).toList();
            }
            if (tenantId != null) {
                logs = logs.stream().filter(l -> tenantId.equals(l.getTenantId())).toList();
            }
            return logs;
        }

        if (tenantId != null) {
            adminPrincipalResolver.assertCanAccessTenant(principal, tenantId, "AUDIT_LOG_LIST", null);
        }
        UUID scopedTenantId = principal.tenantId();
        if (scopedTenantId == null) {
            return List.of();
        }
        if (StringUtils.hasText(operationId)) {
            logs = auditLogRepository.findByTenantIdAndOperationIdOrderByCreatedAtDesc(
                    scopedTenantId, operationId.trim()
            );
        } else if (StringUtils.hasText(correlationId)) {
            logs = auditLogRepository.findByTenantIdAndCorrelationIdOrderByCreatedAtDesc(
                    scopedTenantId, correlationId.trim()
            );
        } else {
            logs = auditLogRepository.findByTenantIdOrderByCreatedAtDesc(scopedTenantId);
        }
        if (StringUtils.hasText(correlationId) && StringUtils.hasText(operationId)) {
            String corr = correlationId.trim();
            logs = logs.stream().filter(l -> corr.equals(l.getCorrelationId())).toList();
        }
        return logs;
    }

    @GetMapping("/audit-logs/export")
    public ResponseEntity<byte[]> exportAuditLogs(
            @RequestParam(value = "format", required = false, defaultValue = "csv") String format,
            @RequestParam(value = "operationId", required = false) String operationId,
            @RequestParam(value = "correlationId", required = false) String correlationId,
            @RequestParam(value = "tenantId", required = false) UUID tenantId,
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "outcome", required = false) String outcome,
            @RequestParam(value = "action", required = false) String actionFilter,
            @RequestParam(value = "q", required = false) String queryText,
            @RequestParam(value = "from", required = false) String fromIso,
            @RequestParam(value = "to", required = false) String toIso,
            @RequestParam(value = "limit", required = false, defaultValue = "1000") int limit,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        Instant fromInstant = parseOptionalInstant(fromIso, "from");
        Instant toInstant = parseOptionalInstant(toIso, "to");
        int safeLimit = Math.min(Math.max(1, limit), 2000);

        List<AuditLogResponse> filtered = filterAuditLogs(
                queryAuditLogs(principal, operationId, correlationId, tenantId),
                source, outcome, actionFilter, queryText, fromInstant, toInstant
        ).stream()
                .limit(safeLimit)
                .map(AuditLogResponse::from)
                .toList();

        boolean isJson = "json".equalsIgnoreCase(format);
        String timestampSlug = Instant.now().toString().replace(":", "").replace(".", "");
        String filename = "qts-sso-audit-" + timestampSlug + (isJson ? ".json" : ".csv");

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                principal.issuer(),
                principal.subject(),
                principal.tenantId(),
                "AUDIT_LOG_EXPORT",
                "AUDIT_LOG",
                filename,
                "EXPORTED",
                toJson(Map.of("format", isJson ? "json" : "csv", "rowCount", filtered.size()))
        ));

        if (isJson) {
            byte[] jsonBytes = toJson(Map.of(
                    "exportedAt", Instant.now().toString(),
                    "exportedBy", principal.email() != null ? principal.email() : principal.subject(),
                    "count", filtered.size(),
                    "records", filtered
            )).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(jsonBytes);
        }

        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("created_at,action,outcome,actor_sub,actor_iss,tenant_id,target_type,target_id,operation_id,correlation_id,details_json\n");
        for (AuditLogResponse row : filtered) {
            sb.append(csvCell(row.createdAt() != null ? row.createdAt().toString() : "")).append(',')
                    .append(csvCell(row.action())).append(',')
                    .append(csvCell(row.outcome())).append(',')
                    .append(csvCell(row.actorSub())).append(',')
                    .append(csvCell(row.actorIss())).append(',')
                    .append(csvCell(row.tenantId() != null ? row.tenantId().toString() : "")).append(',')
                    .append(csvCell(row.targetType())).append(',')
                    .append(csvCell(row.targetId())).append(',')
                    .append(csvCell(row.operationId())).append(',')
                    .append(csvCell(row.correlationId())).append(',')
                    .append(csvCell(row.detailsJson())).append('\n');
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .body(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static Instant parseOptionalInstant(String raw, String fieldName) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (Exception ex) {
            throw new IllegalArgumentException(
                    "Invalid ISO-8601 timestamp for query parameter '" + fieldName + "': " + raw.trim()
            );
        }
    }

    private static String csvCell(String raw) {
        if (raw == null) {
            return "\"\"";
        }
        String safe = raw;
        if (!safe.isEmpty()) {
            char first = safe.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                safe = "'" + safe;
            }
        }
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    @GetMapping("/outbox")
    @Transactional(readOnly = true)
    public List<OutboxEventResponse> listOutbox(
            @RequestParam(value = "tenantId", required = false) UUID tenantId,
            @RequestParam(value = "status", required = false) String statusFilter,
            @RequestParam(value = "limit", required = false, defaultValue = "100") int limit,
            @RequestParam(value = "offset", required = false, defaultValue = "0") int offset,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        List<OutboxEventEntity> events;

        if (principal.isGlobal()) {
            events = (tenantId != null)
                    ? outboxEventRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                    : outboxEventRepository.findAllByOrderByCreatedAtDesc();
        } else {
            if (tenantId != null) {
                adminPrincipalResolver.assertCanAccessTenant(principal, tenantId, "OUTBOX_LIST", null);
            }
            if (principal.tenantId() == null) {
                return List.of();
            }
            events = outboxEventRepository.findByTenantIdOrderByCreatedAtDesc(principal.tenantId());
        }

        if (StringUtils.hasText(statusFilter)) {
            String normalizedStatus = statusFilter.trim();
            events = events.stream()
                    .filter(e -> normalizedStatus.equalsIgnoreCase(e.getStatus()))
                    .toList();
        }

        if (events.isEmpty()) {
            return List.of();
        }

        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.min(Math.max(1, limit), 200);
        events = events.stream().skip(safeOffset).limit(safeLimit).toList();
        if (events.isEmpty()) {
            return List.of();
        }

        List<String> eventIds = events.stream().map(OutboxEventEntity::getEventId).toList();
        List<EventDeliveryEntity> deliveries =
                eventDeliveryRepository.findByEventIdInOrderByCreatedAtAsc(eventIds);
        java.util.Set<UUID> appIds = deliveries.stream()
                .map(EventDeliveryEntity::getApplicationId)
                .filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        Map<UUID, String> appNamesById = new java.util.HashMap<>();
        if (!appIds.isEmpty()) {
            for (var app : applicationRepository.findAllById(appIds)) {
                appNamesById.put(app.getId(), StringUtils.hasText(app.getDisplayName()) ? app.getDisplayName() : app.getClientId());
            }
        }
        Map<String, List<DeliveryResponse>> deliveriesByEventId = new LinkedHashMap<>();
        for (EventDeliveryEntity delivery : deliveries) {
            deliveriesByEventId
                    .computeIfAbsent(delivery.getEventId(), ignored -> new ArrayList<>())
                    .add(DeliveryResponse.from(delivery, appNamesById.get(delivery.getApplicationId())));
        }

        return events.stream()
                .map(e -> OutboxEventResponse.from(
                        e, deliveriesByEventId.getOrDefault(e.getEventId(), List.of())
                ))
                .toList();
    }

    @PostMapping("/outbox/{eventId}/retry")
    public OutboxEventResponse retryOutboxEvent(
            @PathVariable("eventId") String eventId,
            Authentication authentication
    ) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);

        // 1. Role check (Global Admins, Security Approvers, and Tenant Admins may retry failed sync events)
        if (!principal.isGlobal() && principal.role() != AdminRole.TENANT_ADMIN) {
            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    null,
                    principal.issuer(),
                    principal.subject(),
                    principal.tenantId(),
                    "OUTBOX_RETRY",
                    "OUTBOX_EVENT",
                    eventId,
                    "DENIED",
                    toJson(Map.of("reason", "admin_role_not_allowed", "role", principal.role().name()))
            ));
            throw new ForbiddenException("Role " + principal.role() + " is not permitted to retry outbox events");
        }

        // 2. Load event & enforce tenant scope FIRST before status check
        OutboxEventEntity event = findOutboxEvent(eventId)
                .orElseThrow(() -> new NotFoundException("Outbox event not found: " + eventId));
        adminPrincipalResolver.assertCanAccessTenant(principal, event.getTenantId(), "OUTBOX_RETRY", null);

        // 3. Allow retrying FAILED outbox events OR PUBLISHED events with FAILED/DLQ per-app deliveries
        List<EventDeliveryEntity> existingDeliveries =
                eventDeliveryRepository.findByEventIdOrderByCreatedAtAsc(event.getEventId());
        boolean hasFailedDeliveries = existingDeliveries.stream()
                .anyMatch(d -> "FAILED".equals(d.getStatus()) || "DLQ".equals(d.getStatus()));
        if (!"FAILED".equals(event.getStatus()) && !("PUBLISHED".equals(event.getStatus()) && hasFailedDeliveries)) {
            throw new ConflictException(
                    "Only FAILED outbox events or PUBLISHED events with FAILED/DLQ deliveries can be retried (eventId="
                            + event.getEventId() + ", status=" + event.getStatus() + ")"
            );
        }

        int previousAttempts = event.getAttempts();
        OutboxEventEntity retried = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            OutboxEventEntity managed = outboxEventRepository.findById(event.getId())
                    .orElseThrow(() -> new NotFoundException("Outbox event not found: " + eventId));
            List<EventDeliveryEntity> eventDeliveries =
                    eventDeliveryRepository.findByEventIdOrderByCreatedAtAsc(managed.getEventId());
            boolean managedHasFailedDeliveries = eventDeliveries.stream()
                    .anyMatch(d -> "FAILED".equals(d.getStatus()) || "DLQ".equals(d.getStatus()));
            if (!"FAILED".equals(managed.getStatus()) && !("PUBLISHED".equals(managed.getStatus()) && managedHasFailedDeliveries)) {
                throw new ConflictException(
                        "Outbox event is no longer retryable (status=" + managed.getStatus() + ")"
                );
            }
            managed.setStatus("PENDING");
            managed.setAttempts(0);
            managed.setNextRetryAt(now);
            managed.setUpdatedAt(now);
            managed = outboxEventRepository.saveAndFlush(managed);

            boolean modifiedDeliveries = false;
            for (EventDeliveryEntity delivery : eventDeliveries) {
                if ("FAILED".equals(delivery.getStatus()) || "DLQ".equals(delivery.getStatus())) {
                    delivery.setStatus("PENDING");
                    delivery.setAttempts(0);
                    delivery.setUpdatedAt(now);
                    modifiedDeliveries = true;
                }
            }
            if (modifiedDeliveries) {
                eventDeliveryRepository.saveAllAndFlush(eventDeliveries);
            }
            return managed;
        }));

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                principal.issuer(),
                principal.subject(),
                retried.getTenantId(),
                "OUTBOX_RETRY",
                "OUTBOX_EVENT",
                retried.getEventId(),
                "RETRIED",
                toJson(Map.of(
                        "eventId", retried.getEventId(),
                        "eventType", retried.getEventType(),
                        "previousAttempts", previousAttempts
                ))
        ));

        List<DeliveryResponse> deliveries = eventDeliveryRepository
                .findByEventIdOrderByCreatedAtAsc(retried.getEventId())
                .stream()
                .map(DeliveryResponse::from)
                .toList();
        return OutboxEventResponse.from(retried, deliveries);
    }

    private Optional<OutboxEventEntity> findOutboxEvent(String eventIdOrUuid) {
        Optional<OutboxEventEntity> byEventId = outboxEventRepository.findByEventId(eventIdOrUuid);
        if (byEventId.isPresent()) {
            return byEventId;
        }
        try {
            return outboxEventRepository.findById(UUID.fromString(eventIdOrUuid));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    public record DashboardSummaryResponse(
            long totalTenants,
            long activeTenants,
            long totalApps,
            long activeApps,
            long pendingApprovals,
            long pendingOutboxEvents,
            long failedOutboxEvents,
            long pendingDeliveries,
            long dlqDeliveries,
            int securityHealthScore,
            long mfaEnforcedTenants,
            long brandedTenants,
            long pendingApprovalsForMe,
            long pendingApprovalsSubmittedByMe,
            Instant oldestPendingApprovalAt,
            Instant checkedAt
    ) {
        public DashboardSummaryResponse(
                long totalTenants,
                long activeTenants,
                long totalApps,
                long activeApps,
                long pendingApprovals,
                long pendingOutboxEvents,
                long failedOutboxEvents,
                long pendingDeliveries,
                long dlqDeliveries
        ) {
            this(
                    totalTenants,
                    activeTenants,
                    totalApps,
                    activeApps,
                    pendingApprovals,
                    pendingOutboxEvents,
                    failedOutboxEvents,
                    pendingDeliveries,
                    dlqDeliveries,
                    100,
                    activeTenants,
                    0,
                    pendingApprovals,
                    0,
                    null,
                    Instant.now()
            );
        }
    }

    public record AuditLogResponse(
            UUID id,
            String correlationId,
            String operationId,
            String actorIss,
            String actorSub,
            UUID tenantId,
            String action,
            String targetType,
            String targetId,
            String outcome,
            String detailsJson,
            Instant createdAt
    ) {
        public static AuditLogResponse from(AuditLogEntity entity) {
            return new AuditLogResponse(
                    entity.getId(),
                    entity.getCorrelationId(),
                    entity.getOperationId(),
                    entity.getActorIss(),
                    entity.getActorSub(),
                    entity.getTenantId(),
                    entity.getAction(),
                    entity.getTargetType(),
                    entity.getTargetId(),
                    entity.getOutcome(),
                    entity.getDetailsJson(),
                    entity.getCreatedAt()
            );
        }
    }

    public record DeliveryResponse(
            UUID id,
            String eventId,
            UUID applicationId,
            String status,
            Instant ackedAt,
            int attempts,
            Instant createdAt,
            Instant updatedAt,
            String targetAppName
    ) {
        public static DeliveryResponse from(EventDeliveryEntity entity) {
            return from(entity, null);
        }

        public static DeliveryResponse from(EventDeliveryEntity entity, String targetAppName) {
            return new DeliveryResponse(
                    entity.getId(),
                    entity.getEventId(),
                    entity.getApplicationId(),
                    entity.getStatus(),
                    entity.getAckedAt(),
                    entity.getAttempts(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt(),
                    targetAppName
            );
        }
    }

    public record OutboxEventResponse(
            UUID id,
            String eventId,
            UUID tenantId,
            String tenantSlug,
            String issuer,
            String subject,
            String eventType,
            long eventVersion,
            String payloadJson,
            String status,
            int attempts,
            Instant nextRetryAt,
            Instant createdAt,
            Instant updatedAt,
            List<DeliveryResponse> deliveries
    ) {
        public static OutboxEventResponse from(OutboxEventEntity entity, List<DeliveryResponse> deliveries) {
            return new OutboxEventResponse(
                    entity.getId(),
                    entity.getEventId(),
                    entity.getTenantId(),
                    entity.getTenantSlug(),
                    entity.getIssuer(),
                    entity.getSubject(),
                    entity.getEventType(),
                    entity.getEventVersion(),
                    entity.getPayloadJson(),
                    entity.getStatus(),
                    entity.getAttempts(),
                    entity.getNextRetryAt(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt(),
                    deliveries
            );
        }
    }
}
