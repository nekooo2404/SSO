package vn.company.sso.management.tenant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.keycloak.KeycloakProperties;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.security.StepUpMfaGuard;

import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class TenantService {

    public static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{1,48}$");
    public static final Set<String> RESERVED_SLUGS = Set.of("master", "platform");

    private final TenantRepository tenantRepository;
    private final ApprovalService approvalService;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final OutboxService outboxService;
    private final Map<IsolationMode, TenantProvisioner> provisionersByMode;
    private final AdminBindingRepository adminBindingRepository;
    private final IdentityRecordRepository identityRecordRepository;
    private final StepUpMfaGuard stepUpMfaGuard;
    private final AuditService auditService;
    private final KeycloakProperties keycloakProperties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public TenantService(
            TenantRepository tenantRepository,
            ApprovalService approvalService,
            ApprovalRequestRepository approvalRequestRepository,
            OutboxService outboxService,
            List<TenantProvisioner> provisioners,
            AdminBindingRepository adminBindingRepository,
            IdentityRecordRepository identityRecordRepository,
            StepUpMfaGuard stepUpMfaGuard,
            AuditService auditService,
            KeycloakProperties keycloakProperties,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.approvalService = Objects.requireNonNull(approvalService);
        this.approvalRequestRepository = Objects.requireNonNull(approvalRequestRepository);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.stepUpMfaGuard = Objects.requireNonNull(stepUpMfaGuard);
        this.auditService = Objects.requireNonNull(auditService);
        this.keycloakProperties = Objects.requireNonNull(keycloakProperties);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.provisionersByMode = new EnumMap<>(IsolationMode.class);
        if (provisioners != null) {
            for (TenantProvisioner provisioner : provisioners) {
                this.provisionersByMode.put(provisioner.supportedMode(), provisioner);
            }
        }
    }

    @Transactional(readOnly = true)
    public List<TenantEntity> listTenants(AdminPrincipal viewer) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        if (viewer.isGlobal()) {
            return tenantRepository.findAllByOrderByCreatedAtDesc();
        }
        if (viewer.tenantId() == null) {
            return List.of();
        }
        return tenantRepository.findById(viewer.tenantId()).map(List::of).orElseGet(List::of);
    }

    public TenantApprovalSubmission requestCreateTenant(AdminPrincipal requester, CreateTenantCmd cmd) {
        Objects.requireNonNull(requester, "requester must not be null");
        Objects.requireNonNull(cmd, "cmd must not be null");

        requireGlobalAdmin(requester, "TENANT_CREATE", null, cmd.operationId());
        stepUpMfaGuard.requireFreshMfa(requester);

        String slug = StringUtils.hasText(cmd.slug()) ? cmd.slug().trim() : generateNextUnitId();
        validateSlug(slug);
        if (!StringUtils.hasText(cmd.displayName())) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        if (!StringUtils.hasText(cmd.initialAdminEmail())) {
            throw new IllegalArgumentException("initialAdminEmail must not be blank");
        }
        String normalizedAdminEmail = cmd.initialAdminEmail().trim().toLowerCase(java.util.Locale.ROOT);
        String resolvedAdminUsername = resolveInitialAdminUsername(cmd.initialAdminUsername(), normalizedAdminEmail);
        String resolvedAdminFullName = StringUtils.hasText(cmd.initialAdminFullName())
                ? cmd.initialAdminFullName().trim()
                : "";
        if (tenantRepository.existsBySlug(slug)) {
            throw new ConflictException("Tenant slug already exists: " + slug);
        }
        String normalizedOpId = StringUtils.hasText(cmd.operationId()) ? cmd.operationId().trim() : null;
        if (normalizedOpId != null && approvalRequestRepository.findByOperationId(normalizedOpId).isPresent()) {
            throw new ConflictException("Operation ID already exists: " + normalizedOpId);
        }

        IsolationMode mode = cmd.isolationMode() != null ? cmd.isolationMode() : IsolationMode.LOGICAL_REALM;
        Instant now = Instant.now();
        UUID tenantId = UUID.randomUUID();
        String issuerUrl = stripTrailingSlashes(keycloakProperties.getPublicBaseUrl()) + "/realms/" + slug;
        String keycloakEndpoint = stripTrailingSlashes(keycloakProperties.getBaseUrl());
        String vaultPath = LogicalRealmProvisioner.adminPortalSecretPath(slug);

        TenantEntity tenant = new TenantEntity(
                tenantId,
                slug,
                cmd.displayName().trim(),
                mode,
                issuerUrl,
                keycloakEndpoint,
                vaultPath,
                TenantStatus.PROVISIONING,
                false,
                now,
                now
        );
        tenant = tenantRepository.saveAndFlush(tenant);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tenantId", tenant.getId().toString());
        payload.put("slug", tenant.getSlug());
        payload.put("displayName", tenant.getDisplayName());
        payload.put("isolationMode", mode.name());
        payload.put("initialAdminUsername", resolvedAdminUsername);
        payload.put("initialAdminEmail", normalizedAdminEmail);
        if (!resolvedAdminFullName.isEmpty()) {
            payload.put("initialAdminFullName", resolvedAdminFullName);
        }

        ApprovalRequestEntity approval;
        try {
            approval = approvalService.submitRequest(
                    requester,
                    ActionType.TENANT_CREATE,
                    tenant.getId(),
                    tenant.getId().toString(),
                    toJson(payload),
                    normalizedOpId
            );
        } catch (RuntimeException ex) {
            if (approvalRequestRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).isEmpty()) {
                transactionTemplate.executeWithoutResult(status -> tenantRepository.deleteById(tenantId));
            }
            throw ex;
        }

        TenantEntity reloaded = tenantRepository.findById(tenant.getId()).orElse(tenant);
        return new TenantApprovalSubmission(reloaded, approval);
    }

    @Transactional
    public TenantEntity updateTenant(AdminPrincipal actor, UUID tenantId, UpdateTenantCmd cmd) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(cmd, "cmd must not be null");

        requireGlobalAdmin(actor, "TENANT_UPDATE", tenantId, null);

        TenantEntity tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));

        if (tenant.getStatus() == TenantStatus.DELETED) {
            throw new ConflictException("Cannot update a DELETED tenant: " + tenantId);
        }
        if (cmd.expectedVersion() == null || !Objects.equals(tenant.getVersion(), cmd.expectedVersion())) {
            throw new ConflictException(
                    "Optimistic lock conflict for tenant " + tenantId
                            + ": expected version " + cmd.expectedVersion() + " but found " + tenant.getVersion()
            );
        }

        String previousSlug = tenant.getSlug();
        String previousIssuerUrl = tenant.getIssuerUrl();
        String previousDisplayName = tenant.getDisplayName();
        boolean previousLegalHold = tenant.isLegalHold();

        String normalizedNewSlug = null;
        boolean slugChanged = false;
        if (cmd.slug() != null) {
            normalizedNewSlug = cmd.slug().trim();
            validateSlug(normalizedNewSlug);
            slugChanged = !normalizedNewSlug.equals(previousSlug);
        }

        if (cmd.legalHold() != null || slugChanged) {
            stepUpMfaGuard.requireFreshMfa(actor);
        }

        if (cmd.displayName() != null && !StringUtils.hasText(cmd.displayName())) {
            throw new IllegalArgumentException("displayName must not be blank when provided");
        }

        String newIssuerUrl = previousIssuerUrl;
        if (slugChanged) {
            if (tenant.getStatus() != TenantStatus.ACTIVE) {
                throw new ConflictException(
                        "Tenant " + previousSlug + " must be ACTIVE to change slug (status=" + tenant.getStatus() + ")"
                );
            }
            if (tenantRepository.existsBySlug(normalizedNewSlug)) {
                throw new ConflictException("Tenant slug already exists: " + normalizedNewSlug);
            }
            TenantProvisioner provisioner = resolveProvisioner(tenant.getIsolationMode());
            provisioner.rename(tenant, previousSlug, normalizedNewSlug);
            newIssuerUrl = stripTrailingSlashes(keycloakProperties.getPublicBaseUrl()) + "/realms/" + normalizedNewSlug;
            tenant.setSlug(normalizedNewSlug);
            tenant.setIssuerUrl(newIssuerUrl);
        }

        if (cmd.displayName() != null) {
            tenant.setDisplayName(cmd.displayName().trim());
        }
        if (cmd.legalHold() != null) {
            tenant.setLegalHold(cmd.legalHold());
        }
        tenant.setUpdatedAt(Instant.now());
        TenantEntity saved = tenantRepository.saveAndFlush(tenant);

        if (slugChanged) {
            adminBindingRepository.updateIssuerByTenantId(saved.getId(), previousIssuerUrl, newIssuerUrl);
            identityRecordRepository.updateIssuerByTenantId(saved.getId(), previousIssuerUrl, newIssuerUrl);
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("previousSlug", previousSlug);
        details.put("slug", saved.getSlug());
        details.put("previousIssuerUrl", previousIssuerUrl);
        details.put("issuerUrl", saved.getIssuerUrl());
        details.put("previousDisplayName", previousDisplayName);
        details.put("displayName", saved.getDisplayName());
        details.put("previousLegalHold", previousLegalHold);
        details.put("legalHold", saved.isLegalHold());
        details.put("version", saved.getVersion());

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor.issuer(),
                actor.subject(),
                saved.getId(),
                "TENANT_UPDATE",
                "TENANT",
                saved.getId().toString(),
                "SUCCESS",
                toJson(details)
        ));
        return saved;
    }

    public TenantApprovalSubmission requestDecommission(
            AdminPrincipal requester,
            UUID tenantId,
            String operationId
    ) {
        Objects.requireNonNull(requester, "requester must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");

        requireGlobalAdmin(requester, "TENANT_DELETE", tenantId, operationId);
        stepUpMfaGuard.requireFreshMfa(requester);

        TenantEntity tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));

        if (tenant.isLegalHold()) {
            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    operationId,
                    requester.issuer(),
                    requester.subject(),
                    tenant.getId(),
                    "TENANT_DELETE",
                    "TENANT",
                    tenant.getId().toString(),
                    "DENIED",
                    "{\"reason\":\"legal_hold\",\"slug\":\"" + tenant.getSlug() + "\"}"
            ));
            throw new ConflictException("LEGAL_HOLD: Tenant " + tenant.getSlug() + " is under legal hold and cannot be decommissioned");
        }
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new ConflictException(
                    "Tenant " + tenant.getSlug() + " must be ACTIVE to initiate decommission (status=" + tenant.getStatus() + ")"
            );
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tenantId", tenant.getId().toString());
        payload.put("slug", tenant.getSlug());
        payload.put("issuerUrl", tenant.getIssuerUrl());

        ApprovalRequestEntity approval = approvalService.submitRequest(
                requester,
                ActionType.TENANT_DELETE,
                tenant.getId(),
                tenant.getId().toString(),
                toJson(payload),
                operationId
        );

        TenantEntity reloaded = tenantRepository.findById(tenant.getId()).orElse(tenant);
        return new TenantApprovalSubmission(reloaded, approval);
    }

    public FinalizeDecommissionResult finalizeDecommission(AdminPrincipal actor, UUID tenantId) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");

        requireGlobalAdmin(actor, "TENANT_DECOMMISSION_FINALIZE", tenantId, null);
        stepUpMfaGuard.requireFreshMfa(actor);

        TenantEntity tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));

        if (tenant.isLegalHold()) {
            throw new ConflictException("LEGAL_HOLD: Tenant " + tenant.getSlug() + " is under legal hold");
        }
        if (tenant.getStatus() != TenantStatus.DECOMMISSIONING) {
            throw new ConflictException(
                    "Tenant " + tenant.getSlug() + " must be in DECOMMISSIONING status to finalize (status=" + tenant.getStatus() + ")"
            );
        }

        List<OutboxEventEntity> disabledEvents = outboxService.listOutboxEvents(tenant.getId()).stream()
                .filter(e -> "TENANT_DISABLED".equals(e.getEventType()))
                .toList();

        if (disabledEvents.isEmpty()) {
            throw new ConflictException("Missing TENANT_DISABLED outbox event for tenant " + tenant.getSlug());
        }

        boolean allAcked = disabledEvents.stream()
                .allMatch(event -> outboxService.areAllDeliveriesAcked(event.getEventId()));

        if (!allAcked) {
            return new FinalizeDecommissionResult(tenant, "PENDING_ACK", false);
        }

        TenantProvisioner provisioner = resolveProvisioner(tenant.getIsolationMode());
        provisioner.decommission(tenant);

        Instant now = Instant.now();
        TenantEntity deleted = Objects.requireNonNull(transactionTemplate.execute(status -> {
            List<AdminBindingEntity> activeBindings = adminBindingRepository.findByTenantIdAndActiveTrue(tenant.getId());
            for (AdminBindingEntity binding : activeBindings) {
                binding.setActive(false);
            }
            if (!activeBindings.isEmpty()) {
                adminBindingRepository.saveAllAndFlush(activeBindings);
            }

            TenantEntity managed = tenantRepository.findById(tenant.getId())
                    .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenant.getId()));
            managed.setStatus(TenantStatus.DELETED);
            managed.setTombstoneAt(now);
            managed.setUpdatedAt(now);
            return tenantRepository.saveAndFlush(managed);
        }));

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor.issuer(),
                actor.subject(),
                deleted.getId(),
                "TENANT_DECOMMISSION_FINALIZE",
                "TENANT",
                deleted.getId().toString(),
                "DELETED",
                toJson(Map.of(
                        "slug", deleted.getSlug(),
                        "tombstoneAt", now.toString()
                ))
        ));
        return new FinalizeDecommissionResult(deleted, "DELETED", true);
    }

    private TenantProvisioner resolveProvisioner(IsolationMode mode) {
        TenantProvisioner provisioner = provisionersByMode.get(mode);
        if (provisioner == null) {
            throw new IllegalStateException("No TenantProvisioner registered for isolationMode=" + mode);
        }
        return provisioner;
    }

    private void requireGlobalAdmin(AdminPrincipal actor, String action, UUID tenantId, String operationId) {
        if (actor.role() != AdminRole.GLOBAL_ADMIN) {
            auditService.record(new AuditRecordCmd(
                    CorrelationIdFilter.currentCorrelationId(),
                    operationId,
                    actor.issuer(),
                    actor.subject(),
                    tenantId,
                    action,
                    "TENANT",
                    tenantId != null ? tenantId.toString() : null,
                    "DENIED",
                    "{\"reason\":\"global_admin_required\",\"role\":\"" + actor.role().name() + "\"}"
            ));
            throw new ForbiddenException("GLOBAL_ADMIN role is required for " + action);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    private String generateNextUnitId() {
        int nextNumber = 1001;
        for (TenantEntity existing : tenantRepository.findAll()) {
            String s = existing.getSlug();
            if (s != null && s.startsWith("dv-")) {
                String suffix = s.substring(3);
                if (suffix.matches("\\d{1,6}")) {
                    int parsed = Integer.parseInt(suffix);
                    if (parsed >= nextNumber) {
                        nextNumber = parsed + 1;
                    }
                }
            }
        }
        String candidate = "dv-" + nextNumber;
        while (tenantRepository.existsBySlug(candidate)) {
            nextNumber++;
            candidate = "dv-" + nextNumber;
        }
        return candidate;
    }

    private static void validateSlug(String slug) {
        if (!SLUG_PATTERN.matcher(slug).matches()) {
            throw new IllegalArgumentException(
                    "Invalid tenant slug '" + slug + "': must match ^[a-z0-9][a-z0-9-]{1,48}$"
            );
        }
        if (RESERVED_SLUGS.contains(slug)) {
            throw new IllegalArgumentException("Reserved tenant slug cannot be used: " + slug);
        }
    }

    private static String stripTrailingSlashes(String value) {
        if (value == null) {
            return "";
        }
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private static final Pattern HEX_COLOR_PATTERN = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Set<String> VALID_MFA_POLICIES = Set.of("DISABLED", "RISK_BASED", "REQUIRED_ALL", "OPTIONAL");

    public static String normalizeLogoUrl(String rawLogoUrl) {
        if (!StringUtils.hasText(rawLogoUrl)) {
            return null;
        }
        String trimmed = rawLogoUrl.trim();
        if (trimmed.length() > 512) {
            throw new IllegalArgumentException("logoUrl must not exceed 512 characters");
        }
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("javascript:") || lower.startsWith("data:")) {
            throw new IllegalArgumentException("logoUrl contains a forbidden scheme");
        }
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("/")) {
            throw new IllegalArgumentException("logoUrl must use https:// or a relative / path");
        }
        if (trimmed.startsWith("//") || trimmed.contains("\\")) {
            throw new IllegalArgumentException("logoUrl contains an unsafe path prefix");
        }
        return trimmed;
    }

    public static String normalizePrimaryColor(String rawColor) {
        if (!StringUtils.hasText(rawColor)) {
            return null;
        }
        String trimmed = rawColor.trim();
        if (!HEX_COLOR_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("primaryColor must be a valid 6-digit hex color (e.g. #1d4ed8)");
        }
        return trimmed.toLowerCase(java.util.Locale.ROOT);
    }

    public TenantEntity updateTenantBranding(AdminPrincipal actor, UUID tenantId, UpdateTenantBrandingCmd cmd) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(cmd, "cmd must not be null");

        boolean allowedRole = actor.role() == AdminRole.GLOBAL_ADMIN
                || (actor.role() == AdminRole.TENANT_ADMIN && tenantId.equals(actor.tenantId()));
        if (!allowedRole) {
            throw new ForbiddenException("Only Global Admin or the Enterprise Owner/Admin can update tenant branding");
        }
        if (StringUtils.hasText(cmd.mfaPolicy())) {
            throw new IllegalArgumentException(
                    "MFA policy changes are separated from branding; use PUT /api/v1/admin/tenants/{id}/mfa-policy with Step-Up MFA"
            );
        }

        TenantEntity existingBrandingTenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
        if (existingBrandingTenant.getStatus() != TenantStatus.ACTIVE) {
            throw new ConflictException("Cannot update branding for non-ACTIVE tenant (status=" + existingBrandingTenant.getStatus() + ")");
        }

        String normalizedLogo = normalizeLogoUrl(cmd.logoUrl());
        String normalizedColor = normalizePrimaryColor(cmd.primaryColor());

        final String finalLogo = normalizedLogo;
        final String finalColor = normalizedColor;
        TenantEntity saved = Objects.requireNonNull(transactionTemplate.execute(status -> {
            TenantEntity managed = tenantRepository.findById(tenantId)
                    .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
            managed.setLogoUrl(finalLogo);
            managed.setPrimaryColor(finalColor);
            managed.setUpdatedAt(Instant.now());
            return tenantRepository.saveAndFlush(managed);
        }));

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor.issuer(),
                actor.subject(),
                saved.getId(),
                "TENANT_BRANDING_UPDATE",
                "TENANT",
                saved.getId().toString(),
                "UPDATED",
                toJson(Map.of(
                        "slug", saved.getSlug(),
                        "hasLogoUrl", saved.getLogoUrl() != null,
                        "primaryColor", saved.getPrimaryColor() != null ? saved.getPrimaryColor() : ""
                ))
        ));
        return saved;
    }

    public MfaPolicyUpdateResult updateTenantMfaPolicy(AdminPrincipal actor, UUID tenantId, String rawMfaPolicy) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");

        boolean allowedRole = actor.role() == AdminRole.GLOBAL_ADMIN
                || actor.role() == AdminRole.SECURITY_APPROVER
                || (actor.role() == AdminRole.TENANT_ADMIN && tenantId.equals(actor.tenantId()));
        if (!allowedRole) {
            throw new ForbiddenException("Only Global Admin, Security Approver, or the Enterprise Owner/Admin can update tenant MFA policy");
        }

        // Enforce Step-Up MFA (LoA 2 + stricter 300s policy-change freshness window)
        stepUpMfaGuard.requireStepUp(actor, vn.company.sso.management.security.StepUpOperation.POLICY_CHANGE);

        if (!StringUtils.hasText(rawMfaPolicy)) {
            throw new IllegalArgumentException("mfaPolicy is required and must be one of DISABLED, RISK_BASED, REQUIRED_ALL, OPTIONAL");
        }
        String candidate = rawMfaPolicy.trim().toUpperCase(java.util.Locale.ROOT);
        if (!VALID_MFA_POLICIES.contains(candidate)) {
            throw new IllegalArgumentException("mfaPolicy must be one of DISABLED, RISK_BASED, REQUIRED_ALL, OPTIONAL");
        }

        TenantEntity existing = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
        if (existing.getStatus() != TenantStatus.ACTIVE) {
            throw new ConflictException("Cannot update MFA policy for non-ACTIVE tenant (status=" + existing.getStatus() + ")");
        }
        if ("platform".equalsIgnoreCase(existing.getSlug()) && !"REQUIRED_ALL".equals(candidate)) {
            throw new ForbiddenException("Platform realm minimum MFA policy (REQUIRED_ALL) cannot be downgraded");
        }

        String previousPolicy = existing.getMfaPolicy();
        TenantEntity saved = Objects.requireNonNull(transactionTemplate.execute(status -> {
            TenantEntity managed = tenantRepository.findById(tenantId)
                    .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
            managed.setMfaPolicy(candidate);
            managed.setUpdatedAt(Instant.now());
            return tenantRepository.saveAndFlush(managed);
        }));

        java.util.Set<String> protectedAdminSubjects = "DISABLED".equals(candidate)
                ? java.util.Set.of()
                : adminBindingRepository.findByTenantIdAndActiveTrue(tenantId)
                        .stream()
                        .map(vn.company.sso.management.security.AdminBindingEntity::getSubject)
                        .filter(StringUtils::hasText)
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor.issuer(),
                actor.subject(),
                saved.getId(),
                "TENANT_MFA_POLICY_UPDATE",
                "TENANT",
                saved.getId().toString(),
                "UPDATED",
                toJson(Map.of(
                        "slug", saved.getSlug(),
                        "previousMfaPolicy", previousPolicy != null ? previousPolicy : "",
                        "mfaPolicy", saved.getMfaPolicy(),
                        "protectedAdminCount", protectedAdminSubjects.size(),
                        "actorAcr", actor.acr() != null ? actor.acr() : ""
                ))
        ));
        return new MfaPolicyUpdateResult(saved, protectedAdminSubjects);
    }

    public record MfaPolicyUpdateResult(
            TenantEntity tenant,
            java.util.Set<String> protectedAdminSubjects
    ) {
    }

    private static String resolveInitialAdminUsername(String rawUsername, String normalizedEmail) {
        if (StringUtils.hasText(rawUsername)) {
            return rawUsername.trim();
        }
        int atIdx = normalizedEmail.indexOf('@');
        if (atIdx > 0) {
            String localPart = normalizedEmail.substring(0, atIdx).replaceAll("[^a-z0-9._-]", "");
            if (!localPart.isEmpty()) {
                return localPart;
            }
        }
        return "owner";
    }

    public record CreateTenantCmd(
            String slug,
            String displayName,
            IsolationMode isolationMode,
            String initialAdminUsername,
            String initialAdminEmail,
            String initialAdminFullName,
            String operationId
    ) {
        public CreateTenantCmd(
                String slug,
                String displayName,
                IsolationMode isolationMode,
                String initialAdminUsername,
                String initialAdminEmail,
                String operationId
        ) {
            this(slug, displayName, isolationMode, initialAdminUsername, initialAdminEmail, null, operationId);
        }
    }

    public record UpdateTenantCmd(
            String displayName,
            Boolean legalHold,
            Long expectedVersion,
            String slug
    ) {
        public UpdateTenantCmd(String displayName, Boolean legalHold, Long expectedVersion) {
            this(displayName, legalHold, expectedVersion, null);
        }
    }

    public record UpdateTenantBrandingCmd(
            String logoUrl,
            String primaryColor,
            String mfaPolicy
    ) {
    }

    public record TenantApprovalSubmission(
            TenantEntity tenant,
            ApprovalRequestEntity approvalRequest
    ) {
    }

    public record FinalizeDecommissionResult(
            TenantEntity tenant,
            String outcome,
            boolean finalized
    ) {
    }
}
