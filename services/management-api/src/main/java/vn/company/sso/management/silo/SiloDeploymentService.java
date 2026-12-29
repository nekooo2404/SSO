package vn.company.sso.management.silo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vn.company.sso.management.app.AppStatus;
import vn.company.sso.management.app.ApplicationEntity;
import vn.company.sso.management.app.ApplicationRepository;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.entitlement.EntitlementDtos.SiloEntitlementSnapshotResponse;
import vn.company.sso.management.entitlement.TenantEntitlementService;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.identity.QSystemHrmGateway;
import vn.company.sso.management.identity.QSystemHrmReconciliationService;
import vn.company.sso.management.identity.TenantHrmConfigEntity;
import vn.company.sso.management.identity.TenantHrmConfigRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Silo Control Plane: manages per-enterprise Dedicated QSystem Silo deployments,
 * generates reproducible provisioning blueprints, runs live health probes, and pushes
 * real-time entitlement/commercial updates directly to each enterprise's Silo API.
 */
@Service
public class SiloDeploymentService {

    private static final Logger log = LoggerFactory.getLogger(SiloDeploymentService.class);
    private static final String DEFAULT_PRODUCT = "qsystem";

    private final SiloDeploymentRepository siloRepository;
    private final TenantRepository tenantRepository;
    private final ApplicationRepository applicationRepository;
    private final TenantHrmConfigRepository hrmConfigRepository;
    private final QSystemHrmReconciliationService hrmReconciliationService;
    private final QSystemHrmGateway qSystemHrmGateway;
    private final TenantEntitlementService entitlementService;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public SiloDeploymentService(
            SiloDeploymentRepository siloRepository,
            TenantRepository tenantRepository,
            ApplicationRepository applicationRepository,
            TenantHrmConfigRepository hrmConfigRepository,
            QSystemHrmReconciliationService hrmReconciliationService,
            QSystemHrmGateway qSystemHrmGateway,
            TenantEntitlementService entitlementService,
            AdminPrincipalResolver adminPrincipalResolver,
            AuditService auditService,
            ObjectMapper objectMapper
    ) {
        this.siloRepository = Objects.requireNonNull(siloRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.applicationRepository = Objects.requireNonNull(applicationRepository);
        this.hrmConfigRepository = Objects.requireNonNull(hrmConfigRepository);
        this.hrmReconciliationService = Objects.requireNonNull(hrmReconciliationService);
        this.qSystemHrmGateway = Objects.requireNonNull(qSystemHrmGateway);
        this.entitlementService = Objects.requireNonNull(entitlementService);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    public List<SiloDeploymentView> listSilos(AdminPrincipal viewer) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        List<SiloDeploymentEntity> entities;
        if (viewer.isGlobal()) {
            entities = siloRepository.findAllByOrderByCreatedAtAsc();
        } else if (viewer.tenantId() != null) {
            entities = siloRepository.findByTenantId(viewer.tenantId()).map(List::of).orElse(List.of());
        } else {
            entities = List.of();
        }
        return entities.stream().map(this::toView).toList();
    }

    public Optional<SiloDeploymentView> getTenantSilo(AdminPrincipal viewer, UUID tenantId) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        if (!viewer.isGlobal()) {
            adminPrincipalResolver.assertCanAccessTenant(viewer, tenantId, "SILO_VIEW", null);
        }
        return siloRepository.findByTenantId(tenantId).map(this::toView);
    }

    /**
     * Bootstraps or updates a dedicated Silo deployment blueprint:
     * 1) Upserts per-tenant HRM config + Vault HMAC secret (with optional rotation)
     * 2) Links the tenant's active QSystem OIDC app if present
     * 3) Persists silo_deployments record
     * 4) Returns ready-to-run provision-silo.sh command & one-time HMAC secret handoff
     */
    public SiloBootstrapResult bootstrapSilo(AdminPrincipal actor, UUID tenantId, BootstrapSiloCmd cmd) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(cmd, "cmd must not be null");

        if (actor.role() != AdminRole.GLOBAL_ADMIN) {
            throw new ForbiddenException("Only GLOBAL_ADMIN can bootstrap or reconfigure enterprise Silos");
        }

