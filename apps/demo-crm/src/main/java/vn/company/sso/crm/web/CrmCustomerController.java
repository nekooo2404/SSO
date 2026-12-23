package vn.company.sso.crm.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.crm.config.CrmProperties;
import vn.company.sso.crm.domain.CrmCustomerEntity;
import vn.company.sso.crm.domain.CrmCustomerRepository;
import vn.company.sso.crm.domain.CrmGrantEntity;
import vn.company.sso.crm.domain.CrmGrantRepository;
import vn.company.sso.crm.domain.CrmLocalUserEntity;
import vn.company.sso.crm.domain.CrmLocalUserRepository;
import vn.company.sso.sdk.authz.GrantDecision;
import vn.company.sso.sdk.authz.LocalAuthorizationService;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class CrmCustomerController {

    private final CrmLocalUserRepository localUserRepository;
    private final CrmGrantRepository grantRepository;
    private final CrmCustomerRepository customerRepository;
    private final LocalAuthorizationService authorizationService;
    private final CrmProperties crmProperties;
    private final Clock clock;

    public CrmCustomerController(
            CrmLocalUserRepository localUserRepository,
            CrmGrantRepository grantRepository,
            CrmCustomerRepository customerRepository,
            LocalAuthorizationService authorizationService,
            CrmProperties crmProperties,
            Clock clock
    ) {
        this.localUserRepository = localUserRepository;
        this.grantRepository = grantRepository;
        this.customerRepository = customerRepository;
        this.authorizationService = authorizationService;
        this.crmProperties = crmProperties;
        this.clock = clock;
    }

    @GetMapping("/me")
    @Transactional
    public ResponseEntity<Map<String, Object>> me(HttpServletRequest request) {
        VerifiedPrincipal principal = requirePrincipal(request);
        Instant now = clock.instant();

        // JIT-create local user row with ZERO default grants if not found
        CrmLocalUserEntity user = localUserRepository
                .findByIssuerAndSubject(principal.issuer(), principal.subject())
                .orElseGet(() -> localUserRepository.saveAndFlush(new CrmLocalUserEntity(
                        UUID.randomUUID(),
                        principal.issuer(),
                        principal.subject(),
                        crmProperties.getSso().getTenantSlug(),
                        null,
                        null,
                        true,
                        true,
                        false,
                        0L,
                        0L,
                        null,
                        now,
                        now
                )));

        if (!user.isTenantActive() || user.isAppDetached()) {
            throw new CrmExceptionHandler.ForbiddenException("Tenant or application is disabled");
        }
        if (!user.isActive()) {
            throw new CrmExceptionHandler.ForbiddenException("User account is disabled");
        }

        List<Map<String, Object>> grants = grantRepository.findByLocalUserId(user.getId())
                .stream()
                .map(CrmCustomerController::toGrantView)
                .toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", user.getId());
        body.put("issuer", user.getIssuer());
        body.put("subject", user.getSubject());
        body.put("tenantSlug", user.getTenantSlug());
        body.put("email", user.getEmail());
        body.put("fullName", user.getFullName());
        body.put("active", user.isActive());
        body.put("tenantActive", user.isTenantActive());
        body.put("isCrmAdmin", user.isCrmAdmin());
        body.put("grantVersion", user.getGrantVersion());
        body.put("grants", grants);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/customers")
    public ResponseEntity<?> listCustomers(HttpServletRequest request) {
        VerifiedPrincipal principal = requirePrincipal(request);
        GrantDecision decision = authorizationService.authorize(principal, "customer.read", Map.of());
        if (!decision.allowed()) {
            return buildDeniedResponse(decision, "customer.read");
        }

        List<CustomerView> customers = customerRepository.findAllByOrderByCodeAsc()
                .stream()
                .map(CrmCustomerController::toCustomerView)
                .toList();
        return ResponseEntity.ok(customers);
    }

    @PostMapping("/customers/{code}/approve")
    @Transactional
    public ResponseEntity<?> approveCustomer(@PathVariable("code") String code, HttpServletRequest request) {
        VerifiedPrincipal principal = requirePrincipal(request);
        CrmCustomerEntity customer = customerRepository.findByCode(code)
                .orElseThrow(() -> new CrmExceptionHandler.ResourceNotFoundException("Customer not found: " + code));

        Map<String, Object> resourceAttributes = Map.of(
                "branch", customer.getBranch(),
                "amount", customer.getDealAmount()
        );
        GrantDecision decision = authorizationService.authorize(principal, "customer.approve", resourceAttributes);
        if (!decision.allowed()) {
            return buildDeniedResponse(decision, "customer.approve");
        }

        Instant now = clock.instant();
        customer.setStatus("APPROVED");
        customer.setApprovedBy(principal.subject());
        customer.setUpdatedAt(now);
        CrmCustomerEntity saved = customerRepository.saveAndFlush(customer);
        return ResponseEntity.ok(toCustomerView(saved));
    }

    static VerifiedPrincipal requirePrincipal(HttpServletRequest request) {
        Object attr = request.getAttribute(CrmBearerAuthFilter.VERIFIED_PRINCIPAL_ATTR);
        if (!(attr instanceof VerifiedPrincipal principal)) {
            throw new CrmExceptionHandler.UnauthorizedException("Missing verified principal");
        }
        return principal;
    }

    private ResponseEntity<Map<String, Object>> buildDeniedResponse(GrantDecision decision, String permission) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", clock.instant().toString());
        body.put("status", decision.httpStatus());
        body.put("error", decision.reason());
        body.put("requiredPermission", permission);
        if (decision.httpStatus() == HttpStatus.FORBIDDEN.value()) {
            body.put("message", "Access denied (" + decision.reason() + "). Request a local grant via POST /api/grants/request.");
            body.put("requestGrantEndpoint", "/api/grants/request");
        } else {
            body.put("message", "Local authorization store unavailable (" + decision.reason() + ")");
        }
        return ResponseEntity.status(decision.httpStatus()).body(body);
    }

    private static Map<String, Object> toGrantView(CrmGrantEntity grant) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", grant.getId());
        map.put("permission", grant.getPermission());
        map.put("branch", grant.getBranch());
        map.put("maxAmount", grant.getMaxAmount());
        map.put("validFrom", grant.getValidFrom());
        map.put("validUntil", grant.getValidUntil());
        map.put("revoked", grant.isRevoked());
        map.put("approvedBy", grant.getApprovedBy());
        return map;
    }

    private static CustomerView toCustomerView(CrmCustomerEntity c) {
        return new CustomerView(
                c.getId(),
                c.getCode(),
                c.getName(),
                c.getBranch(),
                c.getDealAmount(),
                c.getStatus(),
                c.getApprovedBy()
        );
    }

    public record CustomerView(
            UUID id,
            String code,
            String name,
            String branch,
            BigDecimal dealAmount,
            String status,
            String approvedBy
    ) {
    }
}
