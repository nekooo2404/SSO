package vn.company.sso.management.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vn.company.sso.management.app.AppStatus;
import vn.company.sso.management.app.ApplicationEntity;
import vn.company.sso.management.app.ApplicationRepository;
import vn.company.sso.management.entitlement.EntitlementDtos.EmployeeGovernanceView;
import vn.company.sso.management.entitlement.EntitlementDtos.TenantGovernanceOverview;
import vn.company.sso.management.entitlement.ProductCatalogEntity;
import vn.company.sso.management.entitlement.ProductCatalogRepository;
import vn.company.sso.management.entitlement.TenantEntitlementService;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.identity.IdentityLifecycle;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.IdentityStatus;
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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Deep module resolving the unified SessionContext (persona, workspace permissions, 1-click App Launcher,
 * tenant branding, and self-service security URL) plus privacy-preserving Email Domain Discovery.
 */
@Service
public class SessionContextService {

    private static final Set<String> PUBLIC_EMAIL_DOMAINS = Set.of(
            "gmail.com", "googlemail.com", "outlook.com", "hotmail.com", "live.com",
            "yahoo.com", "yahoo.com.vn", "icloud.com", "me.com", "proton.me", "protonmail.com"
    );

    private final AdminPrincipalResolver adminPrincipalResolver;
    private final AdminBindingRepository adminBindingRepository;
    private final IdentityRecordRepository identityRecordRepository;
    private final TenantRepository tenantRepository;
    private final ApplicationRepository applicationRepository;
    private final ProductCatalogRepository productCatalogRepository;
    private final TenantEntitlementService entitlementService;
    private final IdentityLifecycle identityLifecycle;

    public SessionContextService(
            AdminPrincipalResolver adminPrincipalResolver,
            AdminBindingRepository adminBindingRepository,
            IdentityRecordRepository identityRecordRepository,
            TenantRepository tenantRepository,
            ApplicationRepository applicationRepository,
            ProductCatalogRepository productCatalogRepository,
            TenantEntitlementService entitlementService,
            IdentityLifecycle identityLifecycle
    ) {
        this.adminPrincipalResolver = Objects.requireNonNull(adminPrincipalResolver);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.applicationRepository = Objects.requireNonNull(applicationRepository);
        this.productCatalogRepository = Objects.requireNonNull(productCatalogRepository);
        this.entitlementService = Objects.requireNonNull(entitlementService);
        this.identityLifecycle = Objects.requireNonNull(identityLifecycle);
    }

    @Transactional(readOnly = true)
    public EmailDiscoveryResult discoverByEmail(String rawEmail) {
        if (!StringUtils.hasText(rawEmail)) {
            return EmailDiscoveryResult.unmatched();
        }
        String trimmed = rawEmail.trim().toLowerCase(Locale.ROOT);
        if (!trimmed.contains("@")) {
            if (matchesActivePlatformOperator(trimmed)) {
                return new EmailDiscoveryResult(true, "platform", null, null, null);
            }
            return EmailDiscoveryResult.unmatched();
        }
        String domain = IdentityLifecycle.extractEmailDomain(trimmed);
        if (!StringUtils.hasText(domain) || PUBLIC_EMAIL_DOMAINS.contains(domain)) {
            return EmailDiscoveryResult.unmatched();
        }
        List<TenantEntity> matches = tenantRepository.findByStatusOrderByDisplayNameAsc(TenantStatus.ACTIVE).stream()
                .filter(t -> identityLifecycle.parseAllowedDomains(t.getAllowedEmailDomains()).contains(domain))
                .toList();
        // Privacy guarantee: only route automatically when domain uniquely identifies 1 active Enterprise
        if (matches.size() != 1) {
            return EmailDiscoveryResult.unmatched();
        }
        TenantEntity tenant = matches.get(0);
        return new EmailDiscoveryResult(
                true,
                tenant.getSlug(),
                tenant.getDisplayName(),
                tenant.getLogoUrl(),
                tenant.getPrimaryColor()
        );
    }

