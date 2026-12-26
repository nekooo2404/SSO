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
import vn.company.sso.management.entitlement.EntitlementDtos.AppAdminAssignment;
import vn.company.sso.management.entitlement.EntitlementDtos.CatalogFeature;
import vn.company.sso.management.entitlement.EntitlementDtos.CatalogModule;
import vn.company.sso.management.entitlement.EntitlementDtos.CompanyOwnerSummary;
import vn.company.sso.management.entitlement.EntitlementDtos.CreateCoreHrmEmployeeRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.EmployeeGovernanceView;
import vn.company.sso.management.entitlement.EntitlementDtos.ProductCatalogResponse;
import vn.company.sso.management.entitlement.EntitlementDtos.ProvisionCompanyOwnerRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.SiloEntitlementSnapshotResponse;
import vn.company.sso.management.entitlement.EntitlementDtos.SiloUserEntitlementItem;
import vn.company.sso.management.entitlement.EntitlementDtos.TenantGovernanceOverview;
import vn.company.sso.management.entitlement.EntitlementDtos.TenantProductEntitlementView;
import vn.company.sso.management.entitlement.EntitlementDtos.UpdateCoreHrmEmployeeRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertProductCatalogRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertTenantEntitlementRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UpsertUserGrantRequest;
import vn.company.sso.management.entitlement.EntitlementDtos.UserEffectiveGrantView;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.identity.HrmSyncService;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.IdentitySource;
import vn.company.sso.management.identity.IdentityStatus;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.CorrelationIdFilter;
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

@Service
public class TenantEntitlementService {