        TenantEntity tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
        if (tenant.getStatus() == TenantStatus.DELETED) {
            throw new ConflictException("Cannot bootstrap Silo for DELETED tenant " + tenant.getSlug());
        }

        String slug = tenant.getSlug();
        String productCode = StringUtils.hasText(cmd.productCode())
                ? cmd.productCode().trim().toLowerCase(Locale.ROOT)
                : DEFAULT_PRODUCT;
        String publicDomain = StringUtils.hasText(cmd.publicDomain())
                ? normalizeDomain(cmd.publicDomain())
                : slug + ".qsystem.vn";
        String apiBaseUrl = StringUtils.hasText(cmd.apiBaseUrl())
                ? vn.company.sso.management.security.OutboundUrlValidator.validateBaseUrl(cmd.apiBaseUrl())
                : "http://qsystem-" + slug + "-api:3001";

        // Resolve existing active QSystem OIDC app for this tenant if any
        Optional<ApplicationEntity> qsystemApp = applicationRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .filter(a -> a.getStatus() != AppStatus.DELETED)
                .filter(a -> a.getClientId().toLowerCase(Locale.ROOT).contains("qsystem"))
                .findFirst();
        String oidcClientId = qsystemApp.map(ApplicationEntity::getClientId).orElse(slug + "-qsystem-prod");
        UUID oidcAppId = qsystemApp.map(ApplicationEntity::getId).orElse(null);

        // Upsert Tenant HRM config + per-tenant Vault HMAC key
        QSystemHrmReconciliationService.UpsertTenantHrmConfigResult hrmResult =
                hrmReconciliationService.upsertTenantConfig(
                        actor,
                        tenantId,
                        new QSystemHrmReconciliationService.UpsertTenantHrmConfigCmd(
                                apiBaseUrl,
                                slug,
                                true,
                                cmd.reconcileIntervalSeconds() != null ? cmd.reconcileIntervalSeconds() : 300,
                                Boolean.TRUE.equals(cmd.rotateHmacSecret())
                        )
                );

        Instant now = Instant.now();
        SiloDeploymentEntity entity = siloRepository.findByTenantId(tenantId).orElse(null);
        if (entity == null) {
            entity = new SiloDeploymentEntity(
                    UUID.randomUUID(),
                    tenantId,
                    slug,
                    productCode,
                    publicDomain,
                    apiBaseUrl,
                    oidcClientId,
                    oidcAppId,
                    "PROVISIONING",
                    now,
                    now
            );
        } else {
            entity.setTenantSlug(slug);
            entity.setProductCode(productCode);
            entity.setPublicDomain(publicDomain);
            entity.setApiBaseUrl(apiBaseUrl);
            entity.setOidcClientId(oidcClientId);
            entity.setOidcAppId(oidcAppId);
            if ("DECOMMISSIONED".equals(entity.getStatus())) {
                entity.setStatus("PROVISIONING");
            }
            entity.setUpdatedAt(now);
        }
        entity = siloRepository.saveAndFlush(entity);

        // Immediately run a best-effort health probe so existing live Silos transition straight to ACTIVE
        QSystemHrmGateway.SiloHealthProbeResult probe = qSystemHrmGateway.probeSiloHealth(apiBaseUrl);
        entity.setLastProbeAt(Instant.now());
        entity.setLastProbeLatencyMs(probe.latencyMs());
        entity.setLastProbeSummary(probe.summary());
        if (probe.healthy()) {
            entity.setHealthStatus("HEALTHY");
            entity.setStatus("ACTIVE");
        } else {
            entity.setHealthStatus("UNREACHABLE");
        }
        entity.setUpdatedAt(Instant.now());
        entity = siloRepository.saveAndFlush(entity);

        String adminEmail = StringUtils.hasText(cmd.adminEmail())
                ? cmd.adminEmail().trim()
                : "director@" + publicDomain;
        String adminName = StringUtils.hasText(cmd.adminName())
                ? cmd.adminName().trim()
                : "Giám đốc " + tenant.getDisplayName();