    private boolean matchesActivePlatformOperator(String loweredUsername) {
        if (loweredUsername.length() < 3 || loweredUsername.length() > 64) {
            return false;
        }
        List<AdminBindingEntity> platformBindings = new ArrayList<>();
        platformBindings.addAll(adminBindingRepository.findByRoleAndActiveTrue(AdminRole.GLOBAL_ADMIN));
        platformBindings.addAll(adminBindingRepository.findByRoleAndActiveTrue(AdminRole.SECURITY_APPROVER));
        for (AdminBindingEntity binding : platformBindings) {
            String email = binding.getEmail();
            if (!StringUtils.hasText(email)) {
                continue;
            }
            String norm = email.trim().toLowerCase(Locale.ROOT);
            if (norm.equals(loweredUsername) || norm.startsWith(loweredUsername + "@")) {
                return true;
            }
        }
        return false;
    }

    @Transactional
    public SessionContextResponse resolveSession(Authentication authentication) {
        if (authentication == null) {
            throw new ForbiddenException("Missing authentication principal");
        }
        RawClaims claims = extractClaims(authentication);
        if (claims.issuer() == null || claims.subject() == null) {
            // Preserve exact DENIED audit & 403 behavior via AdminPrincipalResolver
            adminPrincipalResolver.resolve(authentication);
            throw new ForbiddenException("Principal missing issuer or subject claim");
        }

        // Automatically clear the temporary-password pending flag once the user logs in successfully
        identityRecordRepository.findByIssuerAndSubject(claims.issuer(), claims.subject())
                .filter(IdentityRecordEntity::isTempPasswordPending)
                .ifPresent(id -> {
                    id.setTempPasswordPending(false);
                    id.setUpdatedAt(Instant.now());
                    identityRecordRepository.save(id);
                });

        Optional<AdminBindingEntity> bindingOpt =
                adminBindingRepository.findByIssuerAndSubjectAndActiveTrue(claims.issuer(), claims.subject());

        if (bindingOpt.isPresent()) {
            AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
            AdminBindingEntity binding = bindingOpt.get();
            boolean isGlobal = principal.isGlobal();
            String persona = switch (principal.role()) {
                case GLOBAL_ADMIN -> "GLOBAL_ADMIN";
                case SECURITY_APPROVER -> "SECURITY_APPROVER";
                case TENANT_ADMIN -> binding.isCompanyOwner() ? "COMPANY_OWNER" : "TENANT_ADMIN";
            };
            TenantEntity tenant = principal.tenantId() != null
                    ? tenantRepository.findById(principal.tenantId()).orElse(null)
                    : null;
            LauncherBundle launcher = tenant != null
                    ? buildLauncherForSubject(tenant, principal.issuer(), principal.subject(), true)
                    : LauncherBundle.empty();

            return new SessionContextResponse(
                    principal.issuer(),
                    principal.subject(),
                    principal.email(),
                    principal.role(),
                    principal.tenantId(),
                    principal.authTime(),
                    principal.acr(),
                    isGlobal,
                    persona,
                    binding.isCompanyOwner() || principal.role() == AdminRole.TENANT_ADMIN,
                    tenant != null ? tenant.getSlug() : null,
                    tenant != null ? tenant.getDisplayName() : null,
                    tenant != null ? tenant.getLogoUrl() : null,
                    tenant != null ? tenant.getPrimaryColor() : null,
                    launcher.appAdminProducts(),
                    launcher.entitledApps(),
                    buildAccountConsoleUrl(principal.issuer())
            );
        }

        // Not an admin_binding -> check if active Enterprise employee (App Admin or End-User Workspace Hub)
        Optional<IdentityRecordEntity> identityOpt =
                identityRecordRepository.findByIssuerAndSubject(claims.issuer(), claims.subject())
                        .filter(i -> i.getStatus() == IdentityStatus.ACTIVE);
        if (identityOpt.isPresent()) {
            IdentityRecordEntity identity = identityOpt.get();
            TenantEntity tenant = tenantRepository.findById(identity.getTenantId())
                    .filter(t -> t.getStatus() == TenantStatus.ACTIVE)
                    .orElse(null);
            if (tenant != null) {
                LauncherBundle launcher = buildLauncherForSubject(tenant, identity.getIssuer(), identity.getSubject(), false);
                String persona = launcher.appAdminProducts().isEmpty() ? "EMPLOYEE" : "APP_ADMIN";
                return new SessionContextResponse(
                        identity.getIssuer(),
                        identity.getSubject(),
                        identity.getEmail(),
                        null,
                        tenant.getId(),
                        claims.authTime(),
                        claims.acr(),
                        false,
                        persona,
                        false,
                        tenant.getSlug(),
                        tenant.getDisplayName(),
                        tenant.getLogoUrl(),
                        tenant.getPrimaryColor(),
                        launcher.appAdminProducts(),
                        launcher.entitledApps(),
                        buildAccountConsoleUrl(identity.getIssuer())
                );
            }
        }

        // Unknown / inactive subject -> fall through to AdminPrincipalResolver for standard DENIED audit + 403
        adminPrincipalResolver.resolve(authentication);
        throw new ForbiddenException("Access denied");
    }