    private static final Logger log = LoggerFactory.getLogger(TenantEntitlementService.class);
    private static final TypeReference<List<CatalogModule>> MODULE_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final ProductCatalogRepository productCatalogRepository;
    private final TenantEntitlementRepository tenantEntitlementRepository;
    private final TenantAppAdminRepository tenantAppAdminRepository;
    private final UserAppGrantRepository userAppGrantRepository;
    private final TenantRepository tenantRepository;
    private final IdentityRecordRepository identityRecordRepository;
    private final AdminBindingRepository adminBindingRepository;
    private final AdminPrincipalResolver adminPrincipalResolver;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public TenantEntitlementService(
            ProductCatalogRepository productCatalogRepository,
            TenantEntitlementRepository tenantEntitlementRepository,
            TenantAppAdminRepository tenantAppAdminRepository,
            UserAppGrantRepository userAppGrantRepository,
            TenantRepository tenantRepository,
            IdentityRecordRepository identityRecordRepository,
            AdminBindingRepository adminBindingRepository,
            AdminPrincipalResolver adminPrincipalResolver,
            KeycloakAdminGateway keycloakAdminGateway,
            OutboxService outboxService,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.productCatalogRepository = Objects.requireNonNull(productCatalogRepository);
        this.tenantEntitlementRepository = Objects.requireNonNull(tenantEntitlementRepository);
        this.tenantAppAdminRepository = Objects.requireNonNull(tenantAppAdminRepository);
        this.userAppGrantRepository = Objects.requireNonNull(userAppGrantRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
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

    @Transactional(readOnly = true)
    public TenantGovernanceOverview getTenantOverview(AdminPrincipal viewer, UUID tenantId) {
        Objects.requireNonNull(viewer, "viewer must not be null");
        adminPrincipalResolver.assertCanAccessTenant(viewer, tenantId, "ENTITLEMENT_VIEW", null);
        TenantEntity tenant = loadTenant(tenantId);
        return buildTenantOverview(tenant);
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

        String employeeCode = req.employeeCode().trim();
        String email = req.email().trim().toLowerCase(Locale.ROOT);
        String firstName = req.firstName().trim();
        String lastName = req.lastName().trim();
        String fullName = HrmSyncService.composeFullName(firstName, lastName, employeeCode);

        Optional<IdentityRecordEntity> existingIdentity =
                identityRecordRepository.findByTenantIdAndEmployeeCode(tenantId, employeeCode);

        final String subject;
        final boolean createdNewKeycloakUser;
        if (existingIdentity.isPresent()) {
            subject = existingIdentity.get().getSubject();
            createdNewKeycloakUser = false;
        } else {
            subject = keycloakAdminGateway.createUser(
                    tenant.getSlug(),
                    new KeycloakUserRequest(
                            employeeCode,
                            email,
                            firstName,
                            lastName,
                            true,
                            HrmSyncService.ONBOARDING_REQUIRED_ACTIONS
                    )
            );
            createdNewKeycloakUser = true;
            try {
                keycloakAdminGateway.sendExecuteActionsEmail(
                        tenant.getSlug(),
                        subject,
                        HrmSyncService.ONBOARDING_REQUIRED_ACTIONS
                );
            } catch (RuntimeException ex) {
                log.warn("Failed to send onboarding email for Company Owner tenant={} sub={}: {}",
                        tenant.getSlug(), subject, ex.getMessage());
            }
        }

        transactionTemplate.executeWithoutResult(tx -> {
            Instant now = Instant.now();
            IdentityRecordEntity ownerIdentity = existingIdentity.orElseGet(() -> {
                IdentityRecordEntity created = new IdentityRecordEntity(
                        UUID.randomUUID(),
                        tenant.getId(),
                        employeeCode,
                        tenant.getIssuerUrl(),
                        subject,
                        email,
                        fullName,
                        IdentitySource.LOCAL,
                        1L,
                        IdentityStatus.ACTIVE,
                        false,
                        now,
                        now
                );
                return identityRecordRepository.saveAndFlush(created);
            });

            // Demote prior companyOwner flag so there is one clear primary Company Owner per tenant
            List<AdminBindingEntity> existingBindings = adminBindingRepository.findByTenantIdAndActiveTrue(tenant.getId());
            for (AdminBindingEntity existing : existingBindings) {
                if (existing.isCompanyOwner() && !Objects.equals(existing.getSubject(), ownerIdentity.getSubject())) {
                    existing.setCompanyOwner(false);
                    adminBindingRepository.save(existing);
                }
            }

            AdminBindingEntity ownerBinding = adminBindingRepository
                    .findByIssuerAndSubjectAndActiveTrue(ownerIdentity.getIssuer(), ownerIdentity.getSubject())
                    .orElseGet(() -> new AdminBindingEntity(
                            UUID.randomUUID(),
                            ownerIdentity.getIssuer(),
                            ownerIdentity.getSubject(),
                            ownerIdentity.getEmail(),
                            AdminRole.TENANT_ADMIN,
                            tenant.getId(),
                            true,
                            now
                    ));
            ownerBinding.setCompanyOwner(true);
            ownerBinding.setActive(true);
            adminBindingRepository.saveAndFlush(ownerBinding);

            if (createdNewKeycloakUser) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("identityId", ownerIdentity.getId().toString());
                payload.put("tenantId", tenant.getId().toString());
                payload.put("tenantSlug", tenant.getSlug());
                payload.put("employeeCode", ownerIdentity.getEmployeeCode());
                payload.put("issuer", ownerIdentity.getIssuer());
                payload.put("subject", ownerIdentity.getSubject());
                payload.put("email", ownerIdentity.getEmail());
                payload.put("fullName", ownerIdentity.getFullName());
                payload.put("companyOwner", true);
                payload.put("reason", "company_owner_provisioned");

                outboxService.enqueueEvent(
                        tenant.getId(),
                        tenant.getSlug(),
                        ownerIdentity.getIssuer(),
                        ownerIdentity.getSubject(),
                        "USER_CREATED",
                        1L,
                        payload
                );
            }
        });

        if (req.initialEntitlements() != null) {
            for (UpsertTenantEntitlementRequest entReq : req.initialEntitlements()) {
                if (entReq != null && StringUtils.hasText(entReq.productCode())) {
                    upsertTenantEntitlement(actor, tenantId, entReq.productCode(), entReq);
                }
            }
        }

        recordAudit(actor, tenantId, "COMPANY_OWNER_PROVISION", "TENANT", tenantId.toString(), "SUCCESS",
                Map.of("employeeCode", employeeCode, "email", email, "subject", subject));

        return getTenantOverview(actor, tenantId);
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

        return buildTenantOverview(tenant);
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

        return buildTenantOverview(tenant);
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
        TenantEntity tenant = loadActiveTenant(tenantId);

        String employeeCode = req.employeeCode().trim();
        String email = req.email().trim().toLowerCase(Locale.ROOT);
        String firstName = req.firstName().trim();
        String lastName = req.lastName().trim();
        String fullName = HrmSyncService.composeFullName(firstName, lastName, employeeCode);

        if (identityRecordRepository.existsByTenantIdAndEmployeeCode(tenantId, employeeCode)) {
            throw new ConflictException("Employee already exists with employeeCode=" + employeeCode);
        }

        // Pre-validate initial grants against Tenant Entitlement Ceiling BEFORE calling Keycloak
        if (req.initialGrants() != null) {
            for (UpsertUserGrantRequest grantReq : req.initialGrants()) {
                if (grantReq != null && grantReq.active()) {
                    validateGrantAgainstCeiling(tenant, grantReq);
                }
            }
        }

        String subject = keycloakAdminGateway.createUser(
                tenant.getSlug(),
                new KeycloakUserRequest(
                        employeeCode,
                        email,
                        firstName,
                        lastName,
                        true,
                        HrmSyncService.ONBOARDING_REQUIRED_ACTIONS
                )
        );

        try {
            keycloakAdminGateway.sendExecuteActionsEmail(
                    tenant.getSlug(),
                    subject,
                    HrmSyncService.ONBOARDING_REQUIRED_ACTIONS
            );
        } catch (RuntimeException ex) {
            log.warn("Failed to send onboarding email for Core HRM employee tenant={} employeeCode={}: {}",
                    tenant.getSlug(), employeeCode, ex.getMessage());
        }

        IdentityRecordEntity saved = Objects.requireNonNull(transactionTemplate.execute(tx -> {
            Instant now = Instant.now();
            IdentityRecordEntity created = new IdentityRecordEntity(
                    UUID.randomUUID(),
                    tenant.getId(),
                    employeeCode,
                    tenant.getIssuerUrl(),
                    subject,
                    email,
                    fullName,
                    IdentitySource.LOCAL,
                    1L,
                    IdentityStatus.ACTIVE,
                    false,
                    now,
                    now
            );
            created = identityRecordRepository.saveAndFlush(created);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("identityId", created.getId().toString());
            payload.put("tenantId", tenant.getId().toString());
            payload.put("tenantSlug", tenant.getSlug());
            payload.put("employeeCode", created.getEmployeeCode());
            payload.put("issuer", created.getIssuer());
            payload.put("subject", created.getSubject());
            payload.put("email", created.getEmail());
            payload.put("fullName", created.getFullName());
            payload.put("identitySource", IdentitySource.LOCAL.name());
            payload.put("reason", "core_hrm_employee_created");

            outboxService.enqueueEvent(
                    tenant.getId(),
                    tenant.getSlug(),
                    created.getIssuer(),
                    created.getSubject(),
                    "USER_CREATED",
                    1L,
                    payload
            );
            return created;
        }));

        if (req.initialGrants() != null) {
            for (UpsertUserGrantRequest grantReq : req.initialGrants()) {
                if (grantReq != null && StringUtils.hasText(grantReq.productCode())) {
                    upsertUserAppGrant(actor, tenantId, saved.getId(), grantReq);
                }
            }
        }

        recordAudit(actor, tenantId, "CORE_HRM_EMPLOYEE_CREATE", "IDENTITY", saved.getId().toString(), "SUCCESS",
                Map.of("employeeCode", employeeCode, "email", email, "subject", subject));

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
        IdentityRecordEntity user = identityRecordRepository.findById(identityId)
                .orElseThrow(() -> new NotFoundException("Identity not found: " + identityId));
        if (!Objects.equals(user.getTenantId(), tenantId)) {
            throw new ForbiddenException("Cross-tenant identity access denied");
        }
        if (user.getStatus() == IdentityStatus.DELETED) {
            throw new ConflictException("Cannot update a DELETED employee");
        }

        String updatedEmail = StringUtils.hasText(req.email())
                ? req.email().trim().toLowerCase(Locale.ROOT)
                : user.getEmail();
        String firstName = StringUtils.hasText(req.firstName())
                ? req.firstName().trim()
                : HrmSyncService.firstPart(user.getFullName());
        String lastName = StringUtils.hasText(req.lastName())
                ? req.lastName().trim()
                : HrmSyncService.lastPart(user.getFullName());
        String updatedFullName = (StringUtils.hasText(req.firstName()) || StringUtils.hasText(req.lastName()))
                ? HrmSyncService.composeFullName(firstName, lastName, user.getFullName())
                : user.getFullName();

        keycloakAdminGateway.updateUser(
                tenant.getSlug(),
                user.getSubject(),
                new KeycloakUserRequest(
                        user.getEmployeeCode(),
                        updatedEmail,
                        firstName,
                        lastName,
                        user.getStatus() == IdentityStatus.ACTIVE,
                        null
                )
        );

        transactionTemplate.executeWithoutResult(tx -> {
            IdentityRecordEntity managed = identityRecordRepository.findById(identityId)
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + identityId));
            managed.setEmail(updatedEmail);
            managed.setFullName(updatedFullName);
            managed.setUpdatedAt(Instant.now());
            managed = identityRecordRepository.saveAndFlush(managed);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("identityId", managed.getId().toString());
            payload.put("tenantId", tenant.getId().toString());
            payload.put("tenantSlug", tenant.getSlug());
            payload.put("employeeCode", managed.getEmployeeCode());
            payload.put("issuer", managed.getIssuer());
            payload.put("subject", managed.getSubject());
            payload.put("email", managed.getEmail());
            payload.put("fullName", managed.getFullName());
            payload.put("reason", "core_hrm_employee_updated");

            long floorVersion = Math.max(
                    managed.getSourceVersion(),
                    managed.getVersion() != null ? managed.getVersion() : 0L
            );
            long eventVersion = outboxService.nextEventVersionForSubject(
                    managed.getIssuer(), managed.getSubject(), floorVersion
            );
            outboxService.enqueueEvent(
                    tenant.getId(),
                    tenant.getSlug(),
                    managed.getIssuer(),
                    managed.getSubject(),
                    "USER_UPDATED",
                    eventVersion,
                    payload
            );
        });

