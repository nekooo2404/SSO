package vn.company.sso.management.entitlement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.entitlement.EntitlementDtos.AccessRequestView;
import vn.company.sso.management.entitlement.EntitlementDtos.AppAdminAssignment;
import vn.company.sso.management.entitlement.EntitlementDtos.CatalogFeature;
import vn.company.sso.management.entitlement.EntitlementDtos.CatalogModule;
import vn.company.sso.management.entitlement.EntitlementDtos.CommercialProfileSummary;
import vn.company.sso.management.entitlement.EntitlementDtos.CompanyOwnerSummary;
import vn.company.sso.management.entitlement.EntitlementDtos.CreateCoreHrmEmployeeRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.DecideAccessRequestBody;
import vn.company.sso.management.entitlement.EntitlementDtos.EmployeeGovernanceView;
import vn.company.sso.management.entitlement.EntitlementDtos.ProductCatalogResponse;
import vn.company.sso.management.entitlement.EntitlementDtos.ProvisionCompanyOwnerRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.SetTemporaryPasswordRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.SiloEntitlementSnapshotResponse;
import vn.company.sso.management.entitlement.EntitlementDtos.SiloUserEntitlementItem;
import vn.company.sso.management.entitlement.EntitlementDtos.SubmitAccessRequestCmd;
import vn.company.sso.management.entitlement.EntitlementDtos.TenantGovernanceOverview;
import vn.company.sso.management.entitlement.EntitlementDtos.TenantProductEntitlementView;
import vn.company.sso.management.entitlement.EntitlementDtos.UpdateCommercialProfileRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpdateCoreHrmEmployeeRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertProductCatalogRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertTenantEntitlementRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertUserGrantRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UserEffectiveGrantView;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.identity.IdentityLifecycle;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.IdentitySource;
import vn.company.sso.management.identity.IdentityStatus;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CompanyOwnerIdentityMatcher;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.security.GlobalAdminIdentityMatcher;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class TenantEntitlementService {

    private static final Logger log = LoggerFactory.getLogger(TenantEntitlementService.class);
    private static final TypeReference<List<CatalogModule>> MODULE_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final ProductCatalogRepository productCatalogRepository;
    private final TenantEntitlementRepository tenantEntitlementRepository;
    private final TenantAppAdminRepository tenantAppAdminRepository;
    private final UserAppGrantRepository userAppGrantRepository;
    private final AccessRequestRepository accessRequestRepository;
    private final TenantRepository tenantRepository;
    private final IdentityRecordRepository identityRecordRepository;
    private final AdminBindingRepository adminBindingRepository;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final IdentityLifecycle identityLifecycle;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final AtomicLong lastSnapshotVersion = new AtomicLong(0L);

    public TenantEntitlementService(
            ProductCatalogRepository productCatalogRepository,
            TenantEntitlementRepository tenantEntitlementRepository,
            TenantAppAdminRepository tenantAppAdminRepository,
            UserAppGrantRepository userAppGrantRepository,
            AccessRequestRepository accessRequestRepository,
            TenantRepository tenantRepository,
            IdentityRecordRepository identityRecordRepository,
            AdminBindingRepository adminBindingRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            IdentityLifecycle identityLifecycle,
            OutboxService outboxService,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.productCatalogRepository = Objects.requireNonNull(productCatalogRepository);
        this.tenantEntitlementRepository = Objects.requireNonNull(tenantEntitlementRepository);
        this.tenantAppAdminRepository = Objects.requireNonNull(tenantAppAdminRepository);
        this.userAppGrantRepository = Objects.requireNonNull(userAppGrantRepository);
        this.accessRequestRepository = Objects.requireNonNull(accessRequestRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.identityLifecycle = Objects.requireNonNull(identityLifecycle);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    // -------------------------------------------------------------------------
    // 1. Product Catalog
    // -------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ProductCatalogResponse> listCatalog(AdminPrincipal viewer) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        return productCatalogRepository.findAllByOrderByProductCodeAsc().stream()
                .map(this::toCatalogResponse)
                .toList();
    }

    @Transactional
    public ProductCatalogResponse upsertProduct(AdminPrincipal actor, UpsertProductCatalogRequest req) {
        requireGlobalAdmin(actor, null, "PRODUCT_CATALOG_UPSERT");
        String code = normalizeCode(req.productCode(), "productCode");
        if (!StringUtils.hasText(req.displayName())) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        List<CatalogModule> normalizedModules = normalizeCatalogModules(req.modules());
        String modulesJson = writeJson(normalizedModules);
        Instant now = Instant.now();

        ProductCatalogEntity entity = productCatalogRepository.findById(code)
                .map(existing -> {
                    existing.setDisplayName(req.displayName().trim());
                    existing.setDescription(req.description() != null ? req.description().trim() : null);
                    existing.setModulesJson(modulesJson);
                    if (req.active() != null) {
                        existing.setActive(req.active());
                    }
                    existing.setUpdatedAt(now);
                    return existing;
                })
                .orElseGet(() -> new ProductCatalogEntity(
                        code,
                        req.displayName().trim(),
                        req.description() != null ? req.description().trim() : null,
                        modulesJson,
                        req.active() == null || req.active(),
                        now,
                        now
                ));

        entity = productCatalogRepository.saveAndFlush(entity);
        recordAudit(actor, null, "PRODUCT_CATALOG_UPSERT", "PRODUCT", code, "SUCCESS",
                Map.of("productCode", code, "moduleCount", normalizedModules.size(), "active", entity.isActive()));
        return toCatalogResponse(entity);
    }

    // -------------------------------------------------------------------------
    // 2. Tenant Governance Overview
    // -------------------------------------------------------------------------

    @Transactional
    public TenantGovernanceOverview getTenantOverview(AdminPrincipal viewer, UUID tenantId) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        adminPrincipalResolver.assertCanAccessTenant(viewer, tenantId, "ENTITLEMENT_VIEW", null);
        TenantEntity tenant = loadTenant(tenantId);
        reconcilePendingTempPasswords(tenant, identityRecordRepository.findByTenantIdOrderByCreatedAtDesc(tenantId));
        return buildTenantOverview(tenant, visibilityFor(viewer));
    }

    /**
     * Internal/system-only overview (e.g. SSO session launcher & silo snapshots) that needs
     * full visibility of every tenant identity regardless of human-admin privacy boundaries.
     */
    @Transactional
    public TenantGovernanceOverview getTenantOverviewForSystem(UUID tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        TenantEntity tenant = loadTenant(tenantId);
        return buildTenantOverview(tenant, OverviewVisibility.SYSTEM_FULL);
    }

    // -------------------------------------------------------------------------
    // 3. Global Admin: Provision Company Owner (+ optional initial package)
    // -------------------------------------------------------------------------

    public TenantGovernanceOverview provisionCompanyOwner(
            AdminPrincipal actor,
            UUID tenantId,
            ProvisionCompanyOwnerRequest req
    ) {
        requireGlobalAdmin(actor, tenantId, "COMPANY_OWNER_PROVISION");
        TenantEntity tenant = loadActiveTenant(tenantId);

        String normalizedEmail = req.email().trim().toLowerCase(Locale.ROOT);
        Optional<IdentityRecordEntity> existingByEmail =
                identityRecordRepository.findByTenantIdAndEmailIgnoreCase(tenantId, normalizedEmail);
        String employeeCode = resolveOwnerEmployeeCode(tenantId, req.employeeCode(), existingByEmail.orElse(null));
        Optional<IdentityRecordEntity> existingIdentity = existingByEmail.isPresent()
                ? existingByEmail
                : (StringUtils.hasText(req.employeeCode())
                        ? identityRecordRepository.findByTenantIdAndEmployeeCode(tenantId, employeeCode)
                                .filter(id -> id.getEmail() != null && id.getEmail().equalsIgnoreCase(normalizedEmail))
                        : Optional.empty());

        IdentityRecordEntity ownerIdentity;
        if (existingIdentity.isPresent()) {
            IdentityRecordEntity existing = existingIdentity.get();
            String desiredFullName = (req.lastName().trim() + " " + req.firstName().trim()).trim();
            boolean profileChanged = existing.getIdentitySource() == IdentitySource.LOCAL
                    && (!normalizedEmail.equalsIgnoreCase(existing.getEmail())
                    || !desiredFullName.equals(existing.getFullName()));
            if (profileChanged) {
                existing = identityLifecycle.updateProfile(new IdentityLifecycle.UpdateProfileCmd(
                        actor,
                        tenant,
                        existing.getId(),
                        normalizedEmail,
                        req.firstName().trim(),
                        req.lastName().trim(),
                        null,
                        "COMPANY_OWNER_PROVISION",
                        "company_owner_updated"
                ));
            }
            ownerIdentity = StringUtils.hasText(req.temporaryPassword())
                    ? identityLifecycle.assignTemporaryPassword(actor, tenant, existing, req.temporaryPassword())
                    : existing;
        } else {
            ownerIdentity = identityLifecycle.provision(
                    new IdentityLifecycle.ProvisionCmd(
                            actor,
                            tenant,
                            employeeCode,
                            req.email(),
                            req.firstName(),
                            req.lastName(),
                            IdentitySource.LOCAL,
                            true,
                            "COMPANY_OWNER_PROVISION",
                            "company_owner_provisioned",
                            req.temporaryPassword()
                    )
            );
        }
        final IdentityRecordEntity finalOwnerIdentity = ownerIdentity;

        transactionTemplate.executeWithoutResult(tx -> {
            Instant now = Instant.now();
            List<AdminBindingEntity> existingBindings = adminBindingRepository.findByTenantIdAndActiveTrue(tenant.getId());
            for (AdminBindingEntity existing : existingBindings) {
                if (existing.isCompanyOwner() && !Objects.equals(existing.getSubject(), finalOwnerIdentity.getSubject())) {
                    existing.setCompanyOwner(false);
                    adminBindingRepository.save(existing);
                }
            }

            AdminBindingEntity ownerBinding = adminBindingRepository
                    .findByIssuerAndSubjectAndActiveTrue(finalOwnerIdentity.getIssuer(), finalOwnerIdentity.getSubject())
                    .orElseGet(() -> new AdminBindingEntity(
                            UUID.randomUUID(),
                            finalOwnerIdentity.getIssuer(),
                            finalOwnerIdentity.getSubject(),
                            finalOwnerIdentity.getEmail(),
                            AdminRole.TENANT_ADMIN,
                            tenant.getId(),
                            true,
                            now
                    ));
            ownerBinding.setCompanyOwner(true);
            ownerBinding.setActive(true);
            adminBindingRepository.saveAndFlush(ownerBinding);
        });

        if (req.initialEntitlements() != null) {
            for (UpsertTenantEntitlementRequest entReq : req.initialEntitlements()) {
                if (entReq != null && StringUtils.hasText(entReq.productCode())) {
                    upsertTenantEntitlement(actor, tenantId, entReq.productCode(), entReq);
                }
            }
        }

        return getTenantOverview(actor, tenantId);
    }

    private String resolveOwnerEmployeeCode(
            UUID tenantId,
            String requestedCode,
            IdentityRecordEntity existingByEmail
    ) {
        if (existingByEmail != null && StringUtils.hasText(existingByEmail.getEmployeeCode())) {
            return existingByEmail.getEmployeeCode();
        }
        if (StringUtils.hasText(requestedCode)) {
            String trimmed = requestedCode.trim();
            if (identityRecordRepository.findByTenantIdAndEmployeeCode(tenantId, trimmed).isEmpty()) {
                return trimmed;
            }
        }
        for (int i = 1; i <= 99; i++) {
            String candidate = String.format("OWNER-%03d", i);
            if (identityRecordRepository.findByTenantIdAndEmployeeCode(tenantId, candidate).isEmpty()) {
                return candidate;
            }
        }
        return "OWNER-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    }

    // -------------------------------------------------------------------------
    // 4. Global Admin: Set Tenant Entitlement Ceiling (+ Auto 1-App <-> Multi-App)
    // -------------------------------------------------------------------------

    @Transactional
    public TenantGovernanceOverview upsertTenantEntitlement(
            AdminPrincipal actor,
            UUID tenantId,
            String pathProductCode,
            UpsertTenantEntitlementRequest req
    ) {
        requireGlobalAdmin(actor, tenantId, "TENANT_ENTITLEMENT_UPDATE");
        TenantEntity tenant = loadActiveTenant(tenantId);
        String productCode = normalizeCode(
                StringUtils.hasText(pathProductCode) ? pathProductCode : req.productCode(),
                "productCode"
        );
        ProductCatalogEntity product = productCatalogRepository.findById(productCode)
                .orElseThrow(() -> new NotFoundException("Product not found in catalog: " + productCode));

        List<CatalogModule> catalogModules = parseCatalogModules(product.getModulesJson());
        ValidatedScope validated = validateAgainstCatalog(catalogModules, req.enabledModules(), req.enabledFeatures());

        List<String> beforeEnabledCodes = tenantEntitlementRepository
                .findByTenantIdAndEnabledTrueOrderByProductCodeAsc(tenantId)
                .stream()
                .map(TenantEntitlementEntity::getProductCode)
                .toList();

        Instant now = Instant.now();
        TenantEntitlementEntity entity = tenantEntitlementRepository
                .findByTenantIdAndProductCode(tenantId, productCode)
                .map(existing -> {
                    existing.setEnabled(req.enabled());
                    existing.setEnabledModulesJson(writeJson(validated.modules()));
                    existing.setEnabledFeaturesJson(writeJson(validated.features()));
                    existing.setGrantedBySub(actor.subject());
                    existing.setUpdatedAt(now);
                    return existing;
                })
                .orElseGet(() -> new TenantEntitlementEntity(
                        UUID.randomUUID(),
                        tenantId,
                        productCode,
                        req.enabled(),
                        writeJson(validated.modules()),
                        writeJson(validated.features()),
                        actor.subject(),
                        now,
                        now
                ));
        entity = tenantEntitlementRepository.saveAndFlush(entity);

        List<String> afterEnabledCodes = tenantEntitlementRepository
                .findByTenantIdAndEnabledTrueOrderByProductCodeAsc(tenantId)
                .stream()
                .map(TenantEntitlementEntity::getProductCode)
                .toList();

        // Adaptive 1-App -> Multi-App transition: preserve Company Owner as auto-inherited App Admin
        // on the previous single app so ongoing operations never break until explicitly handed over.
        if (beforeEnabledCodes.size() == 1 && afterEnabledCodes.size() >= 2) {
            String previousProduct = beforeEnabledCodes.get(0);
            if (afterEnabledCodes.contains(previousProduct)
                    && tenantAppAdminRepository.findByTenantIdAndProductCodeAndActiveTrue(tenantId, previousProduct).isEmpty()) {
                findCompanyOwnerIdentity(tenantId).ifPresent(ownerIdentity -> {
                    TenantAppAdminEntity inherited = tenantAppAdminRepository
                            .findByTenantIdAndProductCodeAndIdentityId(tenantId, previousProduct, ownerIdentity.getId())
                            .map(existing -> {
                                existing.setActive(true);
                                existing.setAutoInherited(true);
                                existing.setGrantedBySub(actor.subject());
                                existing.setUpdatedAt(now);
                                return existing;
                            })
                            .orElseGet(() -> new TenantAppAdminEntity(
                                    UUID.randomUUID(),
                                    tenantId,
                                    previousProduct,
                                    ownerIdentity.getId(),
                                    true,
                                    true,
                                    actor.subject(),
                                    now,
                                    now
                            ));
                    tenantAppAdminRepository.saveAndFlush(inherited);
                    recordAudit(actor, tenantId, "APP_ADMIN_AUTO_INHERITED", "PRODUCT", previousProduct, "SUCCESS",
                            Map.of("productCode", previousProduct, "ownerIdentityId", ownerIdentity.getId().toString()));
                });
            }
        }

        // Emit entitlement snapshot event for every affected product so Silos converge immediately
        Set<String> productsToNotify = new LinkedHashSet<>(afterEnabledCodes);
        productsToNotify.add(productCode);
        for (String notifyCode : productsToNotify) {
            enqueueSiloSnapshotEvent(tenant, notifyCode, "TENANT_ENTITLEMENT_UPDATED", null);
        }

        GovernanceMode newMode = resolveGovernanceMode(afterEnabledCodes.size());
        recordAudit(actor, tenantId, "TENANT_ENTITLEMENT_UPDATE", "TENANT_ENTITLEMENT",
                tenantId + ":" + productCode, "SUCCESS",
                Map.of(
                        "productCode", productCode,
                        "enabled", entity.isEnabled(),
                        "enabledModules", validated.modules(),
                        "enabledFeatures", validated.features(),
                        "governanceMode", newMode.name(),
                        "activeProductCount", afterEnabledCodes.size()
                ));

        return buildTenantOverview(tenant, visibilityFor(actor));
    }

    // -------------------------------------------------------------------------
    // 5. Company Owner / Global Admin: Delegate App Admins per Product
    // -------------------------------------------------------------------------

    @Transactional
    public TenantGovernanceOverview setProductAppAdmins(
            AdminPrincipal actor,
            UUID tenantId,
            String rawProductCode,
            List<UUID> requestedIdentityIds
    ) {
        requireOwnerOrGlobalAdmin(actor, tenantId, "APP_ADMIN_DELEGATE");
        TenantEntity tenant = loadActiveTenant(tenantId);
        String productCode = normalizeCode(rawProductCode, "productCode");

        TenantEntitlementEntity entitlement = tenantEntitlementRepository
                .findByTenantIdAndProductCode(tenantId, productCode)
                .filter(TenantEntitlementEntity::isEnabled)
                .orElseThrow(() -> new ForbiddenException(
                        "ENTITLEMENT_CEILING_EXCEEDED: Product '" + productCode + "' is not enabled for tenant " + tenant.getSlug()
                ));

        List<AdminBindingEntity> activeGlobalAdmins = loadActiveGlobalAdmins();
        Set<UUID> targetIds = new LinkedHashSet<>();
        if (requestedIdentityIds != null) {
            for (UUID identityId : requestedIdentityIds) {
                if (identityId == null) {
                    continue;
                }
                IdentityRecordEntity identity = identityRecordRepository.findById(identityId)
                        .orElseThrow(() -> new NotFoundException("Identity not found: " + identityId));
                if (!Objects.equals(identity.getTenantId(), tenantId)) {
                    throw new ForbiddenException("Cross-tenant identity cannot be assigned as App Admin: " + identityId);
                }
                assertCanModifyTargetIdentity(actor, identity, "APP_ADMIN_DELEGATE", activeGlobalAdmins);
                if (identity.getStatus() != IdentityStatus.ACTIVE) {
                    throw new ConflictException("Only ACTIVE employees can be assigned as App Admin: " + identity.getEmployeeCode());
                }
                targetIds.add(identityId);
            }
        }

        Instant now = Instant.now();
        List<TenantAppAdminEntity> existingRows =
                tenantAppAdminRepository.findByTenantIdAndProductCode(tenantId, productCode);
        Map<UUID, TenantAppAdminEntity> byIdentity = new LinkedHashMap<>();
        for (TenantAppAdminEntity row : existingRows) {
            byIdentity.put(row.getIdentityId(), row);
            if (!targetIds.contains(row.getIdentityId()) && row.isActive()) {
                if (actor.role() != AdminRole.GLOBAL_ADMIN) {
                    IdentityRecordEntity existingIdentity = identityRecordRepository.findById(row.getIdentityId()).orElse(null);
                    if (GlobalAdminIdentityMatcher.isGlobalAdminIdentity(existingIdentity, activeGlobalAdmins)) {
                        // Preserve hidden platform Superadmin assignment untouched when a Company Owner updates normal App Admins
                        continue;
                    }
                }
                row.setActive(false);
                row.setAutoInherited(false);
                row.setUpdatedAt(now);
                tenantAppAdminRepository.save(row);
            }
        }

        for (UUID identityId : targetIds) {
            TenantAppAdminEntity row = byIdentity.get(identityId);
            if (row != null) {
                row.setActive(true);
                row.setAutoInherited(false);
                row.setGrantedBySub(actor.subject());
                row.setUpdatedAt(now);
                tenantAppAdminRepository.save(row);
            } else {
                tenantAppAdminRepository.save(new TenantAppAdminEntity(
                        UUID.randomUUID(),
                        tenantId,
                        productCode,
                        identityId,
                        true,
                        false,
                        actor.subject(),
                        now,
                        now
                ));
            }
        }
        tenantAppAdminRepository.flush();

        enqueueSiloSnapshotEvent(tenant, entitlement.getProductCode(), "APP_ADMIN_UPDATED", null);

        recordAudit(actor, tenantId, "APP_ADMIN_DELEGATE", "PRODUCT", productCode, "SUCCESS",
                Map.of("productCode", productCode,
                        "appAdminIdentityIds", targetIds.stream().map(UUID::toString).toList()));

        return buildTenantOverview(tenant, visibilityFor(actor));
    }

    // -------------------------------------------------------------------------
    // 6. Company Owner Core HRM Directory: Add / Update Employee + Initial Grants
    // -------------------------------------------------------------------------

    public EmployeeGovernanceView createCoreHrmEmployee(
            AdminPrincipal actor,
            UUID tenantId,
            CreateCoreHrmEmployeeRequest req
    ) {
        requireOwnerOrGlobalAdmin(actor, tenantId, "CORE_HRM_EMPLOYEE_CREATE");
        if (actor.isGlobal()) {
            recordAudit(actor, tenantId, "CORE_HRM_EMPLOYEE_CREATE", "IDENTITY", null, "DENIED",
                    Map.of("reason", "tenant_employee_private", "actorRole", actor.role().name()));
            throw new ForbiddenException(
                    "TENANT_EMPLOYEE_PRIVATE: Platform administrators can only provision Company Owners; internal company employees are managed exclusively by each Company Owner"
            );
        }
        TenantEntity tenant = loadActiveTenant(tenantId);

        // Pre-validate initial grants against Tenant Entitlement Ceiling BEFORE calling Keycloak
        if (req.initialGrants() != null) {
            for (UpsertUserGrantRequest grantReq : req.initialGrants()) {
                if (grantReq != null && grantReq.active()) {
                    validateGrantAgainstCeiling(tenant, grantReq);
                }
            }
        }

        IdentityRecordEntity saved = identityLifecycle.provision(new IdentityLifecycle.ProvisionCmd(
                actor,
                tenant,
                req.employeeCode(),
                req.email(),
                req.firstName(),
                req.lastName(),
                IdentitySource.LOCAL,
                false,
                "CORE_HRM_EMPLOYEE_CREATE",
                "core_hrm_employee_created",
                req.temporaryPassword()
        ));

        if (req.initialGrants() != null) {
            for (UpsertUserGrantRequest grantReq : req.initialGrants()) {
                if (grantReq != null && StringUtils.hasText(grantReq.productCode())) {
                    upsertUserAppGrant(actor, tenantId, saved.getId(), grantReq);
                }
            }
        }

        return getTenantOverview(actor, tenantId).employees().stream()
                .filter(e -> e.identityId().equals(saved.getId()))
                .findFirst()
                .orElseThrow();
    }

    public EmployeeGovernanceView updateCoreHrmEmployee(
            AdminPrincipal actor,
            UUID tenantId,
            UUID identityId,
            UpdateCoreHrmEmployeeRequest req
    ) {
        requireOwnerOrGlobalAdmin(actor, tenantId, "CORE_HRM_EMPLOYEE_UPDATE");
        TenantEntity tenant = loadActiveTenant(tenantId);
        IdentityRecordEntity target = identityRecordRepository.findById(identityId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + identityId));
        if (!Objects.equals(target.getTenantId(), tenant.getId())) {
            throw new ForbiddenException("Cross-tenant identity access denied");
        }
        assertCanModifyTargetIdentity(actor, target, "CORE_HRM_EMPLOYEE_UPDATE", loadActiveGlobalAdmins());

        identityLifecycle.updateProfile(new IdentityLifecycle.UpdateProfileCmd(
                actor,
                tenant,
                identityId,
                req.email(),
                req.firstName(),
                req.lastName(),
                null,
                "CORE_HRM_EMPLOYEE_UPDATE",
                "core_hrm_employee_updated"
        ));

        return getTenantOverview(actor, tenantId).employees().stream()
                .filter(e -> e.identityId().equals(identityId))
                .findFirst()
                .orElseThrow();
    }

    public TenantGovernanceOverview setEmployeeTemporaryPassword(
            AdminPrincipal actor,
            UUID tenantId,
            UUID identityId,
            SetTemporaryPasswordRequest req
    ) {
        requireOwnerOrGlobalAdmin(actor, tenantId, "EMPLOYEE_TEMP_PASSWORD_SET");
        TenantEntity tenant = loadActiveTenant(tenantId);
        IdentityRecordEntity target = identityRecordRepository.findById(identityId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + identityId));
        if (!Objects.equals(target.getTenantId(), tenant.getId())) {
            throw new ForbiddenException("Cross-tenant identity access denied");
        }
        List<AdminBindingEntity> activeGlobalAdmins = loadActiveGlobalAdmins();
        if (GlobalAdminIdentityMatcher.isGlobalAdminIdentity(target, activeGlobalAdmins)) {
            recordAudit(actor, tenantId, "EMPLOYEE_TEMP_PASSWORD_SET", "IDENTITY", target.getId().toString(), "DENIED",
                    Map.of("reason", "global_admin_target_forbidden", "employeeCode", target.getEmployeeCode()));
            throw new ForbiddenException("Cannot set a tenant temporary password on a platform Superadmin account");
        }
        assertCanModifyTargetIdentity(actor, target, "EMPLOYEE_TEMP_PASSWORD_SET", activeGlobalAdmins);
        identityLifecycle.assignTemporaryPassword(actor, tenant, target, req.temporaryPassword());
        return getTenantOverview(actor, tenantId);
    }

    // -------------------------------------------------------------------------
    // 7. Company Owner / Global Admin: User App/Module/Feature Grants (Ceiling-Enforced)
    // -------------------------------------------------------------------------

    @Transactional
    public TenantGovernanceOverview upsertUserAppGrant(
            AdminPrincipal actor,
            UUID tenantId,
            UUID identityId,
            UpsertUserGrantRequest req
    ) {
        requireOwnerOrGlobalAdmin(actor, tenantId, "USER_APP_GRANT_UPDATE");
        TenantEntity tenant = loadActiveTenant(tenantId);
        IdentityRecordEntity user = identityRecordRepository.findById(identityId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + identityId));
        if (!Objects.equals(user.getTenantId(), tenantId)) {
            throw new ForbiddenException("Cross-tenant identity access denied: " + identityId);
        }
        assertCanModifyTargetIdentity(actor, user, "USER_APP_GRANT_UPDATE", loadActiveGlobalAdmins());

        String productCode = normalizeCode(req.productCode(), "productCode");
        ValidatedScope validated;
        if (req.active()) {
            validated = validateGrantAgainstCeiling(tenant, req);
        } else {
            validated = new ValidatedScope(List.of(), List.of());
        }

        String normalizedRole = StringUtils.hasText(req.appRole())
                ? req.appRole().trim().toUpperCase(Locale.ROOT)
                : "EMPLOYEE";
        Instant now = Instant.now();

        UserAppGrantEntity entity = userAppGrantRepository
                .findByTenantIdAndIdentityIdAndProductCode(tenantId, identityId, productCode)
                .map(existing -> {
                    existing.setAppRole(normalizedRole);
                    existing.setGrantedModulesJson(writeJson(validated.modules()));
                    existing.setGrantedFeaturesJson(writeJson(validated.features()));
                    existing.setActive(req.active());
                    existing.setUpdatedBySub(actor.subject());
                    existing.setUpdatedAt(now);
                    return existing;
                })
                .orElseGet(() -> new UserAppGrantEntity(
                        UUID.randomUUID(),
                        tenantId,
                        identityId,
                        productCode,
                        normalizedRole,
                        writeJson(validated.modules()),
                        writeJson(validated.features()),
                        req.active(),
                        actor.subject(),
                        now,
                        now
                ));

        userAppGrantRepository.saveAndFlush(entity);

        enqueueSiloSnapshotEvent(tenant, productCode, "USER_ACCESS_UPDATED", user.getSubject());

        recordAudit(actor, tenantId, "USER_APP_GRANT_UPDATE", "USER_APP_GRANT",
                identityId + ":" + productCode, "SUCCESS",
                Map.of(
                        "identityId", identityId.toString(),
                        "productCode", productCode,
                        "appRole", normalizedRole,
                        "active", req.active(),
                        "grantedModules", validated.modules(),
                        "grantedFeatures", validated.features()
                ));

        return buildTenantOverview(tenant, visibilityFor(actor));
    }

    // -------------------------------------------------------------------------
    // 8. Silo Runtime Snapshot (called by QSystem/Apps via JWT + Vault HMAC)
    // -------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public SiloEntitlementSnapshotResponse getSiloEntitlementSnapshot(String tenantSlug, String rawProductCode) {
        if (!StringUtils.hasText(tenantSlug)) {
            throw new IllegalArgumentException("tenantSlug must not be blank");
        }
        String productCode = normalizeCode(rawProductCode, "productCode");
        TenantEntity tenant = tenantRepository.findBySlug(tenantSlug.trim())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantSlug));
        return buildSiloSnapshot(tenant, productCode);
    }

    // -------------------------------------------------------------------------
    // Internal Resolution & Ceiling Intersection Logic
    // -------------------------------------------------------------------------

    private enum OverviewVisibility {
        SYSTEM_FULL,
        GLOBAL_ADMIN_OWNERS_ONLY,
        TENANT_ADMIN_NO_GLOBAL_ADMINS
    }

    private OverviewVisibility visibilityFor(AdminPrincipal viewer) {
        return viewer != null && viewer.isGlobal()
                ? OverviewVisibility.GLOBAL_ADMIN_OWNERS_ONLY
                : OverviewVisibility.TENANT_ADMIN_NO_GLOBAL_ADMINS;
    }

    private TenantGovernanceOverview buildTenantOverview(TenantEntity tenant) {
        return buildTenantOverview(tenant, OverviewVisibility.SYSTEM_FULL);
    }

    private TenantGovernanceOverview buildTenantOverview(TenantEntity tenant, OverviewVisibility visibility) {
        UUID tenantId = tenant.getId();
        List<AdminBindingEntity> activeGlobalAdmins = loadActiveGlobalAdmins();
        List<AdminBindingEntity> tenantBindings = adminBindingRepository.findByTenantIdAndActiveTrue(tenantId);
        Map<String, ProductCatalogEntity> catalogMap = new LinkedHashMap<>();
        for (ProductCatalogEntity p : productCatalogRepository.findAllByOrderByProductCodeAsc()) {
            catalogMap.put(p.getProductCode(), p);
        }

        List<TenantEntitlementEntity> entitlementRows =
                tenantEntitlementRepository.findByTenantIdOrderByProductCodeAsc(tenantId);
        Map<String, TenantEntitlementEntity> entitlementByCode = new LinkedHashMap<>();
        List<String> enabledCodes = new ArrayList<>();
        for (TenantEntitlementEntity e : entitlementRows) {
            entitlementByCode.put(e.getProductCode(), e);
            if (e.isEnabled()) {
                enabledCodes.add(e.getProductCode());
            }
        }

        GovernanceMode mode = resolveGovernanceMode(enabledCodes.size());
        List<IdentityRecordEntity> identities = identityRecordRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
        Map<UUID, IdentityRecordEntity> identityById = new LinkedHashMap<>();
        List<IdentityRecordEntity> commercialIdentities = new ArrayList<>();
        List<IdentityRecordEntity> visibleIdentities = new ArrayList<>();
        Set<UUID> visibleIdentityIds = new LinkedHashSet<>();
        for (IdentityRecordEntity id : identities) {
            identityById.put(id.getId(), id);
            boolean isGlobalAdmin = GlobalAdminIdentityMatcher.isGlobalAdminIdentity(id, activeGlobalAdmins);
            if (visibility == OverviewVisibility.SYSTEM_FULL || !isGlobalAdmin) {
                commercialIdentities.add(id);
            }
            boolean isVisible = switch (visibility) {
                case SYSTEM_FULL -> true;
                case TENANT_ADMIN_NO_GLOBAL_ADMINS -> !isGlobalAdmin;
                case GLOBAL_ADMIN_OWNERS_ONLY -> CompanyOwnerIdentityMatcher.isCompanyOwnerIdentity(
                        id, tenantBindings, activeGlobalAdmins);
            };
            if (isVisible) {
                visibleIdentities.add(id);
                visibleIdentityIds.add(id.getId());
            }
        }

        CompanyOwnerSummary ownerSummary = resolveCompanyOwnerSummary(tenantId, identities);
        UUID ownerIdentityId = ownerSummary != null ? ownerSummary.identityId() : null;

        List<TenantAppAdminEntity> activeAdminRows =
                tenantAppAdminRepository.findByTenantIdAndActiveTrueOrderByProductCodeAscCreatedAtAsc(tenantId);
        Map<String, List<TenantAppAdminEntity>> adminsByProduct = new LinkedHashMap<>();
        for (TenantAppAdminEntity row : activeAdminRows) {
            adminsByProduct.computeIfAbsent(row.getProductCode(), k -> new ArrayList<>()).add(row);
        }

        // Compute effective App Admins per product
        Map<String, List<AppAdminAssignment>> effectiveAdminsByProduct = new LinkedHashMap<>();
        Map<UUID, List<String>> adminProductsByIdentity = new LinkedHashMap<>();
        List<TenantProductEntitlementView> entitlementViews = new ArrayList<>();

        for (TenantEntitlementEntity ent : entitlementRows) {
            String code = ent.getProductCode();
            ProductCatalogEntity cat = catalogMap.get(code);
            String displayName = cat != null ? cat.getDisplayName() : code;
            List<String> enabledModules = ent.isEnabled() ? parseStringList(ent.getEnabledModulesJson()) : List.of();
            List<String> enabledFeatures = ent.isEnabled() ? parseStringList(ent.getEnabledFeaturesJson()) : List.of();

            List<AppAdminAssignment> effectiveAdmins = computeEffectiveAppAdmins(
                    mode,
                    ent.isEnabled(),
                    ownerSummary,
                    adminsByProduct.getOrDefault(code, List.of()),
                    identityById
            );
            if (visibility == OverviewVisibility.TENANT_ADMIN_NO_GLOBAL_ADMINS) {
                effectiveAdmins = effectiveAdmins.stream()
                        .filter(adm -> {
                            IdentityRecordEntity admId = adm.identityId() != null ? identityById.get(adm.identityId()) : null;
                            return !GlobalAdminIdentityMatcher.isGlobalAdminIdentity(admId, activeGlobalAdmins);
                        })
                        .toList();
            } else if (visibility == OverviewVisibility.GLOBAL_ADMIN_OWNERS_ONLY) {
                effectiveAdmins = effectiveAdmins.stream()
                        .filter(adm -> adm.implicitSingleAppOwner()
                                || (adm.identityId() != null && visibleIdentityIds.contains(adm.identityId())))
                        .toList();
            }
            effectiveAdminsByProduct.put(code, effectiveAdmins);

            for (AppAdminAssignment adm : effectiveAdmins) {
                if (adm.identityId() != null) {
                    adminProductsByIdentity.computeIfAbsent(adm.identityId(), k -> new ArrayList<>()).add(code);
                }
            }

            entitlementViews.add(new TenantProductEntitlementView(
                    code,
                    displayName,
                    ent.isEnabled(),
                    enabledModules,
                    enabledFeatures,
                    effectiveAdmins,
                    ent.getVersion(),
                    ent.getUpdatedAt()
            ));
        }

        List<UserAppGrantEntity> allGrants = userAppGrantRepository.findByTenantIdAndActiveTrueOrderByProductCodeAsc(tenantId);
        Map<UUID, List<UserAppGrantEntity>> grantsByIdentity = new LinkedHashMap<>();
        for (UserAppGrantEntity g : allGrants) {
            grantsByIdentity.computeIfAbsent(g.getIdentityId(), k -> new ArrayList<>()).add(g);
        }

        List<EmployeeGovernanceView> employeeViews = new ArrayList<>();
        for (IdentityRecordEntity id : visibleIdentities) {
            boolean isOwner = ownerIdentityId != null && ownerIdentityId.equals(id.getId());
            boolean isGlobalAdmin = GlobalAdminIdentityMatcher.isGlobalAdminIdentity(id, activeGlobalAdmins);
            Set<String> adminProductSet = new LinkedHashSet<>(adminProductsByIdentity.getOrDefault(id.getId(), List.of()));
            if (isGlobalAdmin && id.getStatus() == IdentityStatus.ACTIVE) {
                adminProductSet.addAll(enabledCodes);
            }
            List<String> adminOf = new ArrayList<>(adminProductSet);
            List<UserAppGrantEntity> rawGrants = grantsByIdentity.getOrDefault(id.getId(), List.of());

            Map<String, UserEffectiveGrantView> grantViewByProduct = new LinkedHashMap<>();
            for (UserAppGrantEntity g : rawGrants) {
                TenantEntitlementEntity ent = entitlementByCode.get(g.getProductCode());
                List<String> ceilingModules = (ent != null && ent.isEnabled())
                        ? parseStringList(ent.getEnabledModulesJson())
                        : List.of();
                List<String> ceilingFeatures = (ent != null && ent.isEnabled())
                        ? parseStringList(ent.getEnabledFeaturesJson())
                        : List.of();
                List<String> grantedMods = parseStringList(g.getGrantedModulesJson());
                List<String> grantedFeats = parseStringList(g.getGrantedFeaturesJson());
                boolean isAppAdmin = adminOf.contains(g.getProductCode());

                List<String> effectiveMods = isAppAdmin ? ceilingModules : intersect(grantedMods, ceilingModules);
                List<String> effectiveFeats = isAppAdmin ? ceilingFeatures : intersect(grantedFeats, ceilingFeatures);

                grantViewByProduct.put(g.getProductCode(), new UserEffectiveGrantView(
                        g.getProductCode(),
                        isAppAdmin ? "DIRECTOR" : g.getAppRole(),
                        g.isActive() && ent != null && ent.isEnabled(),
                        grantedMods,
                        grantedFeats,
                        effectiveMods,
                        effectiveFeats,
                        isAppAdmin,
                        g.getUpdatedAt()
                ));
            }

            // Ensure App Admins always have a full-ceiling effective grant entry even without an explicit user_app_grants row
            for (String adminProduct : adminOf) {
                if (!grantViewByProduct.containsKey(adminProduct)) {
                    TenantEntitlementEntity ent = entitlementByCode.get(adminProduct);
                    if (ent != null && ent.isEnabled()) {
                        List<String> ceilingMods = parseStringList(ent.getEnabledModulesJson());
                        List<String> ceilingFeats = parseStringList(ent.getEnabledFeaturesJson());
                        grantViewByProduct.put(adminProduct, new UserEffectiveGrantView(
                                adminProduct,
                                "DIRECTOR",
                                true,
                                ceilingMods,
                                ceilingFeats,
                                ceilingMods,
                                ceilingFeats,
                                true,
                                ent.getUpdatedAt()
                        ));
                    }
                }
            }

            employeeViews.add(new EmployeeGovernanceView(
                    id.getId(),
                    id.getEmployeeCode(),
                    id.getIssuer(),
                    id.getSubject(),
                    id.getEmail(),
                    id.getFullName(),
                    id.getStatus(),
                    isOwner,
                    adminOf,
                    new ArrayList<>(grantViewByProduct.values()),
                    id.isTempPasswordPending(),
                    isGlobalAdmin
            ));
        }

        return new TenantGovernanceOverview(
                tenant.getId(),
                tenant.getSlug(),
                tenant.getDisplayName(),
                mode,
                enabledCodes.size(),
                mode == GovernanceMode.MULTI_APP_DELEGATED,
                buildCommercialSummary(tenant, commercialIdentities),
                ownerSummary,
                entitlementViews,
                employeeViews
        );
    }

    private void reconcilePendingTempPasswords(TenantEntity tenant, List<IdentityRecordEntity> identities) {
        if (tenant == null || !StringUtils.hasText(tenant.getSlug()) || identities == null) {
            return;
        }
        int checked = 0;
        for (IdentityRecordEntity id : identities) {
            if (!id.isTempPasswordPending() || !StringUtils.hasText(id.getSubject())) {
                continue;
            }
            if (++checked > 10) {
                break;
            }
            try {
                Optional<List<String>> reqActions =
                        identityLifecycle.fetchKeycloakRequiredActions(tenant.getSlug(), id.getSubject());
                if (reqActions.isPresent() && !reqActions.get().contains("UPDATE_PASSWORD")) {
                    id.setTempPasswordPending(false);
                    id.setUpdatedAt(Instant.now());
                    identityRecordRepository.save(id);
                }
            } catch (RuntimeException ignored) {
                // Keep current pending flag if Keycloak is transiently unreachable
            }
        }
    }

    private List<AdminBindingEntity> loadActiveGlobalAdmins() {
        List<AdminBindingEntity> bindings = adminBindingRepository.findByRoleAndActiveTrue(AdminRole.GLOBAL_ADMIN);
        return bindings != null ? bindings : List.of();
    }

    private void assertCanModifyTargetIdentity(
            AdminPrincipal actor,
            IdentityRecordEntity target,
            String action,
            List<AdminBindingEntity> activeGlobalAdmins
    ) {
        if (actor.isGlobal()) {
            List<AdminBindingEntity> tenantBindings =
                    adminBindingRepository.findByTenantIdAndActiveTrue(target.getTenantId());
            if (!CompanyOwnerIdentityMatcher.isCompanyOwnerIdentity(target, tenantBindings, activeGlobalAdmins)) {
                recordAudit(actor, target.getTenantId(), action, "IDENTITY", target.getId().toString(), "DENIED",
                        Map.of(
                                "reason", "tenant_employee_private",
                                "actorRole", actor.role().name(),
                                "employeeCode", target.getEmployeeCode()
                        ));
                throw new ForbiddenException(
                        "TENANT_EMPLOYEE_PRIVATE: Platform administrators can only manage Company Owner accounts; internal company employees are private to their Company Owner"
                );
            }
            return;
        }
        if (GlobalAdminIdentityMatcher.isGlobalAdminIdentity(target, activeGlobalAdmins)) {
            recordAudit(actor, target.getTenantId(), action, "IDENTITY", target.getId().toString(), "DENIED",
                    Map.of(
                            "reason", "global_admin_target_forbidden",
                            "actorRole", actor.role().name(),
                            "employeeCode", target.getEmployeeCode()
                    ));
            throw new ForbiddenException(
                    "GLOBAL_ADMIN_PROTECTED: Cannot perform " + action + " on a platform Superadmin account"
            );
        }
    }

    // -------------------------------------------------------------------------
    // 9. Commercial Guardrails & White-Label Profile
    // -------------------------------------------------------------------------

    @Transactional
    public TenantGovernanceOverview updateCommercialProfile(
            AdminPrincipal actor,
            UUID tenantId,
            UpdateCommercialProfileRequest req
    ) {
        requireGlobalAdmin(actor, tenantId, "TENANT_COMMERCIAL_UPDATE");
        TenantEntity tenant = loadActiveTenant(tenantId);

        if (req.seatLimit() != null && req.seatLimit() < 1) {
            throw new IllegalArgumentException("seatLimit must be >= 1 when specified");
        }
        tenant.setSeatLimit(req.seatLimit());
        tenant.setExpiresAt(req.expiresAt());
        if (req.gracePeriodDays() != null) {
            if (req.gracePeriodDays() < 1 || req.gracePeriodDays() > 90) {
                throw new IllegalArgumentException("gracePeriodDays must be between 1 and 90");
            }
            tenant.setGracePeriodDays(req.gracePeriodDays());
        }
        if (req.allowedEmailDomains() != null) {
            List<String> normalizedDomains = req.allowedEmailDomains().stream()
                    .filter(StringUtils::hasText)
                    .map(d -> d.trim().toLowerCase(Locale.ROOT).replaceFirst("^@", ""))
                    .distinct()
                    .toList();
            tenant.setAllowedEmailDomains(normalizedDomains.isEmpty() ? null : writeJson(normalizedDomains));
        }
        tenant.setLogoUrl(vn.company.sso.management.tenant.TenantService.normalizeLogoUrl(req.logoUrl()));
        tenant.setPrimaryColor(vn.company.sso.management.tenant.TenantService.normalizePrimaryColor(req.primaryColor()));
        tenant.setUpdatedAt(Instant.now());
        tenant = tenantRepository.saveAndFlush(tenant);

        // Push updated commercial & branding snapshot to all active products of this tenant
        broadcastTenantSnapshotUpdate(tenant);

        recordAudit(actor, tenantId, "TENANT_COMMERCIAL_UPDATE", "TENANT", tenantId.toString(), "SUCCESS",
                Map.of(
                        "seatLimit", req.seatLimit() != null ? req.seatLimit() : "unlimited",
                        "expiresAt", req.expiresAt() != null ? req.expiresAt().toString() : "none",
                        "gracePeriodDays", tenant.getGracePeriodDays()
                ));
        return buildTenantOverview(tenant, visibilityFor(actor));
    }

    public CommercialProfileSummary buildCommercialSummary(
            TenantEntity tenant,
            List<IdentityRecordEntity> identities
    ) {
        long activeSeats = identities.stream().filter(i -> i.getStatus() == IdentityStatus.ACTIVE).count();
        Integer seatLimit = tenant.getSeatLimit();
        boolean seatWarning = seatLimit != null && seatLimit > 0 && (activeSeats * 100L) >= (seatLimit * 85L);

        Instant now = Instant.now();
        Instant expiresAt = tenant.getExpiresAt();
        int graceDays = tenant.getGracePeriodDays() > 0 ? tenant.getGracePeriodDays() : 7;
        Instant graceEndsAt = expiresAt != null ? expiresAt.plusSeconds((long) graceDays * 86_400L) : null;

        String commercialStatus = "ACTIVE";
        if (expiresAt != null && now.isAfter(expiresAt)) {
            commercialStatus = (graceEndsAt != null && now.isBefore(graceEndsAt))
                    ? "GRACE_PERIOD"
                    : "READ_ONLY";
        }

        return new CommercialProfileSummary(
                commercialStatus,
                seatLimit,
                activeSeats,
                seatWarning,
                expiresAt,
                graceDays,
                graceEndsAt,
                identityLifecycle.parseAllowedDomains(tenant.getAllowedEmailDomains()),
                tenant.getLogoUrl(),
                tenant.getPrimaryColor()
        );
    }

    // -------------------------------------------------------------------------
    // 10. Guided Access Requests (2-tier routing: User->Owner/AppAdmin, Owner->GlobalAdmin)
    // -------------------------------------------------------------------------

    @Transactional
    public AccessRequestView submitSiloAccessRequest(SubmitAccessRequestCmd cmd) {
        TenantEntity tenant = tenantRepository.findBySlug(cmd.tenantSlug().trim())
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + cmd.tenantSlug()));
        String productCode = normalizeCode(cmd.productCode(), "productCode");
        String moduleCode = StringUtils.hasText(cmd.moduleCode()) ? cmd.moduleCode().trim().toLowerCase(Locale.ROOT) : null;
        String featureCode = StringUtils.hasText(cmd.featureCode()) ? cmd.featureCode().trim().toLowerCase(Locale.ROOT) : null;
        String email = cmd.requesterEmail().trim().toLowerCase(Locale.ROOT);

        List<IdentityRecordEntity> identities = identityRecordRepository.findByTenantIdOrderByCreatedAtDesc(tenant.getId());
        IdentityRecordEntity requester = identities.stream()
                .filter(i -> email.equalsIgnoreCase(i.getEmail()))
                .findFirst()
                .orElse(null);

        CompanyOwnerSummary owner = resolveCompanyOwnerSummary(tenant.getId(), identities);
        boolean requesterIsOwner = owner != null && email.equalsIgnoreCase(owner.email());

        Optional<TenantEntitlementEntity> entOpt =
                tenantEntitlementRepository.findByTenantIdAndProductCode(tenant.getId(), productCode);
        boolean moduleEntitled = entOpt.isPresent()
                && entOpt.get().isEnabled()
                && (moduleCode == null || parseStringList(entOpt.get().getEnabledModulesJson()).contains(moduleCode))
                && (featureCode == null || parseStringList(entOpt.get().getEnabledFeaturesJson()).contains(featureCode));

        String scope;
        if (moduleEntitled) {
            scope = "USER_FEATURE_ACCESS";
        } else if (requesterIsOwner) {
            scope = "TENANT_PACKAGE_UPGRADE";
        } else {
            throw new ForbiddenException(
                    "CONTACT_COMPANY_OWNER: Module/feature is not included in your enterprise package; please contact your Company Owner"
            );
        }

        Instant now = Instant.now();
        AccessRequestEntity saved = accessRequestRepository.saveAndFlush(new AccessRequestEntity(
                UUID.randomUUID(),
                tenant.getId(),
                scope,
                requester != null ? requester.getId() : null,
                email,
                StringUtils.hasText(cmd.requesterName()) ? cmd.requesterName().trim() : (requester != null ? requester.getFullName() : email),
                productCode,
                moduleCode,
                featureCode,
                StringUtils.hasText(cmd.reason()) ? cmd.reason().trim() : null,
                "PENDING",
                now,
                now
        ));

        return toAccessRequestView(saved, tenant.getSlug());
    }

    @Transactional(readOnly = true)
    public List<AccessRequestView> listAccessRequests(AdminPrincipal viewer, UUID requestedTenantId) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        Map<UUID, String> slugById = new LinkedHashMap<>();
        for (TenantEntity t : tenantRepository.findAll()) {
            slugById.put(t.getId(), t.getSlug());
        }

        List<AccessRequestEntity> rows;
        if (viewer.isGlobal()) {
            List<AccessRequestEntity> allRows = requestedTenantId != null
                    ? accessRequestRepository.findByTenantIdOrderByCreatedAtDesc(requestedTenantId)
                    : accessRequestRepository.findAllByOrderByCreatedAtDesc();
            rows = allRows.stream()
                    .filter(r -> "TENANT_PACKAGE_UPGRADE".equals(r.getRequestScope()))
                    .toList();
        } else {
            UUID scopedTenant = requestedTenantId != null ? requestedTenantId : viewer.tenantId();
            adminPrincipalResolver.assertCanAccessTenant(viewer, scopedTenant, "ACCESS_REQUEST_LIST", null);
            rows = accessRequestRepository.findByTenantIdOrderByCreatedAtDesc(scopedTenant).stream()
                    .filter(r -> "USER_FEATURE_ACCESS".equals(r.getRequestScope()))
                    .toList();
        }
        return rows.stream()
                .map(r -> toAccessRequestView(r, slugById.getOrDefault(r.getTenantId(), "")))
                .toList();
    }

    @Transactional
    public AccessRequestView decideAccessRequest(
            AdminPrincipal actor,
            UUID requestId,
            DecideAccessRequestBody body
    ) {
        Objects.requireNonNull(actor, "actor must not be null");
        AccessRequestEntity req = accessRequestRepository.findById(requestId)
                .orElseThrow(() -> new NotFoundException("Access request not found: " + requestId));

        // Enforce authorization BEFORE checking status to prevent cross-tenant IDOR status oracle
        if ("TENANT_PACKAGE_UPGRADE".equals(req.getRequestScope())) {
            requireGlobalAdmin(actor, req.getTenantId(), "ACCESS_REQUEST_DECIDE");
        } else {
            if (actor.isGlobal()) {
                recordAudit(actor, req.getTenantId(), "ACCESS_REQUEST_DECIDE", "ACCESS_REQUEST", req.getId().toString(),
                        "DENIED", Map.of("reason", "tenant_employee_private", "role", actor.role().name()));
                throw new ForbiddenException("TENANT_EMPLOYEE_PRIVATE: Internal employee access requests are managed exclusively by the Company Owner");
            }
            requireOwnerOrGlobalAdmin(actor, req.getTenantId(), "ACCESS_REQUEST_DECIDE");
        }

        if (!"PENDING".equals(req.getStatus())) {
            throw new ConflictException("Access request is already " + req.getStatus());
        }

        TenantEntity tenant = loadActiveTenant(req.getTenantId());

        if (body.approve()) {
            if ("TENANT_PACKAGE_UPGRADE".equals(req.getRequestScope())) {
                TenantEntitlementEntity existing = tenantEntitlementRepository
                        .findByTenantIdAndProductCode(tenant.getId(), req.getProductCode())
                        .orElse(null);
                Set<String> mods = new LinkedHashSet<>(existing != null && existing.isEnabled()
                        ? parseStringList(existing.getEnabledModulesJson())
                        : List.of());
                Set<String> feats = new LinkedHashSet<>(existing != null && existing.isEnabled()
                        ? parseStringList(existing.getEnabledFeaturesJson())
                        : List.of());
                if (StringUtils.hasText(req.getModuleCode())) {
                    mods.add(req.getModuleCode());
                }
                if (StringUtils.hasText(req.getFeatureCode())) {
                    feats.add(req.getFeatureCode());
                }
                upsertTenantEntitlement(actor, tenant.getId(), req.getProductCode(), new UpsertTenantEntitlementRequest(
                        req.getProductCode(),
                        true,
                        new ArrayList<>(mods),
                        new ArrayList<>(feats)
                ));
            } else if (req.getRequesterIdentityId() != null) {
                UserAppGrantEntity existing = userAppGrantRepository
                        .findByTenantIdAndIdentityIdAndProductCode(tenant.getId(), req.getRequesterIdentityId(), req.getProductCode())
                        .orElse(null);
                Set<String> mods = new LinkedHashSet<>(existing != null && existing.isActive()
                        ? parseStringList(existing.getGrantedModulesJson())
                        : List.of());
                Set<String> feats = new LinkedHashSet<>(existing != null && existing.isActive()
                        ? parseStringList(existing.getGrantedFeaturesJson())
                        : List.of());
                if (StringUtils.hasText(req.getModuleCode())) {
                    mods.add(req.getModuleCode());
                }
                if (StringUtils.hasText(req.getFeatureCode())) {
                    feats.add(req.getFeatureCode());
                }
                upsertUserAppGrant(actor, tenant.getId(), req.getRequesterIdentityId(), new UpsertUserGrantRequest(
                        req.getProductCode(),
                        existing != null ? existing.getAppRole() : "EMPLOYEE",
                        true,
                        new ArrayList<>(mods),
                        new ArrayList<>(feats)
                ));
            }
            req.setStatus("APPROVED");
        } else {
            req.setStatus("REJECTED");
        }

        req.setDecidedBySub(actor.subject());
        req.setDecisionNote(StringUtils.hasText(body.decisionNote()) ? body.decisionNote().trim() : null);
        req.setUpdatedAt(Instant.now());
        req = accessRequestRepository.saveAndFlush(req);

        recordAudit(actor, tenant.getId(), "ACCESS_REQUEST_" + req.getStatus(), "ACCESS_REQUEST", req.getId().toString(), "SUCCESS",
                Map.of("productCode", req.getProductCode(),
                        "moduleCode", req.getModuleCode() != null ? req.getModuleCode() : "",
                        "featureCode", req.getFeatureCode() != null ? req.getFeatureCode() : ""));
        return toAccessRequestView(req, tenant.getSlug());
    }

    private AccessRequestView toAccessRequestView(AccessRequestEntity e, String tenantSlug) {
        return new AccessRequestView(
                e.getId(),
                e.getTenantId(),
                tenantSlug,
                e.getRequestScope(),
                e.getRequesterIdentityId(),
                e.getRequesterEmail(),
                e.getRequesterName(),
                e.getProductCode(),
                e.getModuleCode(),
                e.getFeatureCode(),
                e.getReason(),
                e.getStatus(),
                e.getDecidedBySub(),
                e.getDecisionNote(),
                e.getCreatedAt(),
                e.getUpdatedAt()
        );
    }

    private SiloEntitlementSnapshotResponse buildSiloSnapshot(TenantEntity tenant, String productCode) {
        TenantGovernanceOverview overview = buildTenantOverview(tenant);
        TenantProductEntitlementView productView = overview.entitlements().stream()
                .filter(e -> e.productCode().equals(productCode))
                .findFirst()
                .orElse(null);

        boolean productEnabled = productView != null && productView.enabled();
        List<String> enabledModules = productEnabled ? productView.enabledModules() : List.of();
        List<String> enabledFeatures = productEnabled ? productView.enabledFeatures() : List.of();
        List<AppAdminAssignment> effectiveAdmins = productEnabled ? productView.appAdmins() : List.of();

        List<SiloUserEntitlementItem> users = new ArrayList<>();
        for (EmployeeGovernanceView emp : overview.employees()) {
            UserEffectiveGrantView grant = emp.grants().stream()
                    .filter(g -> g.productCode().equals(productCode))
                    .findFirst()
                    .orElse(null);
            boolean isAppAdmin = emp.adminOfProducts().contains(productCode);
            if (!productEnabled) {
                users.add(new SiloUserEntitlementItem(
                        emp.issuer(),
                        emp.subject(),
                        emp.employeeCode(),
                        emp.email(),
                        emp.fullName(),
                        emp.status().name(),
                        emp.companyOwner(),
                        false,
                        "EMPLOYEE",
                        List.of(),
                        List.of()
                ));
            } else if (isAppAdmin) {
                users.add(new SiloUserEntitlementItem(
                        emp.issuer(),
                        emp.subject(),
                        emp.employeeCode(),
                        emp.email(),
                        emp.fullName(),
                        emp.status().name(),
                        emp.companyOwner(),
                        true,
                        "DIRECTOR",
                        enabledModules,
                        enabledFeatures
                ));
            } else if (grant != null && grant.active()) {
                users.add(new SiloUserEntitlementItem(
                        emp.issuer(),
                        emp.subject(),
                        emp.employeeCode(),
                        emp.email(),
                        emp.fullName(),
                        emp.status().name(),
                        emp.companyOwner(),
                        false,
                        grant.appRole(),
                        grant.effectiveModules(),
                        grant.effectiveFeatures()
                ));
            } else {
                users.add(new SiloUserEntitlementItem(
                        emp.issuer(),
                        emp.subject(),
                        emp.employeeCode(),
                        emp.email(),
                        emp.fullName(),
                        emp.status().name(),
                        emp.companyOwner(),
                        false,
                        "EMPLOYEE",
                        List.of(),
                        List.of()
                ));
            }
        }

        return new SiloEntitlementSnapshotResponse(
                tenant.getId(),
                tenant.getSlug(),
                productCode,
                overview.governanceMode(),
                overview.activeProductCount(),
                productEnabled,
                enabledModules,
                enabledFeatures,
                overview.commercial(),
                overview.companyOwner(),
                effectiveAdmins,
                users,
                Instant.now()
        );
    }

    private List<AppAdminAssignment> computeEffectiveAppAdmins(
            GovernanceMode mode,
            boolean productEnabled,
            CompanyOwnerSummary ownerSummary,
            List<TenantAppAdminEntity> explicitRows,
            Map<UUID, IdentityRecordEntity> identityById
    ) {
        if (!productEnabled) {
            return List.of();
        }
        List<AppAdminAssignment> result = new ArrayList<>();
        Set<UUID> seenIdentityIds = new LinkedHashSet<>();

        for (TenantAppAdminEntity row : explicitRows) {
            IdentityRecordEntity id = identityById.get(row.getIdentityId());
            if (id != null && id.getStatus() == IdentityStatus.ACTIVE) {
                seenIdentityIds.add(id.getId());
                result.add(new AppAdminAssignment(
                        id.getId(),
                        id.getEmployeeCode(),
                        id.getIssuer(),
                        id.getSubject(),
                        id.getEmail(),
                        id.getFullName(),
                        row.isAutoInherited(),
                        false
                ));
            }
        }

        // In SINGLE_APP_OWNER mode, Company Owner is ALWAYS implicitly the direct App Owner/Admin
        if (mode == GovernanceMode.SINGLE_APP_OWNER
                && ownerSummary != null
                && (ownerSummary.identityId() == null || !seenIdentityIds.contains(ownerSummary.identityId()))) {
            result.add(0, new AppAdminAssignment(
                    ownerSummary.identityId(),
                    ownerSummary.employeeCode(),
                    ownerSummary.issuer(),
                    ownerSummary.subject(),
                    ownerSummary.email(),
                    ownerSummary.fullName(),
                    false,
                    true
            ));
        }

        return result;
    }

    private CompanyOwnerSummary resolveCompanyOwnerSummary(UUID tenantId, List<IdentityRecordEntity> identities) {
        List<AdminBindingEntity> bindings = adminBindingRepository.findByTenantIdAndActiveTrue(tenantId);
        AdminBindingEntity chosen = bindings.stream()
                .filter(AdminBindingEntity::isCompanyOwner)
                .findFirst()
                .orElseGet(() -> bindings.stream()
                        .filter(b -> b.getRole() == AdminRole.TENANT_ADMIN)
                        .findFirst()
                        .orElse(null));
        if (chosen == null) {
            return null;
        }
        IdentityRecordEntity matched = identities.stream()
                .filter(i -> Objects.equals(i.getIssuer(), chosen.getIssuer())
                        && Objects.equals(i.getSubject(), chosen.getSubject()))
                .findFirst()
                .orElse(null);

        return new CompanyOwnerSummary(
                chosen.getId(),
                matched != null ? matched.getId() : null,
                matched != null ? matched.getEmployeeCode() : null,
                chosen.getIssuer(),
                chosen.getSubject(),
                chosen.getEmail(),
                matched != null ? matched.getFullName() : chosen.getEmail(),
                chosen.isCompanyOwner(),
                matched != null && matched.isTempPasswordPending()
        );
    }

    private Optional<IdentityRecordEntity> findCompanyOwnerIdentity(UUID tenantId) {
        List<IdentityRecordEntity> identities = identityRecordRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
        CompanyOwnerSummary owner = resolveCompanyOwnerSummary(tenantId, identities);
        if (owner == null || owner.identityId() == null) {
            return Optional.empty();
        }
        return identities.stream().filter(i -> i.getId().equals(owner.identityId())).findFirst();
    }

    @Transactional
    public void broadcastTenantSnapshotUpdate(TenantEntity tenant) {
        Objects.requireNonNull(tenant, "tenant must not be null");
        List<TenantEntitlementEntity> activeEnts =
                tenantEntitlementRepository.findByTenantIdAndEnabledTrueOrderByProductCodeAsc(tenant.getId());
        for (TenantEntitlementEntity ent : activeEnts) {
            enqueueSiloSnapshotEvent(tenant, ent.getProductCode(), "TENANT_ENTITLEMENT_UPDATED", null);
        }
    }

    private void enqueueSiloSnapshotEvent(TenantEntity tenant, String productCode, String eventType, String subject) {
        SiloEntitlementSnapshotResponse snapshot = buildSiloSnapshot(tenant, productCode);
        Map<String, Object> payload = objectMapper.convertValue(snapshot, new TypeReference<>() {});
        payload.put("eventType", eventType);
        long nowMs = Instant.now().toEpochMilli();
        long version = lastSnapshotVersion.updateAndGet(prev -> Math.max(nowMs, prev + 1L));
        outboxService.enqueueEvent(
                tenant.getId(),
                tenant.getSlug(),
                tenant.getIssuerUrl(),
                subject,
                eventType,
                version,
                payload
        );
    }

    private ValidatedScope validateAgainstCatalog(
            List<CatalogModule> catalogModules,
            List<String> requestedModules,
            List<String> requestedFeatures
    ) {
        Map<String, CatalogModule> moduleByCode = new LinkedHashMap<>();
        Map<String, String> featureToModule = new LinkedHashMap<>();
        for (CatalogModule m : catalogModules) {
            if (!StringUtils.hasText(m.code())) {
                continue;
            }
            String normModCode = m.code().trim().toLowerCase(Locale.ROOT);
            moduleByCode.put(normModCode, m);
            if (m.features() != null) {
                for (CatalogFeature f : m.features()) {
                    if (StringUtils.hasText(f.code())) {
                        featureToModule.put(f.code().trim().toLowerCase(Locale.ROOT), normModCode);
                    }
                }
            }
        }

        Set<String> enabledModules = new LinkedHashSet<>();
        if (requestedModules != null) {
            for (String raw : requestedModules) {
                if (!StringUtils.hasText(raw)) {
                    continue;
                }
                String code = raw.trim().toLowerCase(Locale.ROOT);
                if (!moduleByCode.containsKey(code)) {
                    throw new IllegalArgumentException("Unknown module code: " + code);
                }
                enabledModules.add(code);
            }
        }

        Set<String> enabledFeatures = new LinkedHashSet<>();
        if (requestedFeatures != null) {
            for (String raw : requestedFeatures) {
                if (!StringUtils.hasText(raw)) {
                    continue;
                }
                String fCode = raw.trim().toLowerCase(Locale.ROOT);
                String parentModule = featureToModule.get(fCode);
                if (parentModule == null) {
                    throw new IllegalArgumentException("Unknown feature code: " + fCode);
                }
                enabledModules.add(parentModule);
                enabledFeatures.add(fCode);
            }
        }

        // If modules were selected without explicit feature granularity, enable all features of those modules
        if ((requestedFeatures == null || requestedFeatures.isEmpty()) && !enabledModules.isEmpty()) {
            for (String modCode : enabledModules) {
                CatalogModule mod = moduleByCode.get(modCode);
                if (mod != null && mod.features() != null) {
                    for (CatalogFeature f : mod.features()) {
                        if (StringUtils.hasText(f.code())) {
                            enabledFeatures.add(f.code().trim().toLowerCase(Locale.ROOT));
                        }
                    }
                }
            }
        }

        return new ValidatedScope(new ArrayList<>(enabledModules), new ArrayList<>(enabledFeatures));
    }

    private ValidatedScope validateGrantAgainstCeiling(TenantEntity tenant, UpsertUserGrantRequest req) {
        String productCode = normalizeCode(req.productCode(), "productCode");
        TenantEntitlementEntity entitlement = tenantEntitlementRepository
                .findByTenantIdAndProductCode(tenant.getId(), productCode)
                .filter(TenantEntitlementEntity::isEnabled)
                .orElseThrow(() -> new ForbiddenException(
                        "ENTITLEMENT_CEILING_EXCEEDED: Product '" + productCode + "' is not enabled for tenant " + tenant.getSlug()
                ));

        Set<String> allowedModules = parseStringList(entitlement.getEnabledModulesJson()).stream()
                .filter(StringUtils::hasText)
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Set<String> allowedFeatures = parseStringList(entitlement.getEnabledFeaturesJson()).stream()
                .filter(StringUtils::hasText)
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));

        Set<String> grantedModules = new LinkedHashSet<>();
        if (req.grantedModules() != null) {
            for (String raw : req.grantedModules()) {
                if (!StringUtils.hasText(raw)) {
                    continue;
                }
                String code = raw.trim().toLowerCase(Locale.ROOT);
                if (!allowedModules.contains(code)) {
                    throw new ForbiddenException(
                            "ENTITLEMENT_CEILING_EXCEEDED: Module '" + code + "' is not enabled for tenant " + tenant.getSlug()
                    );
                }
                grantedModules.add(code);
            }
        }

        Set<String> grantedFeatures = new LinkedHashSet<>();
        if (req.grantedFeatures() != null) {
            for (String raw : req.grantedFeatures()) {
                if (!StringUtils.hasText(raw)) {
                    continue;
                }
                String code = raw.trim().toLowerCase(Locale.ROOT);
                if (!allowedFeatures.contains(code)) {
                    throw new ForbiddenException(
                            "ENTITLEMENT_CEILING_EXCEEDED: Feature '" + code + "' is not enabled for tenant " + tenant.getSlug()
                    );
                }
                grantedFeatures.add(code);
                int dotIdx = code.indexOf('.');
                if (dotIdx > 0) {
                    String prefix = code.substring(0, dotIdx);
                    if (allowedModules.contains(prefix)) {
                        grantedModules.add(prefix);
                    }
                }
            }
        }

        // If only modules were selected, grant all tenant-allowed features belonging to those modules
        if ((req.grantedFeatures() == null || req.grantedFeatures().isEmpty()) && !grantedModules.isEmpty()) {
            for (String feat : allowedFeatures) {
                int dotIdx = feat.indexOf('.');
                String prefix = dotIdx > 0 ? feat.substring(0, dotIdx) : feat;
                if (grantedModules.contains(prefix)) {
                    grantedFeatures.add(feat);
                }
            }
        }

        return new ValidatedScope(new ArrayList<>(grantedModules), new ArrayList<>(grantedFeatures));
    }

    static GovernanceMode resolveGovernanceMode(int activeProductCount) {
        if (activeProductCount <= 0) {
            return GovernanceMode.NO_APPS;
        }
        return activeProductCount == 1
                ? GovernanceMode.SINGLE_APP_OWNER
                : GovernanceMode.MULTI_APP_DELEGATED;
    }

    private List<String> intersect(Collection<String> granted, Collection<String> ceiling) {
        if (granted == null || ceiling == null || granted.isEmpty() || ceiling.isEmpty()) {
            return List.of();
        }
        Set<String> ceilingSet = new LinkedHashSet<>(ceiling);
        List<String> result = new ArrayList<>();
        for (String item : granted) {
            if (ceilingSet.contains(item) && !result.contains(item)) {
                result.add(item);
            }
        }
        return result;
    }

    private List<CatalogModule> normalizeCatalogModules(List<CatalogModule> rawModules) {
        List<CatalogModule> out = new ArrayList<>();
        if (rawModules == null) {
            return out;
        }
        for (CatalogModule mod : rawModules) {
            String modCode = normalizeCode(mod.code(), "module.code");
            String modName = StringUtils.hasText(mod.name()) ? mod.name().trim() : modCode;
            List<CatalogFeature> feats = new ArrayList<>();
            if (mod.features() != null) {
                for (CatalogFeature f : mod.features()) {
                    String fCode = normalizeCode(f.code(), "feature.code");
                    String fName = StringUtils.hasText(f.name()) ? f.name().trim() : fCode;
                    feats.add(new CatalogFeature(fCode, fName));
                }
            }
            out.add(new CatalogModule(modCode, modName, mod.core(), feats));
        }
        return out;
    }

    private ProductCatalogResponse toCatalogResponse(ProductCatalogEntity entity) {
        return new ProductCatalogResponse(
                entity.getProductCode(),
                entity.getDisplayName(),
                entity.getDescription(),
                parseCatalogModules(entity.getModulesJson()),
                entity.isActive(),
                entity.getUpdatedAt()
        );
    }

    private List<CatalogModule> parseCatalogModules(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, MODULE_LIST_TYPE);
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private List<String> parseStringList(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, STRING_LIST_TYPE);
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value != null ? value : List.of());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    private TenantEntity loadTenant(UUID tenantId) {
        return tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found: " + tenantId));
    }

    private TenantEntity loadActiveTenant(UUID tenantId) {
        TenantEntity tenant = loadTenant(tenantId);
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new ConflictException("Tenant " + tenant.getSlug() + " is not ACTIVE (status=" + tenant.getStatus() + ")");
        }
        return tenant;
    }

    private void requireGlobalAdmin(AdminPrincipal actor, UUID tenantId, String action) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (actor.role() != AdminRole.GLOBAL_ADMIN) {
            recordAudit(actor, tenantId, action, "ENTITLEMENT",
                    tenantId != null ? tenantId.toString() : null, "DENIED",
                    Map.of("reason", "global_admin_required", "role", actor.role().name()));
            throw new ForbiddenException("Only GLOBAL_ADMIN is permitted for " + action);
        }
    }

    private void requireOwnerOrGlobalAdmin(AdminPrincipal actor, UUID tenantId, String action) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (actor.role() != AdminRole.GLOBAL_ADMIN && actor.role() != AdminRole.TENANT_ADMIN) {
            recordAudit(actor, tenantId, action, "ENTITLEMENT",
                    tenantId != null ? tenantId.toString() : null, "DENIED",
                    Map.of("reason", "admin_role_not_allowed", "role", actor.role().name()));
            throw new ForbiddenException("Role " + actor.role() + " is not permitted for " + action);
        }
        adminPrincipalResolver.assertCanAccessTenant(actor, tenantId, action, null);
    }

    private String normalizeCode(String value, String fieldName) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("^[a-z0-9][a-z0-9._-]{1,63}$")) {
            throw new IllegalArgumentException("Invalid " + fieldName + ": " + value);
        }
        return normalized;
    }

    private void recordAudit(
            AdminPrincipal actor,
            UUID tenantId,
            String action,
            String targetType,
            String targetId,
            String outcome,
            Map<String, Object> details
    ) {
        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                actor.issuer(),
                actor.subject(),
                tenantId,
                action,
                targetType,
                targetId,
                outcome,
                writeJson(details)
        ));
    }

    private record ValidatedScope(List<String> modules, List<String> features) {
    }
}