    private LauncherBundle buildLauncherForSubject(
            TenantEntity tenant,
            String issuer,
            String subject,
            boolean isAdminBinding
    ) {
        TenantGovernanceOverview overview = entitlementService.getTenantOverviewForSystem(tenant.getId());
        EmployeeGovernanceView matchedEmp = overview.employees().stream()
                .filter(e -> Objects.equals(e.issuer(), issuer) && Objects.equals(e.subject(), subject))
                .findFirst()
                .orElse(null);

        List<String> appAdminProducts = matchedEmp != null ? matchedEmp.adminOfProducts() : List.of();

        Map<String, String> displayNameByProduct = new LinkedHashMap<>();
        for (ProductCatalogEntity cat : productCatalogRepository.findAllByOrderByProductCodeAsc()) {
            displayNameByProduct.put(cat.getProductCode(), cat.getDisplayName());
        }

        Map<String, String> launchUrlByCode = new LinkedHashMap<>();
        for (ApplicationEntity app : applicationRepository.findByTenantIdOrderByCreatedAtDesc(tenant.getId())) {
            if ((app.getStatus() == AppStatus.ACTIVE || app.getStatus() == AppStatus.PILOT)
                    && StringUtils.hasText(app.getFqdn())) {
                String code = app.getAppCode().trim().toLowerCase(Locale.ROOT);
                String fqdn = app.getFqdn().trim();
                String baseUrl = fqdn.startsWith("http://") || fqdn.startsWith("https://") ? fqdn : ("https://" + fqdn);
                String url = "hrm".equals(code)
                        ? baseUrl.replaceAll("/+$", "") + "/api/auth/login?tenant=" + tenant.getSlug()
                        : baseUrl;
                launchUrlByCode.putIfAbsent(code, url);
            }
        }

        // Application-owned RBAC model: every active member of a tenant automatically sees all products
        // enabled for their unit in the SSO Workspace Launcher; fine-grained roles & permissions are
        // managed directly inside each application (e.g. QSystem).
        List<LauncherAppItem> items = new ArrayList<>();
        if (matchedEmp != null || isAdminBinding) {
            overview.entitlements().stream()
                    .filter(e -> e.enabled())
                    .forEach(ent -> {
                        boolean isAppAdmin = isAdminBinding || appAdminProducts.contains(ent.productCode());
                        items.add(new LauncherAppItem(
                                ent.productCode(),
                                displayNameByProduct.getOrDefault(ent.productCode(), ent.displayName()),
                                launchUrlByCode.getOrDefault(ent.productCode(), null),
                                isAppAdmin ? "DIRECTOR" : "EMPLOYEE",
                                isAppAdmin,
                                ent.enabledModules(),
                                ent.enabledFeatures()
                        ));
                    });
        }
        return new LauncherBundle(appAdminProducts, items);
    }

    private String buildAccountConsoleUrl(String issuer) {
        if (!StringUtils.hasText(issuer)) {
            return null;
        }
        String trimmed = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
        return trimmed + "/account";
    }