        String command = buildProvisionCommand(
                slug,
                publicDomain,
                oidcAppId != null ? oidcAppId.toString() : "<SSO_APP_ID>",
                hrmResult.oneTimeHmacSecret() != null ? "<ONE_TIME_HMAC_SECRET>" : "<EXISTING_VAULT_HMAC_SECRET>",
                adminEmail,
                adminName
        );

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                "silo-boot-" + UUID.randomUUID(),
                actor.issuer(),
                actor.subject(),
                tenantId,
                "SILO_BOOTSTRAP",
                "SILO_DEPLOYMENT",
                entity.getId().toString(),
                entity.getHealthStatus(),
                toJson(Map.of(
                        "tenantSlug", slug,
                        "publicDomain", publicDomain,
                        "apiBaseUrl", apiBaseUrl,
                        "status", entity.getStatus(),
                        "healthStatus", entity.getHealthStatus()
                ))
        ));

        return new SiloBootstrapResult(
                toView(entity),
                command,
                hrmResult.oneTimeHmacSecret(),
                hrmResult.config().hmacSecretPath()
        );
    }

    /**
     * Rotates the per-tenant Silo/HRM HMAC signing secret independently from Silo configuration saves.
     */
    public SiloBootstrapResult rotateSiloSecret(AdminPrincipal actor, UUID tenantId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (actor.role() != AdminRole.GLOBAL_ADMIN) {
            throw new ForbiddenException("Only GLOBAL_ADMIN can rotate enterprise Silo HMAC secrets");
        }
        TenantEntity tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
        SiloDeploymentEntity entity = resolveOrSeedFromHrmConfig(tenantId);
        QSystemHrmReconciliationService.UpsertTenantHrmConfigResult rotated =
                hrmReconciliationService.rotateTenantSecret(actor, tenantId);

        String command = buildProvisionCommand(
                entity.getTenantSlug(),
                entity.getPublicDomain(),
                entity.getOidcAppId() != null ? entity.getOidcAppId().toString() : "<SSO_APP_ID>",
                "<ONE_TIME_HMAC_SECRET>",
                "director@" + entity.getPublicDomain(),
                "Giám đốc " + tenant.getDisplayName()
        );

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                "silo-rot-" + UUID.randomUUID(),
                actor.issuer(),
                actor.subject(),
                tenantId,
                "SILO_HMAC_ROTATE",
                "SILO_DEPLOYMENT",
                entity.getId().toString(),
                "SUCCESS",
                toJson(Map.of(
                        "tenantSlug", entity.getTenantSlug(),
                        "hmacSecretPath", rotated.config().hmacSecretPath()
                ))
        ));

        return new SiloBootstrapResult(
                toView(entity),
                command,
                rotated.oneTimeHmacSecret(),
                rotated.config().hmacSecretPath()
        );
    }

    public SiloDeploymentView probeSilo(AdminPrincipal actor, UUID tenantId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.TENANT_ADMIN) {
            throw new ForbiddenException("Role " + actor.role() + " is not permitted to probe Silo health");
        }
        if (!actor.isGlobal()) {
            adminPrincipalResolver.assertCanAccessTenant(actor, tenantId, "SILO_PROBE", null);
        }

        SiloDeploymentEntity entity = resolveOrSeedFromHrmConfig(tenantId);
        QSystemHrmGateway.SiloHealthProbeResult probe = qSystemHrmGateway.probeSiloHealth(entity.getApiBaseUrl());
        Instant now = Instant.now();
        entity.setLastProbeAt(now);
        entity.setLastProbeLatencyMs(probe.latencyMs());
        entity.setLastProbeSummary(probe.summary());
        if (probe.healthy()) {
            entity.setHealthStatus("HEALTHY");
            entity.setStatus("ACTIVE");
        } else {
            entity.setHealthStatus("UNREACHABLE");
        }
        entity.setUpdatedAt(now);
        entity = siloRepository.saveAndFlush(entity);

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor.issuer(),
                actor.subject(),
                tenantId,
                "SILO_HEALTH_PROBE",
                "SILO_DEPLOYMENT",
                entity.getId().toString(),
                entity.getHealthStatus(),
                toJson(Map.of(
                        "tenantSlug", entity.getTenantSlug(),
                        "latencyMs", probe.latencyMs(),
                        "summary", probe.summary() != null ? probe.summary() : ""
                ))
        ));
        return toView(entity);
    }

    /**
     * Pushes the live entitlement & commercial snapshot directly to the enterprise's Silo API
     * so newly approved permissions, module changes, or READ_ONLY cutovers take effect immediately.
     */
    public SiloPushResult pushEntitlementsNow(AdminPrincipal actor, UUID tenantId, String productCode) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.TENANT_ADMIN) {
            throw new ForbiddenException("Role " + actor.role() + " is not permitted to push entitlements");
        }
        if (!actor.isGlobal()) {
            adminPrincipalResolver.assertCanAccessTenant(actor, tenantId, "SILO_PUSH_ENTITLEMENTS", null);
        }
        return pushEntitlementsInternal(tenantId, productCode, actor);
    }

    /**
     * Best-effort real-time push triggered automatically after Governance mutations
     * (Commercial profile update, Entitlement toggle, or Access Request approval).
     */
    public boolean pushEntitlementsQuietly(UUID tenantId, String productCode, AdminPrincipal actor) {
        try {
            SiloPushResult res = pushEntitlementsInternal(tenantId, productCode, actor);
            return res.pushed();
        } catch (RuntimeException ex) {
            log.warn("Real-time entitlement push skipped/failed for tenantId={}: {}", tenantId, ex.getMessage());
            return false;
        }
    }

    private SiloPushResult pushEntitlementsInternal(UUID tenantId, String productCode, AdminPrincipal actor) {
        TenantEntity tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
        Optional<TenantHrmConfigEntity> hrmCfgOpt = hrmConfigRepository.findByTenantId(tenantId);
        Optional<SiloDeploymentEntity> siloOpt = siloRepository.findByTenantId(tenantId);

        String baseUrl = hrmCfgOpt.map(TenantHrmConfigEntity::getBaseUrl)
                .filter(StringUtils::hasText)
                .orElseGet(() -> siloOpt.map(SiloDeploymentEntity::getApiBaseUrl).orElse(null));
        if (!StringUtils.hasText(baseUrl)) {
            return new SiloPushResult(false, tenant.getSlug(), null, "No Silo API baseUrl configured");
        }

        String hmacPath = hrmCfgOpt.map(TenantHrmConfigEntity::getHmacSecretPath).orElse(null);
        String effectiveProduct = StringUtils.hasText(productCode)
                ? productCode.trim().toLowerCase(Locale.ROOT)
                : DEFAULT_PRODUCT;
        SiloEntitlementSnapshotResponse snapshot =
                entitlementService.getSiloEntitlementSnapshot(tenant.getSlug(), effectiveProduct);

        QSystemHrmGateway.QSystemHrmTarget target = new QSystemHrmGateway.QSystemHrmTarget(
                baseUrl,
                tenant.getSlug(),
                hmacPath
        );

        Instant now = Instant.now();
        boolean pushed;
        String detail;
        try {
            pushed = qSystemHrmGateway.pushEntitlementSnapshot(target, effectiveProduct, snapshot);
            detail = pushed ? "Snapshot pushed to " + baseUrl : "Gateway did not accept push";
        } catch (RuntimeException ex) {
            pushed = false;
            detail = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        }

        if (siloOpt.isPresent()) {
            SiloDeploymentEntity silo = siloOpt.get();
            silo.setLastPushAt(now);
            silo.setLastPushStatus(pushed ? "PUSHED" : "FAILED");
            if (pushed) {
                silo.setHealthStatus("HEALTHY");
                silo.setStatus("ACTIVE");
            }
            silo.setUpdatedAt(now);
            siloRepository.saveAndFlush(silo);
        }

        if (actor != null) {
            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    null,
                    actor.issuer(),
                    actor.subject(),
                    tenantId,
                    "SILO_ENTITLEMENTS_PUSH",
                    "SILO_DEPLOYMENT",
                    tenant.getSlug(),
                    pushed ? "SUCCESS" : "FAILED",
                    toJson(Map.of(
                            "tenantSlug", tenant.getSlug(),
                            "productCode", effectiveProduct,
                            "detail", detail
                    ))
            ));
        }
        return new SiloPushResult(pushed, tenant.getSlug(), now, detail);
    }

    private SiloDeploymentEntity resolveOrSeedFromHrmConfig(UUID tenantId) {
        Optional<SiloDeploymentEntity> existing = siloRepository.findByTenantId(tenantId);
        if (existing.isPresent()) {
            return existing.get();
        }
        TenantEntity tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
        TenantHrmConfigEntity hrmCfg = hrmConfigRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new ConflictException(
                        "Silo is not configured yet for tenant " + tenant.getSlug() + "; bootstrap Silo or HRM config first"
                ));
        Instant now = Instant.now();
        SiloDeploymentEntity seeded = new SiloDeploymentEntity(
                UUID.randomUUID(),
                tenantId,
                tenant.getSlug(),
                DEFAULT_PRODUCT,
                tenant.getSlug() + ".qsystem.vn",
                hrmCfg.getBaseUrl(),
                tenant.getSlug() + "-qsystem-prod",
                null,
                "ACTIVE",
                now,
                now
        );
        return siloRepository.saveAndFlush(seeded);
    }

    private SiloDeploymentView toView(SiloDeploymentEntity e) {
        return new SiloDeploymentView(
                e.getId(),
                e.getTenantId(),
                e.getTenantSlug(),
                e.getProductCode(),
                e.getPublicDomain(),
                e.getApiBaseUrl(),
                e.getOidcClientId(),
                e.getOidcAppId(),
                e.getStatus(),
                e.getHealthStatus(),
                e.getLastProbeAt(),
                e.getLastProbeLatencyMs(),
                e.getLastProbeSummary(),
                e.getLastPushAt(),
                e.getLastPushStatus(),
                e.getUpdatedAt()
        );
    }

    private static String buildProvisionCommand(
            String slug,
            String domain,
            String appId,
            String hmacPlaceholder,
            String adminEmail,
            String adminName
    ) {
        return "./infra/silo/provision-silo.sh " + shellQuote(slug) + " " + shellQuote(domain)
                + " --sso-app-id " + shellQuote(appId)
                + " --client-secret '<OIDC_CLIENT_SECRET>'"
                + " --hmac-secret " + shellQuote(hmacPlaceholder)
                + " --admin-email " + shellQuote(adminEmail)
                + " --admin-name " + shellQuote(adminName)
                + " --register-caddy";
    }

    static String shellQuote(String value) {
        String safe = value == null ? "" : value.replace("\r", "").replace("\n", "");
        return "'" + safe.replace("'", "'\\''") + "'";
    }

    private static String normalizeDomain(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("https://")) {
            s = s.substring("https://".length());
        } else if (s.startsWith("http://")) {
            s = s.substring("http://".length());
        }
        int slash = s.indexOf('/');
        if (slash > 0) {
            s = s.substring(0, slash);
        }
        if (!s.matches("^[a-z0-9.-]+\\.[a-z]{2,}$")) {
            throw new IllegalArgumentException("Invalid publicDomain: " + raw);
        }
        return s;
    }

    private static String stripTrailingSlash(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }

    public record BootstrapSiloCmd(
            String productCode,
            String publicDomain,
            String apiBaseUrl,
            Integer reconcileIntervalSeconds,
            Boolean rotateHmacSecret,
            String adminEmail,
            String adminName
    ) {
    }

    public record SiloDeploymentView(
            UUID id,
            UUID tenantId,
            String tenantSlug,
            String productCode,
            String publicDomain,
            String apiBaseUrl,
            String oidcClientId,
            UUID oidcAppId,
            String status,
            String healthStatus,
            Instant lastProbeAt,
            Integer lastProbeLatencyMs,
            String lastProbeSummary,
            Instant lastPushAt,
            String lastPushStatus,
            Instant updatedAt
    ) {
    }

    public record SiloBootstrapResult(
            SiloDeploymentView deployment,
            String provisionCommand,
            String oneTimeHmacSecret,
            String hmacSecretPath
    ) {
    }

    public record SiloPushResult(
            boolean pushed,
            String tenantSlug,
            Instant pushedAt,
            String detail
    ) {
    }
}
