package vn.company.sso.management.identity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.coordination.SchedulerLeaseService;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.security.HrmHmacVerifier;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class QSystemHrmReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(QSystemHrmReconciliationService.class);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int MIN_INTERVAL_SECONDS = 30;
    private static final int MAX_INTERVAL_SECONDS = 86_400;

    private final HrmProperties hrmProperties;
    private final QSystemHrmGateway qSystemHrmGateway;
    private final HrmSyncService hrmSyncService;
    private final TenantRepository tenantRepository;
    private final TenantHrmConfigRepository tenantHrmConfigRepository;
    private final IdentityRecordRepository identityRecordRepository;
    private final AdminBindingRepository adminBindingRepository;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final SecretStore secretStore;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final SchedulerLeaseService schedulerLeaseService;

    private final ConcurrentHashMap<UUID, AtomicBoolean> runningByTenant = new ConcurrentHashMap<>();

    @Autowired
    public QSystemHrmReconciliationService(
            HrmProperties hrmProperties,
            QSystemHrmGateway qSystemHrmGateway,
            HrmSyncService hrmSyncService,
            TenantRepository tenantRepository,
            TenantHrmConfigRepository tenantHrmConfigRepository,
            IdentityRecordRepository identityRecordRepository,
            AdminBindingRepository adminBindingRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            SecretStore secretStore,
            AuditService auditService,
            ObjectMapper objectMapper,
            SchedulerLeaseService schedulerLeaseService
    ) {
        this.hrmProperties = Objects.requireNonNull(hrmProperties);
        this.qSystemHrmGateway = Objects.requireNonNull(qSystemHrmGateway);
        this.hrmSyncService = Objects.requireNonNull(hrmSyncService);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.tenantHrmConfigRepository = Objects.requireNonNull(tenantHrmConfigRepository);
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.secretStore = Objects.requireNonNull(secretStore);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.schedulerLeaseService = schedulerLeaseService;
    }

    public QSystemHrmReconciliationService(
            HrmProperties hrmProperties,
            QSystemHrmGateway qSystemHrmGateway,
            HrmSyncService hrmSyncService,
            TenantRepository tenantRepository,
            TenantHrmConfigRepository tenantHrmConfigRepository,
            IdentityRecordRepository identityRecordRepository,
            AdminBindingRepository adminBindingRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            SecretStore secretStore,
            AuditService auditService,
            ObjectMapper objectMapper
    ) {
        this(hrmProperties, qSystemHrmGateway, hrmSyncService, tenantRepository, tenantHrmConfigRepository,
                identityRecordRepository, adminBindingRepository, adminPrincipalResolver, secretStore,
                auditService, objectMapper, null);
    }

    public List<TenantHrmConfigView> listConfigs(AdminPrincipal viewer) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        ensureBootstrapConfigIfNeeded();
        List<TenantHrmConfigEntity> configs;
        if (viewer.isGlobal()) {
            configs = tenantHrmConfigRepository.findAllByOrderByCreatedAtAsc();
        } else if (viewer.tenantId() != null) {
            configs = tenantHrmConfigRepository.findByTenantId(viewer.tenantId()).map(List::of).orElse(List.of());
        } else {
            configs = List.of();
        }
        Map<UUID, TenantEntity> tenantsById = loadTenantsById(configs);
        return configs.stream()
                .map(cfg -> toView(cfg, tenantsById.get(cfg.getTenantId())))
                .toList();
    }

    public UpsertTenantHrmConfigResult upsertTenantConfig(
            AdminPrincipal actor,
            UUID tenantId,
            UpsertTenantHrmConfigCmd cmd
    ) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(cmd, "cmd must not be null");

        if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.TENANT_ADMIN) {
            throw new ForbiddenException("Role " + actor.role() + " is not permitted to configure tenant HRM");
        }
        if (!actor.isGlobal()) {
            adminPrincipalResolver.assertCanAccessTenant(actor, tenantId, "HRM_CONFIG_UPSERT", null);
        }

        TenantEntity tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
        if (tenant.getStatus() == TenantStatus.DELETED) {
            throw new ConflictException("Cannot configure HRM for DELETED tenant " + tenant.getSlug());
        }

        String normalizedBaseUrl = validateBaseUrl(cmd.baseUrl());
        String externalSlug = StringUtils.hasText(cmd.externalTenantSlug())
                ? cmd.externalTenantSlug().trim()
                : tenant.getSlug();
        int intervalSeconds = cmd.reconcileIntervalSeconds() != null
                ? cmd.reconcileIntervalSeconds()
                : 300;
        if (intervalSeconds < MIN_INTERVAL_SECONDS || intervalSeconds > MAX_INTERVAL_SECONDS) {
            throw new IllegalArgumentException(
                    "reconcileIntervalSeconds must be between " + MIN_INTERVAL_SECONDS + " and " + MAX_INTERVAL_SECONDS
            );
        }
        boolean enabled = cmd.enabled() == null || cmd.enabled();

        Optional<TenantHrmConfigEntity> existingOpt = tenantHrmConfigRepository.findByTenantId(tenantId);
        Instant now = Instant.now();
        String secretPath = existingOpt
                .map(TenantHrmConfigEntity::getHmacSecretPath)
                .filter(StringUtils::hasText)
                .orElse(HrmHmacVerifier.tenantHmacSecretPath(tenant.getSlug()));

        boolean shouldGenerateSecret = existingOpt.isEmpty()
                || Boolean.TRUE.equals(cmd.rotateSecret())
                || secretStore.getSecret(secretPath).map(m -> m.get(HrmHmacVerifier.SIGNING_KEY_FIELD)).filter(StringUtils::hasText).isEmpty();

        String oneTimeSecret = null;
        if (shouldGenerateSecret) {
            if (Boolean.TRUE.equals(cmd.rotateSecret()) && HrmHmacVerifier.HRM_SECRET_PATH.equals(secretPath)) {
                // Promote legacy shared-secret tenant to its own isolated per-tenant secret path on rotation
                secretPath = HrmHmacVerifier.tenantHmacSecretPath(tenant.getSlug());
            }
            oneTimeSecret = generateHmacSecret();
            secretStore.putSecret(secretPath, Map.of(HrmHmacVerifier.SIGNING_KEY_FIELD, oneTimeSecret));
        }

        TenantHrmConfigEntity entity;
        if (existingOpt.isPresent()) {
            entity = existingOpt.get();
            entity.setBaseUrl(normalizedBaseUrl);
            entity.setExternalTenantSlug(externalSlug);
            entity.setHmacSecretPath(secretPath);
            entity.setEnabled(enabled);
            entity.setReconcileIntervalSeconds(intervalSeconds);
            entity.setUpdatedAt(now);
        } else {
            entity = new TenantHrmConfigEntity(
                    UUID.randomUUID(),
                    tenantId,
                    "QSYSTEM",
                    normalizedBaseUrl,
                    externalSlug,
                    secretPath,
                    enabled,
                    intervalSeconds,
                    now,
                    now
            );
        }
        entity = tenantHrmConfigRepository.saveAndFlush(entity);

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                "hrm-cfg-" + UUID.randomUUID(),
                actor.issuer(),
                actor.subject(),
                tenantId,
                "HRM_CONFIG_UPSERT",
                "TENANT_HRM_CONFIG",
                entity.getId().toString(),
                "SUCCESS",
                toJson(Map.of(
                        "tenantSlug", tenant.getSlug(),
                        "baseUrl", normalizedBaseUrl,
                        "enabled", enabled,
                        "reconcileIntervalSeconds", intervalSeconds,
                        "secretRotated", shouldGenerateSecret
                ))
        ));

        return new UpsertTenantHrmConfigResult(toView(entity, tenant), oneTimeSecret);
    }

    /**
     * Rotates the per-tenant HRM HMAC secret independently from normal config saves
     * so admins can never accidentally invalidate a live webhook/reconciler key while editing URL/interval.
     */
    public UpsertTenantHrmConfigResult rotateTenantSecret(AdminPrincipal actor, UUID tenantId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");

        if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.TENANT_ADMIN) {
            throw new ForbiddenException("Role " + actor.role() + " is not permitted to rotate HRM secret");
        }
        if (!actor.isGlobal()) {
            adminPrincipalResolver.assertCanAccessTenant(actor, tenantId, "HRM_HMAC_ROTATE", null);
        }

        TenantEntity tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
        TenantHrmConfigEntity entity = tenantHrmConfigRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new NotFoundException("HRM config not found for tenant: " + tenant.getSlug()));

        String secretPath = entity.getHmacSecretPath();
        if (!StringUtils.hasText(secretPath) || HrmHmacVerifier.HRM_SECRET_PATH.equals(secretPath)) {
            secretPath = HrmHmacVerifier.tenantHmacSecretPath(tenant.getSlug());
        }
        String oneTimeSecret = generateHmacSecret();
        secretStore.putSecret(secretPath, Map.of(HrmHmacVerifier.SIGNING_KEY_FIELD, oneTimeSecret));
        entity.setHmacSecretPath(secretPath);
        entity.setUpdatedAt(Instant.now());
        entity = tenantHrmConfigRepository.saveAndFlush(entity);

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                "hrm-rot-" + UUID.randomUUID(),
                actor.issuer(),
                actor.subject(),
                tenantId,
                "HRM_HMAC_ROTATE",
                "TENANT_HRM_CONFIG",
                entity.getId().toString(),
                "SUCCESS",
                toJson(Map.of("tenantSlug", tenant.getSlug(), "hmacSecretPath", secretPath))
        ));

        return new UpsertTenantHrmConfigResult(toView(entity, tenant), oneTimeSecret);
    }

    public HrmSyncStatusSnapshot getStatus(AdminPrincipal viewer, UUID requestedTenantId) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        ensureBootstrapConfigIfNeeded();

        UUID scopedTenantId = resolveScopedTenantId(viewer, requestedTenantId);
        List<TenantHrmConfigEntity> configs = resolveConfigsForScope(viewer, scopedTenantId);
        Map<UUID, TenantEntity> tenantsById = loadTenantsById(configs);

        List<TenantHrmConfigView> views = configs.stream()
                .map(cfg -> toView(cfg, tenantsById.get(cfg.getTenantId())))
                .toList();

        boolean anyEnabled = configs.stream().anyMatch(TenantHrmConfigEntity::isEnabled)
                || (configs.isEmpty() && hrmProperties.getQsystem().isEnabled());
        boolean anyRunning = configs.stream().anyMatch(c -> isRunning(c.getTenantId()));

        if (configs.size() == 1) {
            TenantHrmConfigEntity only = configs.get(0);
            TenantEntity tenant = tenantsById.get(only.getTenantId());
            return new HrmSyncStatusSnapshot(
                    hrmProperties.isAuthoritativeOnly(),
                    only.isEnabled(),
                    tenant != null ? tenant.getSlug() : hrmProperties.getQsystem().getTenantSlug(),
                    only.getReconcileIntervalSeconds() * 1000L,
                    isRunning(only.getTenantId()),
                    only.getLastSyncAt(),
                    only.getLastSyncTrigger(),
                    only.getLastSyncOutcome(),
                    parseStats(only.getLastSyncStatsJson()),
                    only.getLastError(),
                    views
            );
        }

        // Aggregate across multiple configured tenants
        Instant latestSyncAt = null;
        String latestTrigger = null;
        String aggOutcome = configs.isEmpty() ? "NEVER" : "SUCCESS";
        String firstError = null;
        long minIntervalMs = hrmProperties.getQsystem().getReconcileFixedDelayMs();
        int totalHrm = 0, created = 0, updated = 0, disabled = 0, enabled = 0, unchanged = 0, linked = 0, failed = 0;
        boolean hasAnyStats = false;

        for (TenantHrmConfigEntity cfg : configs) {
            minIntervalMs = Math.min(minIntervalMs, cfg.getReconcileIntervalSeconds() * 1000L);
            if (cfg.getLastSyncAt() != null && (latestSyncAt == null || cfg.getLastSyncAt().isAfter(latestSyncAt))) {
                latestSyncAt = cfg.getLastSyncAt();
                latestTrigger = cfg.getLastSyncTrigger();
            }
            if ("FAILED".equals(cfg.getLastSyncOutcome())) {
                aggOutcome = "FAILED";
                if (firstError == null) {
                    firstError = cfg.getLastError();
                }
            } else if ("PARTIAL".equals(cfg.getLastSyncOutcome()) && !"FAILED".equals(aggOutcome)) {
                aggOutcome = "PARTIAL";
                if (firstError == null) {
                    firstError = cfg.getLastError();
                }
            }
            ReconcileStats st = parseStats(cfg.getLastSyncStatsJson());
            if (st != null) {
                hasAnyStats = true;
                totalHrm += st.totalHrmUsers();
                created += st.created();
                updated += st.updated();
                disabled += st.disabled();
                enabled += st.enabled();
                unchanged += st.unchanged();
                linked += st.linked();
                failed += st.failed();
            }
        }
        if (latestSyncAt == null && !configs.isEmpty()) {
            aggOutcome = "NEVER";
        }

        return new HrmSyncStatusSnapshot(
                hrmProperties.isAuthoritativeOnly(),
                anyEnabled,
                configs.size() > 1 ? "ALL (" + configs.size() + ")" : hrmProperties.getQsystem().getTenantSlug(),
                minIntervalMs,
                anyRunning,
                latestSyncAt,
                latestTrigger,
                aggOutcome,
                hasAnyStats ? new ReconcileStats(totalHrm, created, updated, disabled, enabled, unchanged, linked, failed) : null,
                firstError,
                views
        );
    }

    @Scheduled(
            fixedDelayString = "${sso.hrm.qsystem.reconcile-tick-ms:30000}",
            initialDelayString = "${sso.hrm.qsystem.reconcile-initial-delay-ms:15000}"
    )
    public void scheduledReconcile() {
        ensureBootstrapConfigIfNeeded();
        List<TenantHrmConfigEntity> enabledConfigs = tenantHrmConfigRepository.findByEnabledTrueOrderByCreatedAtAsc();
        Instant now = Instant.now();
        for (TenantHrmConfigEntity cfg : enabledConfigs) {
            if (cfg.getLastSyncAt() != null) {
                long elapsedSec = now.getEpochSecond() - cfg.getLastSyncAt().getEpochSecond();
                if (elapsedSec < cfg.getReconcileIntervalSeconds()) {
                    continue;
                }
            }
            try {
                reconcileTenantConfig(cfg, "SCHEDULED", null);
            } catch (RuntimeException ex) {
                log.warn("Scheduled QSystem HRM reconciliation failed for tenantId={}: {}",
                        cfg.getTenantId(), ex.getMessage());
            }
        }
    }

    public HrmSyncStatusSnapshot triggerManualReconcile(AdminPrincipal actor, UUID requestedTenantId) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.TENANT_ADMIN) {
            throw new ForbiddenException("Role " + actor.role() + " is not permitted to trigger HRM sync");
        }
        ensureBootstrapConfigIfNeeded();

        UUID scopedTenantId = resolveScopedTenantId(actor, requestedTenantId);
        List<TenantHrmConfigEntity> targets;
        if (scopedTenantId != null) {
            TenantHrmConfigEntity cfg = tenantHrmConfigRepository.findByTenantId(scopedTenantId)
                    .orElseThrow(() -> new ConflictException("QSystem HRM is not configured for tenant " + scopedTenantId));
            if (!cfg.isEnabled()) {
                throw new ConflictException("QSystem HRM synchronization is disabled for tenant " + scopedTenantId);
            }
            targets = List.of(cfg);
        } else {
            targets = tenantHrmConfigRepository.findByEnabledTrueOrderByCreatedAtAsc();
            if (targets.isEmpty()) {
                throw new ConflictException("No enabled QSystem HRM integration is configured");
            }
        }

        for (TenantHrmConfigEntity cfg : targets) {
            reconcileTenantConfig(cfg, "MANUAL", actor);
        }
        return getStatus(actor, scopedTenantId);
    }

    void ensureBootstrapConfigIfNeeded() {
        if (!hrmProperties.getQsystem().isEnabled()) {
            return;
        }
        String slug = hrmProperties.getQsystem().getTenantSlug();
        String baseUrl = hrmProperties.getQsystem().getBaseUrl();
        if (!StringUtils.hasText(slug) || !StringUtils.hasText(baseUrl)) {
            return;
        }
        Optional<TenantEntity> tenantOpt = tenantRepository.findBySlug(slug.trim());
        if (tenantOpt.isEmpty()) {
            return;
        }
        TenantEntity tenant = tenantOpt.get();
        if (tenantHrmConfigRepository.findByTenantId(tenant.getId()).isPresent()) {
            return;
        }
        Instant now = Instant.now();
        int intervalSec = (int) Math.max(
                MIN_INTERVAL_SECONDS,
                Math.min(MAX_INTERVAL_SECONDS, hrmProperties.getQsystem().getReconcileFixedDelayMs() / 1000L)
        );
        try {
            tenantHrmConfigRepository.saveAndFlush(new TenantHrmConfigEntity(
                    UUID.randomUUID(),
                    tenant.getId(),
                    "QSYSTEM",
                    stripTrailingSlash(baseUrl),
                    tenant.getSlug(),
                    HrmHmacVerifier.HRM_SECRET_PATH,
                    true,
                    intervalSec,
                    now,
                    now
            ));
        } catch (RuntimeException ignored) {
            // Concurrent bootstrap insert already succeeded
        }
    }

    TenantHrmConfigEntity reconcileTenantConfig(
            TenantHrmConfigEntity config,
            String trigger,
            AdminPrincipal actor
    ) {
        AtomicBoolean flag = runningByTenant.computeIfAbsent(config.getTenantId(), k -> new AtomicBoolean(false));
        if (!flag.compareAndSet(false, true)) {
            if ("MANUAL".equals(trigger)) {
                throw new ConflictException("HRM synchronization is already in progress for tenant " + config.getTenantId());
            }
            return config;
        }
        String leaseKey = "hrm-reconcile:" + config.getTenantId();
        boolean leaseAcquired = false;
        if (schedulerLeaseService != null) {
            leaseAcquired = schedulerLeaseService.tryAcquire(leaseKey, Duration.ofMinutes(5));
            if (!leaseAcquired) {
                flag.set(false);
                if ("MANUAL".equals(trigger)) {
                    throw new ConflictException("HRM synchronization lease is currently held by another node for tenant " + config.getTenantId());
                }
                return config;
            }
        }

        String operationId = "hrm-reconcile-" + UUID.randomUUID();
        String correlationId = CorrelationIdFilter.currentCorrelationId();

        int totalHrmUsers = 0;
        int created = 0;
        int updated = 0;
        int disabled = 0;
        int enabled = 0;
        int unchanged = 0;
        int linked = 0;
        int failed = 0;
        String firstFailure = null;
        String tenantSlugForAudit = config.getTenantId().toString();

        try {
            TenantEntity tenant = tenantRepository.findById(config.getTenantId())
                    .orElseThrow(() -> new NotFoundException("Tenant not found: " + config.getTenantId()));
            tenantSlugForAudit = tenant.getSlug();
            if (tenant.getStatus() != TenantStatus.ACTIVE) {
                throw new ConflictException("Tenant " + tenant.getSlug() + " is not ACTIVE (status=" + tenant.getStatus() + ")");
            }

            String externalSlug = StringUtils.hasText(config.getExternalTenantSlug())
                    ? config.getExternalTenantSlug().trim()
                    : tenant.getSlug();
            QSystemHrmGateway.QSystemHrmTarget target = new QSystemHrmGateway.QSystemHrmTarget(
                    config.getBaseUrl(),
                    externalSlug,
                    config.getHmacSecretPath()
            );

            List<QSystemHrmGateway.QSystemEmployeeRecord> employees = qSystemHrmGateway.fetchEmployees(target);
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
                                        tenant.getSlug(),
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
                        if (notifyLinkQuietly(target, emp.userId(), effectiveCode, res.issuer(), res.subject(), externalSlug, res.sourceVersion())) {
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
                                        tenant.getSlug(),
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
                                        tenant.getSlug(),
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
                                        tenant.getSlug(),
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
                                target,
                                emp.userId(),
                                existing.getEmployeeCode(),
                                existing.getIssuer(),
                                existing.getSubject(),
                                externalSlug,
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
                    log.warn("Failed to reconcile QSystem HRM employee tenant={} userId={}: {}",
                            tenant.getSlug(), emp.userId(), ex.getMessage());
                }
            }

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
                                        tenant.getSlug(),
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
                        log.warn("Failed to disable orphaned HRM identity tenant={} employeeCode={}: {}",
                                tenant.getSlug(), rec.getEmployeeCode(), ex.getMessage());
                    }
                }
            }

            ReconcileStats stats = new ReconcileStats(
                    totalHrmUsers, created, updated, disabled, enabled, unchanged, linked, failed
            );
            String outcome = failed == 0 ? "SUCCESS" : "PARTIAL";
            TenantHrmConfigEntity updatedCfg = persistSyncOutcome(
                    config.getId(), trigger, outcome, stats, firstFailure
            );
            recordAudit(correlationId, operationId, actor, config.getTenantId(), tenantSlugForAudit, trigger, outcome, stats, firstFailure);
            return updatedCfg;
        } catch (RuntimeException ex) {
            String errMsg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            persistSyncOutcome(config.getId(), trigger, "FAILED", null, errMsg);
            recordAudit(correlationId, operationId, actor, config.getTenantId(), tenantSlugForAudit, trigger, "FAILED", null, errMsg);
            throw ex;
        } finally {
            if (leaseAcquired && schedulerLeaseService != null) {
                schedulerLeaseService.release(leaseKey);
            }
            flag.set(false);
        }
    }

    private TenantHrmConfigEntity persistSyncOutcome(
            UUID configId,
            String trigger,
            String outcome,
            ReconcileStats stats,
            String error
    ) {
        TenantHrmConfigEntity entity = tenantHrmConfigRepository.findById(configId).orElse(null);
        if (entity == null) {
            return null;
        }
        Instant now = Instant.now();
        entity.setLastSyncAt(now);
        entity.setLastSyncTrigger(trigger);
        entity.setLastSyncOutcome(outcome);
        if (stats != null) {
            entity.setLastSyncStatsJson(toJson(stats));
        }
        entity.setLastError(error);
        entity.setUpdatedAt(now);
        return tenantHrmConfigRepository.saveAndFlush(entity);
    }

    private UUID resolveScopedTenantId(AdminPrincipal actor, UUID requestedTenantId) {
        if (actor.isGlobal()) {
            return requestedTenantId;
        }
        if (requestedTenantId != null) {
            adminPrincipalResolver.assertCanAccessTenant(actor, requestedTenantId, "HRM_QSYSTEM_SYNC", null);
            return requestedTenantId;
        }
        return actor.tenantId();
    }

    private List<TenantHrmConfigEntity> resolveConfigsForScope(AdminPrincipal actor, UUID scopedTenantId) {
        if (scopedTenantId != null) {
            return tenantHrmConfigRepository.findByTenantId(scopedTenantId).map(List::of).orElse(List.of());
        }
        if (actor.isGlobal()) {
            return tenantHrmConfigRepository.findAllByOrderByCreatedAtAsc();
        }
        return List.of();
    }

    private Map<UUID, TenantEntity> loadTenantsById(List<TenantHrmConfigEntity> configs) {
        List<UUID> ids = configs.stream().map(TenantHrmConfigEntity::getTenantId).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, TenantEntity> map = new HashMap<>();
        for (TenantEntity t : tenantRepository.findAllById(ids)) {
            map.put(t.getId(), t);
        }
        return map;
    }

    private boolean isRunning(UUID tenantId) {
        AtomicBoolean flag = runningByTenant.get(tenantId);
        return flag != null && flag.get();
    }

    private TenantHrmConfigView toView(TenantHrmConfigEntity entity, TenantEntity tenant) {
        return new TenantHrmConfigView(
                entity.getId(),
                entity.getTenantId(),
                tenant != null ? tenant.getSlug() : null,
                tenant != null ? tenant.getDisplayName() : null,
                entity.getProvider(),
                entity.getBaseUrl(),
                entity.getExternalTenantSlug(),
                entity.getHmacSecretPath(),
                entity.isEnabled(),
                entity.getReconcileIntervalSeconds(),
                isRunning(entity.getTenantId()),
                entity.getLastSyncAt(),
                entity.getLastSyncTrigger(),
                entity.getLastSyncOutcome(),
                parseStats(entity.getLastSyncStatsJson()),
                entity.getLastError()
        );
    }

    private ReconcileStats parseStats(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, ReconcileStats.class);
        } catch (JsonProcessingException ignored) {
            return null;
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
            QSystemHrmGateway.QSystemHrmTarget target,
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
            qSystemHrmGateway.notifyIdentityLink(target, new QSystemHrmGateway.QSystemIdentityLinkPayload(
                    userId,
                    employeeCode,
                    issuer,
                    subject,
                    tenantSlug,
                    sourceVersion
            ));
            return true;
        } catch (RuntimeException ex) {
            log.warn("Failed to notify QSystem identity link for tenant={} userId={} subject={}: {}",
                    tenantSlug, userId, subject, ex.getMessage());
            return false;
        }
    }

    private void recordAudit(
            String correlationId,
            String operationId,
            AdminPrincipal actor,
            UUID tenantId,
            String tenantSlug,
            String trigger,
            String outcome,
            ReconcileStats stats,
            String error
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("trigger", trigger);
        details.put("tenantSlug", tenantSlug);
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
                    tenantSlug,
                    outcome,
                    toJson(details)
            ));
        } catch (RuntimeException ex) {
            log.warn("Failed to record HRM reconcile audit log: {}", ex.getMessage());
        }
    }

    private static String validateBaseUrl(String rawUrl) {
        return vn.company.sso.management.security.OutboundUrlValidator.validateBaseUrl(rawUrl);
    }

    private static String stripTrailingSlash(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private static String generateHmacSecret() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    public record UpsertTenantHrmConfigCmd(
            String baseUrl,
            String externalTenantSlug,
            Boolean enabled,
            Integer reconcileIntervalSeconds,
            Boolean rotateSecret
    ) {
    }

    public record UpsertTenantHrmConfigResult(
            TenantHrmConfigView config,
            String oneTimeHmacSecret
    ) {
    }

    public record TenantHrmConfigView(
            UUID id,
            UUID tenantId,
            String tenantSlug,
            String tenantDisplayName,
            String provider,
            String baseUrl,
            String externalTenantSlug,
            String hmacSecretPath,
            boolean enabled,
            int reconcileIntervalSeconds,
            boolean running,
            Instant lastSyncAt,
            String lastSyncTrigger,
            String lastSyncOutcome,
            ReconcileStats lastStats,
            String lastError
    ) {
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
            String lastError,
            List<TenantHrmConfigView> configs
    ) {
    }
}