    /**
     * Extracts the OIDC session identifier (`sid`) from the active authentication principal.
     * Returns null when absent so callers never guess the current device session by IP address.
     */
    public String extractCurrentSessionId(Authentication authentication) {
        if (authentication == null) {
            return null;
        }
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            String sid = jwtAuth.getToken().getClaimAsString("sid");
            return StringUtils.hasText(sid) ? sid.trim() : null;
        }
        Object principal = authentication instanceof OAuth2AuthenticationToken oauth2
                ? oauth2.getPrincipal()
                : authentication.getPrincipal();
        if (principal instanceof OidcUser oidcUser) {
            String sid = oidcUser.getClaimAsString("sid");
            if (!StringUtils.hasText(sid) && oidcUser.getIdToken() != null) {
                sid = oidcUser.getIdToken().getClaimAsString("sid");
            }
            return StringUtils.hasText(sid) ? sid.trim() : null;
        }
        return null;
    }

    private RawClaims extractClaims(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            return new RawClaims(
                    jwt.getIssuer() != null ? jwt.getIssuer().toString() : jwt.getClaimAsString("iss"),
                    jwt.getSubject(),
                    extractAuthTime(jwt.getClaim("auth_time")),
                    extractAcr(jwt.getClaim("acr"))
            );
        }
        if (authentication instanceof OAuth2AuthenticationToken oauth2Auth
                && oauth2Auth.getPrincipal() instanceof OidcUser oidcUser) {
            String acr = extractAcr(oidcUser.getClaim("acr"));
            if (acr == null && oidcUser.getIdToken() != null) {
                acr = extractAcr(oidcUser.getIdToken().getAuthenticationContextClass());
            }
            return new RawClaims(
                    oidcUser.getIssuer() != null ? oidcUser.getIssuer().toString() : oidcUser.getClaimAsString("iss"),
                    oidcUser.getSubject(),
                    extractAuthTime(oidcUser.getClaim("auth_time")),
                    acr
            );
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof Jwt jwt) {
            return new RawClaims(
                    jwt.getIssuer() != null ? jwt.getIssuer().toString() : jwt.getClaimAsString("iss"),
                    jwt.getSubject(),
                    extractAuthTime(jwt.getClaim("auth_time")),
                    extractAcr(jwt.getClaim("acr"))
            );
        }
        if (principal instanceof OidcUser oidcUser) {
            String acr = extractAcr(oidcUser.getClaim("acr"));
            if (acr == null && oidcUser.getIdToken() != null) {
                acr = extractAcr(oidcUser.getIdToken().getAuthenticationContextClass());
            }
            return new RawClaims(
                    oidcUser.getIssuer() != null ? oidcUser.getIssuer().toString() : oidcUser.getClaimAsString("iss"),
                    oidcUser.getSubject(),
                    extractAuthTime(oidcUser.getClaim("auth_time")),
                    acr
            );
        }
        return new RawClaims(null, null, null, null);
    }

    private String extractAcr(Object claim) {
        if (claim == null) {
            return null;
        }
        String text = String.valueOf(claim).trim();
        return text.isEmpty() ? null : text;
    }

    private Instant extractAuthTime(Object claim) {
        if (claim instanceof Instant instant) return instant;
        if (claim instanceof Number number) return Instant.ofEpochSecond(number.longValue());
        if (claim instanceof String text && !text.isBlank()) {
            try {
                return Instant.ofEpochSecond(Long.parseLong(text.trim()));
            } catch (NumberFormatException ignored) {
                try {
                    return Instant.parse(text.trim());
                } catch (Exception ignoredAgain) {
                    return null;
                }
            }
        }
        return null;
    }

    private record RawClaims(String issuer, String subject, Instant authTime, String acr) {
    }

    private record LauncherBundle(List<String> appAdminProducts, List<LauncherAppItem> entitledApps) {
        static LauncherBundle empty() {
            return new LauncherBundle(List.of(), List.of());
        }
    }

    public record EmailDiscoveryResult(
            boolean matched,
            String tenantSlug,
            String displayName,
            String logoUrl,
            String primaryColor
    ) {
        static EmailDiscoveryResult unmatched() {
            return new EmailDiscoveryResult(false, null, null, null, null);
        }
    }

    public record LauncherAppItem(
            String productCode,
            String displayName,
            String launchUrl,
            String appRole,
            boolean appAdmin,
            List<String> effectiveModules,
            List<String> effectiveFeatures
    ) {
    }

    public record SessionContextResponse(
            String issuer,
            String subject,
            String email,
            AdminRole role,
            UUID tenantId,
            Instant authTime,
            String acr,
            boolean global,
            String persona,
            boolean companyOwner,
            String tenantSlug,
            String tenantDisplayName,
            String logoUrl,
            String primaryColor,
            List<String> appAdminProducts,
            List<LauncherAppItem> entitledApps,
            String accountConsoleUrl
    ) {
    }
}
