package vn.company.sso.management.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.governance.ActionType;
import vn.company.sso.management.governance.ApprovalRequestEntity;
import vn.company.sso.management.governance.ApprovalRequestRepository;
import vn.company.sso.management.governance.ApprovalService;
import vn.company.sso.management.governance.ApprovalStatus;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.security.StepUpMfaGuard;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class AppRegistryService {

    private static final Pattern APP_CODE_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{1,62}$");
    private static final Pattern ENV_PATTERN = Pattern.compile("^[A-Z0-9_-]{2,16}$");
    private static final Pattern CLIENT_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{1,126}$");

    private final ApplicationRepository applicationRepository;
    private final AppIpConfigRepository appIpConfigRepository;
    private final TenantRepository tenantRepository;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final ApprovalService approvalService;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final StepUpMfaGuard stepUpMfaGuard;
    private final CidrValidator cidrValidator;
    private final AppClientProvisioningHelper provisioningHelper;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final SecretStore secretStore;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;

    public AppRegistryService(
            ApplicationRepository applicationRepository,
            AppIpConfigRepository appIpConfigRepository,
            TenantRepository tenantRepository,
            ApprovalRequestRepository approvalRequestRepository,
            ApprovalService approvalService,
            AdminPrincipalResolver adminPrincipalResolver,
            StepUpMfaGuard stepUpMfaGuard,
            CidrValidator cidrValidator,
            AppClientProvisioningHelper provisioningHelper,
            KeycloakAdminGateway keycloakAdminGateway,
            SecretStore secretStore,
            OutboxService outboxService,
            AuditService auditService,
            PlatformTransactionManager transactionManager
    ) {
        this.applicationRepository = Objects.requireNonNull(applicationRepository);
        this.appIpConfigRepository = Objects.requireNonNull(appIpConfigRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.approvalRequestRepository = Objects.requireNonNull(approvalRequestRepository);
        this.approvalService = Objects.requireNonNull(approvalService);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.stepUpMfaGuard = Objects.requireNonNull(stepUpMfaGuard);
        this.cidrValidator = Objects.requireNonNull(cidrValidator);
        this.provisioningHelper = Objects.requireNonNull(provisioningHelper);
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.secretStore = Objects.requireNonNull(secretStore);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.auditService = Objects.requireNonNull(auditService);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    @Transactional(readOnly = true)
    public List<AppWithIpConfigs> listApps(AdminPrincipal viewer, UUID requestedTenantId) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        List<ApplicationEntity> apps;
        if (viewer.isGlobal()) {
            apps = (requestedTenantId != null)
                    ? applicationRepository.findByTenantIdOrderByCreatedAtDesc(requestedTenantId)
                    : applicationRepository.findAllByOrderByCreatedAtDesc();
        } else {
            if (requestedTenantId != null) {
                adminPrincipalResolver.assertCanAccessTenant(viewer, requestedTenantId, "APP_LIST", null);
            }
            if (viewer.tenantId() == null) {
                return List.of();
            }
            apps = applicationRepository.findByTenantIdOrderByCreatedAtDesc(viewer.tenantId());
        }

        if (apps.isEmpty()) {
            return List.of();
        }

        List<UUID> appIds = apps.stream().map(ApplicationEntity::getId).toList();
        List<AppIpConfigEntity> allConfigs =
                appIpConfigRepository.findByApplicationIdInOrderByConfigVersionDesc(appIds);
        Map<UUID, List<AppIpConfigEntity>> configsByApp = new LinkedHashMap<>();
        for (AppIpConfigEntity cfg : allConfigs) {
            configsByApp.computeIfAbsent(cfg.getApplicationId(), ignored -> new ArrayList<>()).add(cfg);
        }

        return apps.stream()
                .map(app -> toAppWithIpConfigs(app, configsByApp.getOrDefault(app.getId(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public AppWithIpConfigs loadWithIpConfigs(ApplicationEntity app) {
        List<AppIpConfigEntity> configs =
                appIpConfigRepository.findByApplicationIdOrderByConfigVersionDesc(app.getId());
        return toAppWithIpConfigs(app, configs);
    }

    public AppApprovalSubmission requestRegisterApp(AdminPrincipal requester, RegisterAppCmd cmd) {
        Objects.requireNonNull(requester, "requester must not be null");
        Objects.requireNonNull(cmd, "cmd must not be null");

        // 1. Role & tenant scope FIRST
        requireAdminMutatorRole(requester, cmd.tenantId(), "APP_REGISTER", cmd.operationId());
        UUID targetTenantId = resolveTargetTenantId(requester, cmd.tenantId());
        adminPrincipalResolver.assertCanAccessTenant(requester, targetTenantId, "APP_REGISTER", cmd.operationId());

        // 2. Validate app metadata, FQDN, exact HTTPS URIs, CIDRs, and port -> 400
        String appCode = requireTrimmed(cmd.appCode(), "appCode");
        if (!APP_CODE_PATTERN.matcher(appCode).matches()) {
            throw new IllegalArgumentException("Invalid appCode format: " + appCode);
        }
        String environment = requireTrimmed(cmd.environment(), "environment").toUpperCase(Locale.ROOT);
        if (!ENV_PATTERN.matcher(environment).matches()) {
            throw new IllegalArgumentException("Invalid environment format: " + environment);
        }
        String displayName = requireTrimmed(cmd.displayName(), "displayName");
        String ownerEmail = requireTrimmed(cmd.ownerEmail(), "ownerEmail");
        String fqdn = requireTrimmed(cmd.fqdn(), "fqdn").toLowerCase(Locale.ROOT);
        cidrValidator.validateFqdn(fqdn);
        cidrValidator.validateRedirectUris(cmd.redirectUris());
        cidrValidator.validateOptionalHttpsUri(cmd.logoutUri(), "logoutUri");
        cidrValidator.validateOptionalHttpsUri(cmd.backchannelLogoutUri(), "backchannelLogoutUri");
        cidrValidator.validateCidrs(cmd.serviceCidrs());
        cidrValidator.validateOptionalCidrs(cmd.egressCidrs());
        cidrValidator.validatePort(cmd.port());

        // 3. Load active tenant & validate uniqueness -> 409
        TenantEntity tenant = tenantRepository.findById(targetTenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + targetTenantId));
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new ConflictException(
                    "Tenant " + tenant.getSlug() + " is not ACTIVE (status=" + tenant.getStatus() + ")"
            );
        }

        String clientId = StringUtils.hasText(cmd.clientId())
                ? cmd.clientId().trim()
                : tenant.getSlug() + "-" + appCode.toLowerCase(Locale.ROOT) + "-" + environment.toLowerCase(Locale.ROOT);
        if (!CLIENT_ID_PATTERN.matcher(clientId).matches()) {
            throw new IllegalArgumentException("Invalid clientId format: " + clientId);
        }
        if (applicationRepository.existsByClientId(clientId)) {
            throw new ConflictException("Application clientId already exists: " + clientId);
        }
        if (applicationRepository.existsByTenantIdAndAppCodeAndEnvironment(tenant.getId(), appCode, environment)) {
            throw new ConflictException(
                    "Application already exists for (tenantId=" + tenant.getId()
                            + ", appCode=" + appCode + ", environment=" + environment + ")"
            );
        }

        String effectiveOpId = StringUtils.hasText(cmd.operationId())
                ? cmd.operationId().trim()
                : UUID.randomUUID().toString();
        if (approvalRequestRepository.findByOperationId(effectiveOpId).isPresent()) {
            throw new ConflictException("Operation ID already exists: " + effectiveOpId);
        }

        // 4. Require fresh step-up MFA before creating DRAFT
        stepUpMfaGuard.requireFreshMfa(requester);

        List<String> normalizedRedirects = cmd.redirectUris().stream().map(String::trim).toList();
        List<String> normalizedServiceCidrs = cmd.serviceCidrs().stream().map(String::trim).toList();
        List<String> normalizedEgressCidrs = (cmd.egressCidrs() != null && !cmd.egressCidrs().isEmpty())
                ? cmd.egressCidrs().stream().map(String::trim).toList()
                : null;
        String logoutUri = StringUtils.hasText(cmd.logoutUri()) ? cmd.logoutUri().trim() : null;
        String backchannelLogoutUri = StringUtils.hasText(cmd.backchannelLogoutUri())
                ? cmd.backchannelLogoutUri().trim()
                : null;
        String healthPath = StringUtils.hasText(cmd.healthPath()) ? cmd.healthPath().trim() : null;

        UUID appId = UUID.randomUUID();
        ApplicationEntity draftApp = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            ApplicationEntity entity = new ApplicationEntity(
                    appId,
                    tenant.getId(),
                    appCode,
                    environment,
                    clientId,
                    displayName,
                    ownerEmail,
                    fqdn,
                    provisioningHelper.toJson(normalizedRedirects),
                    logoutUri,
                    backchannelLogoutUri,
                    cmd.probeExemptNa(),
                    false,
                    AppStatus.DRAFT,
                    null,
                    now,
                    now
            );
            entity = applicationRepository.saveAndFlush(entity);

            AppIpConfigEntity initialConfig = new AppIpConfigEntity(
                    UUID.randomUUID(),
                    appId,
                    1,
                    IpConfigStatus.STAGED,
                    provisioningHelper.toJson(normalizedServiceCidrs),
                    normalizedEgressCidrs != null ? provisioningHelper.toJson(normalizedEgressCidrs) : null,
                    cmd.port(),
                    healthPath,
                    cmd.sharedVipApproved(),
                    cmd.probeExemptNa() ? ProbeStatus.EXEMPT_NA : ProbeStatus.PENDING,
                    0,
                    null,
                    now,
                    now
            );
            appIpConfigRepository.saveAndFlush(initialConfig);
            return entity;
        }));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("applicationId", appId.toString());
        payload.put("tenantId", tenant.getId().toString());
        payload.put("appCode", appCode);
        payload.put("environment", environment);
        payload.put("clientId", clientId);
        payload.put("fqdn", fqdn);
        payload.put("probeExemptNa", cmd.probeExemptNa());

        ApprovalRequestEntity approval;
        try {
            approval = approvalService.submitRequest(
                    requester,
                    ActionType.APP_REGISTER,
                    tenant.getId(),
                    appId.toString(),
                    provisioningHelper.toJson(payload),
                    effectiveOpId
            );
        } catch (RuntimeException ex) {
            if (approvalRequestRepository.findByOperationId(effectiveOpId).isEmpty()) {
                transactionTemplate.executeWithoutResult(status -> {
                    appIpConfigRepository.deleteByApplicationId(appId);
                    applicationRepository.deleteById(appId);
                });
            }
            throw ex;
        }

        ApplicationEntity reloaded = applicationRepository.findById(appId).orElse(draftApp);
        return new AppApprovalSubmission(reloaded, approval);
    }

    public ApplicationEntity finalizeRegistration(AdminPrincipal actor, UUID appId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(appId, "appId must not be null");

        // 1. Role & tenant scope FIRST
        requireAdminMutatorRole(actor, null, "APP_FINALIZE_REGISTRATION", null);
        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(actor, app.getTenantId(), "APP_FINALIZE_REGISTRATION", null);

        // 2. Verify PENDING_NETWORK & latest IP config probeStatus == PASSED
        if (app.getStatus() != AppStatus.PENDING_NETWORK) {
            throw new ConflictException(
                    "Application " + app.getClientId()
                            + " must be in PENDING_NETWORK status to finalize registration (status=" + app.getStatus() + ")"
            );
        }
        AppIpConfigEntity latestConfig = appIpConfigRepository
                .findTopByApplicationIdOrderByConfigVersionDesc(app.getId())
                .orElseThrow(() -> new ConflictException("IP config missing for application: " + app.getId()));

        if (latestConfig.getProbeStatus() != ProbeStatus.PASSED
                && latestConfig.getProbeStatus() != ProbeStatus.EXEMPT_NA) {
            throw new ConflictException(
                    "Network probe has not PASSED for application " + app.getClientId()
                            + " (probeStatus=" + latestConfig.getProbeStatus() + ")"
            );
        }

        TenantEntity tenant = tenantRepository.findById(app.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + app.getTenantId()));

        // 3. Provision disabled client in Keycloak + secret in Vault outside DB transaction
        String vaultPath = provisioningHelper.provisionDisabledClient(app, tenant);

        // 4. Atomically update DB state
        ApplicationEntity registered = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            ApplicationEntity managedApp = loadAppOrThrow(appId);
            if (managedApp.getStatus() != AppStatus.PENDING_NETWORK) {
                throw new ConflictException(
                        "Application " + managedApp.getClientId()
                                + " is no longer in PENDING_NETWORK status (status=" + managedApp.getStatus() + ")"
                );
            }
            AppIpConfigEntity managedCfg = appIpConfigRepository.findById(latestConfig.getId())
                    .orElseThrow(() -> new NotFoundException("IP config not found: " + latestConfig.getId()));
            if (managedCfg.getProbeStatus() != ProbeStatus.PASSED
                    && managedCfg.getProbeStatus() != ProbeStatus.EXEMPT_NA) {
                throw new ConflictException(
                        "Network probe is no longer ready (probeStatus=" + managedCfg.getProbeStatus() + ")"
                );
            }
            managedApp.setVaultSecretPath(vaultPath);
            managedApp.setStatus(AppStatus.REGISTERED);
            managedApp.setUpdatedAt(now);
            managedApp = applicationRepository.saveAndFlush(managedApp);

            managedCfg.setStatus(IpConfigStatus.ACTIVE);
            managedCfg.setUpdatedAt(now);
            appIpConfigRepository.saveAndFlush(managedCfg);
            return managedApp;
        }));

        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor,
                registered.getTenantId(),
                "APP_FINALIZE_REGISTRATION",
                registered.getId().toString(),
                "REGISTERED",
                Map.of(
                        "clientId", registered.getClientId(),
                        "vaultSecretPath", vaultPath,
                        "status", AppStatus.REGISTERED.name()
                )
        );
        return registered;
    }

    public ApplicationEntity promotePilot(AdminPrincipal actor, UUID appId, Long expectedVersion) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(appId, "appId must not be null");

        // 1. Role & tenant scope FIRST
        requireAdminMutatorRole(actor, null, "APP_PROMOTE_PILOT", null);
        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(actor, app.getTenantId(), "APP_PROMOTE_PILOT", null);

        // 2. Fresh step-up MFA
        stepUpMfaGuard.requireStepUp(actor, vn.company.sso.management.security.StepUpOperation.SENSITIVE_ADMIN_MUTATION);

        // 3. Status & optimistic lock version
        if (app.getStatus() != AppStatus.REGISTERED) {
            throw new ConflictException(
                    "Application " + app.getClientId()
                            + " must be REGISTERED to promote to PILOT (status=" + app.getStatus() + ")"
            );
        }
        assertVersionMatches(app, expectedVersion);

        TenantEntity tenant = tenantRepository.findById(app.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + app.getTenantId()));

        // 4. Enable client in Keycloak outside DB transaction
        keycloakAdminGateway.setClientEnabled(tenant.getSlug(), app.getClientId(), true);

        ApplicationEntity pilot = Objects.requireNonNull(transactionTemplate.execute(status -> {
            ApplicationEntity managed = loadAppOrThrow(appId);
            if (managed.getStatus() != AppStatus.REGISTERED) {
                throw new ConflictException("Application is no longer REGISTERED (status=" + managed.getStatus() + ")");
            }
            assertVersionMatches(managed, expectedVersion);
            managed.setStatus(AppStatus.PILOT);
            managed.setUpdatedAt(Instant.now());
            return applicationRepository.saveAndFlush(managed);
        }));

        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor,
                pilot.getTenantId(),
                "APP_PROMOTE_PILOT",
                pilot.getId().toString(),
                "PILOT",
                Map.of("clientId", pilot.getClientId(), "status", AppStatus.PILOT.name(), "version", pilot.getVersion())
        );
        return pilot;
    }

    public ApplicationEntity activate(AdminPrincipal actor, UUID appId, Long expectedVersion) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(appId, "appId must not be null");

        // 1. Role & tenant scope FIRST
        requireAdminMutatorRole(actor, null, "APP_ACTIVATE", null);
        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(actor, app.getTenantId(), "APP_ACTIVATE", null);

        // 2. Fresh step-up MFA
        stepUpMfaGuard.requireStepUp(actor, vn.company.sso.management.security.StepUpOperation.SENSITIVE_ADMIN_MUTATION);

        // 3. Status & optimistic lock version
        if (app.getStatus() != AppStatus.PILOT) {
            throw new ConflictException(
                    "Application " + app.getClientId()
                            + " must be PILOT to activate (status=" + app.getStatus() + ")"
            );
        }
        assertVersionMatches(app, expectedVersion);

        ApplicationEntity active = Objects.requireNonNull(transactionTemplate.execute(status -> {
            ApplicationEntity managed = loadAppOrThrow(appId);
            if (managed.getStatus() != AppStatus.PILOT) {
                throw new ConflictException("Application is no longer PILOT (status=" + managed.getStatus() + ")");
            }
            assertVersionMatches(managed, expectedVersion);
            managed.setStatus(AppStatus.ACTIVE);
            managed.setUpdatedAt(Instant.now());
            return applicationRepository.saveAndFlush(managed);
        }));

        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor,
                active.getTenantId(),
                "APP_ACTIVATE",
                active.getId().toString(),
                "ACTIVE",
                Map.of("clientId", active.getClientId(), "status", AppStatus.ACTIVE.name(), "version", active.getVersion())
        );
        return active;
    }

    public SecretHandoffResult secretHandoff(AdminPrincipal actor, UUID appId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(appId, "appId must not be null");

        // 1. Role & tenant scope FIRST
        requireAdminMutatorRole(actor, null, "APP_SECRET_HANDOFF", null);
        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(actor, app.getTenantId(), "APP_SECRET_HANDOFF", null);

        // 2. Fresh step-up MFA (stricter secret-handoff window + LoA 2)
        stepUpMfaGuard.requireStepUp(actor, vn.company.sso.management.security.StepUpOperation.SECRET_HANDOFF);

        // 3. Reject if already handed off or not provisioned
        if (app.isSecretHandedOff()) {
            recordAudit(
                    CorrelationIdFilter.currentCorrelationId(),
                    null,
                    actor,
                    app.getTenantId(),
                    "APP_SECRET_HANDOFF",
                    app.getId().toString(),
                    "DENIED",
                    Map.of("clientId", app.getClientId(), "reason", "SECRET_ALREADY_HANDED_OFF")
            );
            throw new ConflictException("SECRET_ALREADY_HANDED_OFF");
        }
        if (app.getStatus() != AppStatus.REGISTERED
                && app.getStatus() != AppStatus.PILOT
                && app.getStatus() != AppStatus.ACTIVE) {
            throw new ConflictException(
                    "Application " + app.getClientId()
                            + " secret is not available for handoff in status=" + app.getStatus()
            );
        }
        if (!StringUtils.hasText(app.getVaultSecretPath())) {
            throw new ConflictException("Application " + app.getClientId() + " has no Vault secret path");
        }

        TenantEntity tenant = tenantRepository.findById(app.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + app.getTenantId()));

        // 4. Read secret from Vault outside DB transaction so transient Vault failures do not consume the handoff
        String clientSecret = secretStore.getSecret(app.getVaultSecretPath())
                .map(data -> data.get("client_secret"))
                .filter(StringUtils::hasText)
                .orElseThrow(() -> new ConflictException(
                        "Client secret not found in SecretStore for clientId=" + app.getClientId()
                ));

        // 5. Atomically claim one-time handoff via conditional UPDATE
        Integer updated = transactionTemplate.execute(status ->
                applicationRepository.markSecretHandedOffIfUnclaimed(appId, Instant.now())
        );
        if (updated == null || updated == 0) {
            recordAudit(
                    CorrelationIdFilter.currentCorrelationId(),
                    null,
                    actor,
                    app.getTenantId(),
                    "APP_SECRET_HANDOFF",
                    app.getId().toString(),
                    "DENIED",
                    Map.of("clientId", app.getClientId(), "reason", "SECRET_ALREADY_HANDED_OFF")
            );
            throw new ConflictException("SECRET_ALREADY_HANDED_OFF");
        }

        // 6. Audit handoff strictly WITHOUT the secret value
        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor,
                app.getTenantId(),
                "APP_SECRET_HANDOFF",
                app.getId().toString(),
                "HANDED_OFF",
                Map.of(
                        "clientId", app.getClientId(),
                        "vaultSecretPath", app.getVaultSecretPath(),
                        "handedOff", true
                )
        );

        return new SecretHandoffResult(
                app.getClientId(),
                clientSecret,
                tenant.getIssuerUrl(),
                provisioningHelper.parseStringList(app.getRedirectUris())
        );
    }

    public AppApprovalSubmission requestIpChange(AdminPrincipal requester, UUID appId, IpChangeCmd cmd) {
        Objects.requireNonNull(requester, "requester must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(cmd, "cmd must not be null");

        // 1. Role & tenant scope FIRST (network/CIDR security includes SECURITY_APPROVER)
        requireSecurityOrAdminMutatorRole(requester, null, "APP_IP_CHANGE", cmd.operationId());
        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(requester, app.getTenantId(), "APP_IP_CHANGE", cmd.operationId());

        // 2. Status & optimistic lock version -> 409
        assertIpMutableStatus(app, "change IP/CIDR");
        assertVersionMatches(app, cmd.expectedVersion());

        // 3. Validate CIDR & port -> 400
        cidrValidator.validateCidrs(cmd.serviceCidrs());
        cidrValidator.validateOptionalCidrs(cmd.egressCidrs());
        cidrValidator.validatePort(cmd.port());

        List<String> normalizedServiceCidrs = cmd.serviceCidrs().stream().map(String::trim).toList();
        List<String> normalizedEgressCidrs = (cmd.egressCidrs() != null && !cmd.egressCidrs().isEmpty())
                ? cmd.egressCidrs().stream().map(String::trim).toList()
                : null;

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("applicationId", app.getId().toString());
        payload.put("clientId", app.getClientId());
        payload.put("serviceCidrs", normalizedServiceCidrs);
        payload.put("egressCidrs", normalizedEgressCidrs);
        payload.put("port", cmd.port());
        payload.put("healthPath", StringUtils.hasText(cmd.healthPath()) ? cmd.healthPath().trim() : null);
        payload.put("sharedVipApproved", cmd.sharedVipApproved());

        ApprovalRequestEntity approval = approvalService.submitRequest(
                requester,
                ActionType.APP_IP_CHANGE,
                app.getTenantId(),
                app.getId().toString(),
                provisioningHelper.toJson(payload),
                cmd.operationId()
        );

        ApplicationEntity reloaded = applicationRepository.findById(appId).orElse(app);
        return new AppApprovalSubmission(reloaded, approval);
    }

    public ApplicationEntity cutoverIpConfig(AdminPrincipal actor, UUID appId, UUID configId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(configId, "configId must not be null");

        // 1. Role & tenant scope FIRST (network/CIDR security includes SECURITY_APPROVER)
        requireSecurityOrAdminMutatorRole(actor, null, "APP_IP_CUTOVER", null);
        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(actor, app.getTenantId(), "APP_IP_CUTOVER", null);

        // 2. Fresh step-up MFA
        stepUpMfaGuard.requireStepUp(actor, vn.company.sso.management.security.StepUpOperation.SENSITIVE_ADMIN_MUTATION);

        // 3. Require app in {REGISTERED, PILOT, ACTIVE}
        assertIpMutableStatus(app, "cutover IP/CIDR");

        // 4. Validate staged config ownership, status, and probe status
        AppIpConfigEntity staged = appIpConfigRepository.findById(configId)
                .filter(cfg -> cfg.getApplicationId().equals(app.getId()))
                .orElseThrow(() -> new NotFoundException("IP config not found for application: " + configId));

        if (staged.getStatus() != IpConfigStatus.STAGED) {
            throw new ConflictException(
                    "IP config " + configId + " must be STAGED for cutover (status=" + staged.getStatus() + ")"
            );
        }
        if (staged.getProbeStatus() != ProbeStatus.PASSED && staged.getProbeStatus() != ProbeStatus.EXEMPT_NA) {
            throw new ConflictException(
                    "IP config " + configId + " probe must be PASSED or EXEMPT_NA before cutover (probeStatus="
                            + staged.getProbeStatus() + ")"
            );
        }

        List<String> retiredIds = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            ApplicationEntity managedApp = loadAppOrThrow(appId);
            assertIpMutableStatus(managedApp, "cutover IP/CIDR");

            List<AppIpConfigEntity> currentActives =
                    appIpConfigRepository.findByApplicationIdAndStatus(managedApp.getId(), IpConfigStatus.ACTIVE);
            List<String> retired = new ArrayList<>();
            for (AppIpConfigEntity activeCfg : currentActives) {
                activeCfg.setStatus(IpConfigStatus.RETIRED);
                activeCfg.setUpdatedAt(now);
                retired.add(activeCfg.getId().toString());
            }
            if (!currentActives.isEmpty()) {
                appIpConfigRepository.saveAllAndFlush(currentActives);
            }

            AppIpConfigEntity managedStaged = appIpConfigRepository.findById(configId)
                    .orElseThrow(() -> new NotFoundException("IP config not found: " + configId));
            if (managedStaged.getStatus() != IpConfigStatus.STAGED) {
                throw new ConflictException("IP config is no longer STAGED (status=" + managedStaged.getStatus() + ")");
            }
            if (managedStaged.getProbeStatus() != ProbeStatus.PASSED
                    && managedStaged.getProbeStatus() != ProbeStatus.EXEMPT_NA) {
                throw new ConflictException("IP config probe is no longer ready (probeStatus="
                        + managedStaged.getProbeStatus() + ")");
            }
            managedStaged.setStatus(IpConfigStatus.ACTIVE);
            managedStaged.setUpdatedAt(now);
            appIpConfigRepository.saveAndFlush(managedStaged);
            return retired;
        }));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("clientId", app.getClientId());
        details.put("activatedConfigId", configId.toString());
        details.put("activatedConfigVersion", staged.getConfigVersion());
        details.put("retiredConfigIds", retiredIds);

        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor,
                app.getTenantId(),
                "APP_IP_CUTOVER",
                app.getId().toString(),
                "CUTOVER_COMPLETED",
                details
        );
        return loadAppOrThrow(appId);
    }

    public ApplicationEntity rollbackIpConfig(AdminPrincipal actor, UUID appId, UUID configId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(configId, "configId must not be null");

        // 1. Role & tenant scope FIRST (network/CIDR security includes SECURITY_APPROVER)
        requireSecurityOrAdminMutatorRole(actor, null, "APP_IP_ROLLBACK", null);
        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(actor, app.getTenantId(), "APP_IP_ROLLBACK", null);

        // 2. Fresh step-up MFA
        stepUpMfaGuard.requireStepUp(actor, vn.company.sso.management.security.StepUpOperation.SENSITIVE_ADMIN_MUTATION);

        // 3. Require app in {REGISTERED, PILOT, ACTIVE}
        assertIpMutableStatus(app, "rollback IP/CIDR");

        // 4. Validate staged config ownership & status
        AppIpConfigEntity staged = appIpConfigRepository.findById(configId)
                .filter(cfg -> cfg.getApplicationId().equals(app.getId()))
                .orElseThrow(() -> new NotFoundException("IP config not found for application: " + configId));

        if (staged.getStatus() != IpConfigStatus.STAGED) {
            throw new ConflictException(
                    "IP config " + configId + " must be STAGED to rollback (status=" + staged.getStatus() + ")"
            );
        }

        transactionTemplate.executeWithoutResult(status -> {
            ApplicationEntity managedApp = loadAppOrThrow(appId);
            assertIpMutableStatus(managedApp, "rollback IP/CIDR");

            AppIpConfigEntity managedStaged = appIpConfigRepository.findById(configId)
                    .orElseThrow(() -> new NotFoundException("IP config not found: " + configId));
            if (managedStaged.getStatus() != IpConfigStatus.STAGED) {
                throw new ConflictException("IP config is no longer STAGED (status=" + managedStaged.getStatus() + ")");
            }
            managedStaged.setStatus(IpConfigStatus.ROLLED_BACK);
            managedStaged.setUpdatedAt(Instant.now());
            appIpConfigRepository.saveAndFlush(managedStaged);
        });

        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor,
                app.getTenantId(),
                "APP_IP_ROLLBACK",
                app.getId().toString(),
                "ROLLED_BACK",
                Map.of(
                        "clientId", app.getClientId(),
                        "rolledBackConfigId", configId.toString(),
                        "rolledBackConfigVersion", staged.getConfigVersion()
                )
        );
        return loadAppOrThrow(appId);
    }

    public ApplicationEntity retryNetworkProbe(
            AdminPrincipal actor,
            UUID appId,
            UUID configId,
            boolean markExemptNa
    ) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(configId, "configId must not be null");

        String auditAction = markExemptNa ? "APP_IP_PROBE_EXEMPT" : "APP_IP_PROBE_RETRY";
        if (markExemptNa) {
            if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.SECURITY_APPROVER) {
                recordAudit(
                        CorrelationIdFilter.currentCorrelationId(),
                        null,
                        actor,
                        null,
                        auditAction,
                        appId.toString(),
                        "DENIED",
                        Map.of("reason", "admin_role_not_allowed", "role", actor.role().name())
                );
                throw new ForbiddenException("Only GLOBAL_ADMIN or SECURITY_APPROVER can exempt network probe");
            }
        } else {
            requireSecurityOrAdminMutatorRole(actor, null, auditAction, null);
        }

        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(actor, app.getTenantId(), auditAction, null);

        if (markExemptNa) {
            stepUpMfaGuard.requireStepUp(actor, vn.company.sso.management.security.StepUpOperation.SENSITIVE_ADMIN_MUTATION);
        }

        if (app.getStatus() != AppStatus.PENDING_NETWORK
                && app.getStatus() != AppStatus.REGISTERED
                && app.getStatus() != AppStatus.PILOT
                && app.getStatus() != AppStatus.ACTIVE) {
            throw new ConflictException(
                    "Cannot retry network probe for application " + app.getClientId()
                            + " in status=" + app.getStatus()
            );
        }

        AppIpConfigEntity staged = appIpConfigRepository.findById(configId)
                .filter(cfg -> cfg.getApplicationId().equals(app.getId()))
                .orElseThrow(() -> new NotFoundException("IP config not found for application: " + configId));

        if (staged.getStatus() != IpConfigStatus.STAGED) {
            throw new ConflictException(
                    "IP config " + configId + " must be STAGED to update probe status (status=" + staged.getStatus() + ")"
            );
        }

        if (!markExemptNa && staged.getProbeStatus() != ProbeStatus.FAILED) {
            throw new ConflictException(
                    "IP config " + configId + " can only retry probe when FAILED (probeStatus=" + staged.getProbeStatus() + ")"
            );
        }
        if (markExemptNa && (staged.getProbeStatus() == ProbeStatus.PASSED || staged.getProbeStatus() == ProbeStatus.EXEMPT_NA)) {
            throw new ConflictException(
                    "IP config " + configId + " is already probe-ready (probeStatus=" + staged.getProbeStatus() + ")"
            );
        }

        transactionTemplate.executeWithoutResult(status -> {
            Instant now = Instant.now();
            ApplicationEntity managedApp = loadAppOrThrow(appId);
            AppIpConfigEntity managedCfg = appIpConfigRepository.findById(configId)
                    .orElseThrow(() -> new NotFoundException("IP config not found: " + configId));
            if (managedCfg.getStatus() != IpConfigStatus.STAGED) {
                throw new ConflictException("IP config is no longer STAGED (status=" + managedCfg.getStatus() + ")");
            }
            if (markExemptNa) {
                managedCfg.setProbeStatus(ProbeStatus.EXEMPT_NA);
                managedCfg.setProbeLastError(null);
                managedCfg.setUpdatedAt(now);
                appIpConfigRepository.saveAndFlush(managedCfg);
                if (managedApp.getStatus() == AppStatus.PENDING_NETWORK) {
                    managedApp.setProbeExemptNa(true);
                    managedApp.setUpdatedAt(now);
                    applicationRepository.saveAndFlush(managedApp);
                }
            } else {
                managedCfg.setProbeStatus(ProbeStatus.PENDING);
                managedCfg.setProbeAttempts(0);
                managedCfg.setProbeLastError(null);
                managedCfg.setUpdatedAt(now);
                appIpConfigRepository.saveAndFlush(managedCfg);
                if (managedApp.isProbeExemptNa()) {
                    managedApp.setProbeExemptNa(false);
                    managedApp.setUpdatedAt(now);
                    applicationRepository.saveAndFlush(managedApp);
                }
            }
        });

        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor,
                app.getTenantId(),
                auditAction,
                app.getId().toString(),
                markExemptNa ? "EXEMPT_NA" : "REQUEUED",
                Map.of(
                        "clientId", app.getClientId(),
                        "configId", configId.toString(),
                        "configVersion", staged.getConfigVersion(),
                        "markExemptNa", markExemptNa
                )
        );
        return loadAppOrThrow(appId);
    }

    public AppApprovalSubmission requestOffboard(
            AdminPrincipal requester,
            UUID appId,
            Long expectedVersion,
            String operationId
    ) {
        Objects.requireNonNull(requester, "requester must not be null");
        Objects.requireNonNull(appId, "appId must not be null");

        // 1. Role & tenant scope FIRST
        requireAdminMutatorRole(requester, null, "APP_OFFBOARD", operationId);
        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(requester, app.getTenantId(), "APP_OFFBOARD", operationId);

        // 2. Status & optimistic lock version
        if (app.getStatus() != AppStatus.REGISTERED
                && app.getStatus() != AppStatus.PILOT
                && app.getStatus() != AppStatus.ACTIVE) {
            throw new ConflictException(
                    "Application " + app.getClientId()
                            + " cannot be offboarded from status=" + app.getStatus()
            );
        }
        assertVersionMatches(app, expectedVersion);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("applicationId", app.getId().toString());
        payload.put("tenantId", app.getTenantId().toString());
        payload.put("clientId", app.getClientId());
        payload.put("appCode", app.getAppCode());
        payload.put("environment", app.getEnvironment());

        ApprovalRequestEntity approval = approvalService.submitRequest(
                requester,
                ActionType.APP_OFFBOARD,
                app.getTenantId(),
                app.getId().toString(),
                provisioningHelper.toJson(payload),
                operationId
        );

        ApplicationEntity reloaded = applicationRepository.findById(appId).orElse(app);
        return new AppApprovalSubmission(reloaded, approval);
    }

    public FinalizeOffboardResult finalizeOffboard(AdminPrincipal actor, UUID appId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(appId, "appId must not be null");

        // 1. Role & tenant scope FIRST
        requireAdminMutatorRole(actor, null, "APP_OFFBOARD_FINALIZE", null);
        ApplicationEntity app = loadAppOrThrow(appId);
        adminPrincipalResolver.assertCanAccessTenant(actor, app.getTenantId(), "APP_OFFBOARD_FINALIZE", null);

        // 2. Status must be DETACHED
        if (app.getStatus() != AppStatus.DETACHED) {
            throw new ConflictException(
                    "Application " + app.getClientId()
                            + " must be DETACHED to finalize offboard (status=" + app.getStatus() + ")"
            );
        }

        // 3. Verify all APP_DETACHED outbox deliveries are ACKED
        List<OutboxEventEntity> detachedEvents = outboxService.listOutboxEvents(app.getTenantId()).stream()
                .filter(e -> ("APP_DETACHED".equals(e.getEventType()) || "APP_DISABLED".equals(e.getEventType()))
                        && Objects.equals(app.getClientId(), e.getSubject()))
                .toList();

        if (detachedEvents.isEmpty()) {
            throw new ConflictException("Missing APP_DETACHED outbox event for application " + app.getClientId());
        }

        boolean allAcked = detachedEvents.stream()
                .allMatch(event -> outboxService.areAllDeliveriesAcked(event.getEventId()));
        if (!allAcked) {
            return new FinalizeOffboardResult(app, "PENDING_ACK", false);
        }

        // 4. Delete Keycloak client + Vault secret outside DB transaction
        TenantEntity tenant = tenantRepository.findById(app.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + app.getTenantId()));

        keycloakAdminGateway.deleteClient(tenant.getSlug(), app.getClientId());
        String vaultPath = StringUtils.hasText(app.getVaultSecretPath())
                ? app.getVaultSecretPath()
                : AppClientProvisioningHelper.clientSecretPath(tenant.getSlug(), app.getClientId());
        secretStore.deleteSecret(vaultPath);

        // 5. Mark DELETED with tombstoneAt
        Instant now = Instant.now();
        ApplicationEntity deleted = Objects.requireNonNull(transactionTemplate.execute(status -> {
            ApplicationEntity managed = loadAppOrThrow(appId);
            managed.setStatus(AppStatus.DELETED);
            managed.setTombstoneAt(now);
            managed.setUpdatedAt(now);
            return applicationRepository.saveAndFlush(managed);
        }));

        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor,
                deleted.getTenantId(),
                "APP_OFFBOARD_FINALIZE",
                deleted.getId().toString(),
                "DELETED",
                Map.of(
                        "clientId", deleted.getClientId(),
                        "tombstoneAt", now.toString()
                )
        );
        return new FinalizeOffboardResult(deleted, "DELETED", true);
    }

    /**
     * Permanently deletes an unprovisioned DRAFT application and withdraws any pending
     * APP_REGISTER approval requests referencing it. Strictly restricted to GLOBAL_ADMIN (Superadmin).
     */
    public void deleteDraftApp(AdminPrincipal actor, UUID appId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(appId, "appId must not be null");

        if (actor.role() != AdminRole.GLOBAL_ADMIN) {
            recordAudit(
                    CorrelationIdFilter.currentCorrelationId(),
                    null,
                    actor,
                    actor.tenantId(),
                    "APP_DRAFT_DELETE",
                    appId.toString(),
                    "DENIED",
                    Map.of("reason", "superadmin_required", "role", actor.role().name())
            );
            throw new ForbiddenException("Only GLOBAL_ADMIN (Superadmin) can delete DRAFT applications");
        }

        ApplicationEntity app = loadAppOrThrow(appId);
        if (app.getStatus() != AppStatus.DRAFT) {
            recordAudit(
                    CorrelationIdFilter.currentCorrelationId(),
                    null,
                    actor,
                    app.getTenantId(),
                    "APP_DRAFT_DELETE",
                    app.getId().toString(),
                    "DENIED",
                    Map.of("reason", "app_not_draft", "status", app.getStatus().name(), "clientId", app.getClientId())
            );
            throw new ConflictException(
                    "APP_NOT_DRAFT: Only DRAFT applications can be deleted directly (status=" + app.getStatus() + ")"
            );
        }

        List<String> withdrawnApprovalIds = Objects.requireNonNull(transactionTemplate.execute(status -> {
            ApplicationEntity managed = loadAppOrThrow(appId);
            if (managed.getStatus() != AppStatus.DRAFT) {
                throw new ConflictException(
                        "APP_NOT_DRAFT: Only DRAFT applications can be deleted directly (status=" + managed.getStatus() + ")"
                );
            }

            Instant now = Instant.now();
            List<ApprovalRequestEntity> pendingApprovals = approvalRequestRepository
                    .findByTenantIdOrderByCreatedAtDesc(managed.getTenantId()).stream()
                    .filter(req -> req.getStatus() == ApprovalStatus.PENDING
                            && req.getActionType() == ActionType.APP_REGISTER
                            && managed.getId().toString().equals(req.getTargetId()))
                    .toList();

            List<String> withdrawnIds = new ArrayList<>();
            for (ApprovalRequestEntity req : pendingApprovals) {
                req.setStatus(ApprovalStatus.WITHDRAWN);
                req.setApproverIss(actor.issuer());
                req.setApproverSub(actor.subject());
                req.setDecisionReason("Draft application deleted by Superadmin");
                req.setUpdatedAt(now);
                withdrawnIds.add(req.getId().toString());
            }
            if (!pendingApprovals.isEmpty()) {
                approvalRequestRepository.saveAllAndFlush(pendingApprovals);
            }

            appIpConfigRepository.deleteByApplicationId(managed.getId());
            appIpConfigRepository.flush();
            applicationRepository.delete(managed);
            applicationRepository.flush();
            return withdrawnIds;
        }));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("appCode", app.getAppCode());
        details.put("clientId", app.getClientId());
        details.put("displayName", app.getDisplayName());
        details.put("environment", app.getEnvironment());
        details.put("withdrawnApprovalIds", withdrawnApprovalIds);

        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor,
                app.getTenantId(),
                "APP_DRAFT_DELETE",
                app.getId().toString(),
                "DELETED",
                details
        );
    }

    private ApplicationEntity loadAppOrThrow(UUID appId) {
        return applicationRepository.findById(appId)
                .orElseThrow(() -> new NotFoundException("Application not found: " + appId));
    }

    private void assertIpMutableStatus(ApplicationEntity app, String operation) {
        if (app.getStatus() != AppStatus.REGISTERED
                && app.getStatus() != AppStatus.PILOT
                && app.getStatus() != AppStatus.ACTIVE) {
            throw new ConflictException(
                    "Cannot " + operation + " for application " + app.getClientId()
                            + " in status=" + app.getStatus() + " (must be REGISTERED, PILOT, or ACTIVE)"
            );
        }
    }

    private void assertVersionMatches(ApplicationEntity app, Long expectedVersion) {
        if (expectedVersion == null || !Objects.equals(app.getVersion(), expectedVersion)) {
            throw new ConflictException(
                    "Optimistic lock conflict for application " + app.getId()
                            + ": expected version " + expectedVersion + " but found " + app.getVersion()
            );
        }
    }

    private UUID resolveTargetTenantId(AdminPrincipal actor, UUID requestedTenantId) {
        if (actor.isGlobal()) {
            if (requestedTenantId == null) {
                throw new IllegalArgumentException("tenantId is required for global admins");
            }
            return requestedTenantId;
        }
        return requestedTenantId != null ? requestedTenantId : actor.tenantId();
    }

    private void requireSecurityOrAdminMutatorRole(AdminPrincipal actor, UUID tenantId, String action, String operationId) {
        if (actor.role() != AdminRole.GLOBAL_ADMIN
                && actor.role() != AdminRole.SECURITY_APPROVER
                && actor.role() != AdminRole.TENANT_ADMIN) {
            recordAudit(
                    CorrelationIdFilter.currentCorrelationId(),
                    operationId,
                    actor,
                    tenantId,
                    action,
                    null,
                    "DENIED",
                    Map.of("reason", "admin_role_not_allowed", "role", actor.role().name())
            );
            throw new ForbiddenException("Role " + actor.role() + " is not permitted for " + action);
        }
    }

    private void requireAdminMutatorRole(AdminPrincipal actor, UUID tenantId, String action, String operationId) {
        if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.TENANT_ADMIN) {
            recordAudit(
                    CorrelationIdFilter.currentCorrelationId(),
                    operationId,
                    actor,
                    tenantId,
                    action,
                    null,
                    "DENIED",
                    Map.of("reason", "admin_role_not_allowed", "role", actor.role().name())
            );
            throw new ForbiddenException("Role " + actor.role() + " is not permitted for " + action);
        }
    }

    private void recordAudit(
            String correlationId,
            String operationId,
            AdminPrincipal actor,
            UUID tenantId,
            String action,
            String targetId,
            String outcome,
            Map<String, Object> details
    ) {
        auditService.record(new AuditRecordCmd(
                correlationId,
                operationId,
                actor.issuer(),
                actor.subject(),
                tenantId,
                action,
                "APPLICATION",
                targetId,
                outcome,
                provisioningHelper.toJson(details)
        ));
    }

    private AppWithIpConfigs toAppWithIpConfigs(ApplicationEntity app, List<AppIpConfigEntity> configs) {
        AppIpConfigEntity active = configs.stream()
                .filter(c -> c.getStatus() == IpConfigStatus.ACTIVE)
                .findFirst()
                .orElse(null);
        AppIpConfigEntity staged = configs.stream()
                .filter(c -> c.getStatus() == IpConfigStatus.STAGED)
                .findFirst()
                .orElse(null);
        return new AppWithIpConfigs(app, configs, active, staged);
    }

    private static String requireTrimmed(String value, String fieldName) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    public record RegisterAppCmd(
            UUID tenantId,
            String appCode,
            String environment,
            String clientId,
            String displayName,
            String ownerEmail,
            String fqdn,
            List<String> redirectUris,
            String logoutUri,
            String backchannelLogoutUri,
            boolean probeExemptNa,
            List<String> serviceCidrs,
            List<String> egressCidrs,
            Integer port,
            String healthPath,
            boolean sharedVipApproved,
            String operationId
    ) {
    }

    public record IpChangeCmd(
            List<String> serviceCidrs,
            List<String> egressCidrs,
            Integer port,
            String healthPath,
            boolean sharedVipApproved,
            Long expectedVersion,
            String operationId
    ) {
    }

    public record AppWithIpConfigs(
            ApplicationEntity app,
            List<AppIpConfigEntity> ipConfigs,
            AppIpConfigEntity activeIpConfig,
            AppIpConfigEntity stagedIpConfig
    ) {
    }

    public record AppApprovalSubmission(
            ApplicationEntity app,
            ApprovalRequestEntity approvalRequest
    ) {
    }

    public record SecretHandoffResult(
            String clientId,
            String clientSecret,
            String issuer,
            List<String> redirectUris
    ) {
    }

    public record FinalizeOffboardResult(
            ApplicationEntity app,
            String outcome,
            boolean finalized
    ) {
    }
}