        recordAudit(actor, tenantId, "CORE_HRM_EMPLOYEE_UPDATE", "IDENTITY", identityId.toString(), "SUCCESS",
                Map.of("employeeCode", user.getEmployeeCode(), "email", updatedEmail, "fullName", updatedFullName));

        return getTenantOverview(actor, tenantId).employees().stream()
                .filter(e -> e.identityId().equals(identityId))
                .findFirst()
                .orElseThrow();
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

        return buildTenantOverview(tenant);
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

    private TenantGovernanceOverview buildTenantOverview(TenantEntity tenant) {
        UUID tenantId = tenant.getId();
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
        for (IdentityRecordEntity id : identities) {
            identityById.put(id.getId(), id);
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
        for (IdentityRecordEntity id : identities) {
            boolean isOwner = ownerIdentityId != null && ownerIdentityId.equals(id.getId());
            List<String> adminOf = adminProductsByIdentity.getOrDefault(id.getId(), List.of());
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
                    new ArrayList<>(grantViewByProduct.values())
            ));
        }

        return new TenantGovernanceOverview(
                tenant.getId(),
                tenant.getSlug(),
                tenant.getDisplayName(),
                mode,
                enabledCodes.size(),
                mode == GovernanceMode.MULTI_APP_DELEGATED,
                ownerSummary,
                entitlementViews,
                employeeViews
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
                chosen.isCompanyOwner()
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

    private void enqueueSiloSnapshotEvent(TenantEntity tenant, String productCode, String eventType, String subject) {
        SiloEntitlementSnapshotResponse snapshot = buildSiloSnapshot(tenant, productCode);
        Map<String, Object> payload = objectMapper.convertValue(snapshot, new TypeReference<>() {});
        payload.put("eventType", eventType);
        long version = Instant.now().toEpochMilli();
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
            moduleByCode.put(m.code(), m);
            if (m.features() != null) {
                for (CatalogFeature f : m.features()) {
                    featureToModule.put(f.code(), m.code());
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
                        enabledFeatures.add(f.code());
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

        Set<String> allowedModules = new LinkedHashSet<>(parseStringList(entitlement.getEnabledModulesJson()));
        Set<String> allowedFeatures = new LinkedHashSet<>(parseStringList(entitlement.getEnabledFeaturesJson()));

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
