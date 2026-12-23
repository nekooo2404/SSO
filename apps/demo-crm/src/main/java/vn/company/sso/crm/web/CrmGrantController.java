package vn.company.sso.crm.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.crm.config.CrmProperties;
import vn.company.sso.crm.domain.CrmGrantEntity;
import vn.company.sso.crm.domain.CrmGrantRepository;
import vn.company.sso.crm.domain.CrmGrantRequestEntity;
import vn.company.sso.crm.domain.CrmGrantRequestRepository;
import vn.company.sso.crm.domain.CrmLocalUserEntity;
import vn.company.sso.crm.domain.CrmLocalUserRepository;
import vn.company.sso.sdk.authz.LocalAuthorizationService;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/grants")
public class CrmGrantController {

    private final CrmLocalUserRepository localUserRepository;
    private final CrmGrantRepository grantRepository;
    private final CrmGrantRequestRepository grantRequestRepository;
    private final LocalAuthorizationService authorizationService;
    private final CrmProperties crmProperties;
    private final Environment environment;
    private final Clock clock;

    public CrmGrantController(
            CrmLocalUserRepository localUserRepository,
            CrmGrantRepository grantRepository,
            CrmGrantRequestRepository grantRequestRepository,
            LocalAuthorizationService authorizationService,
            CrmProperties crmProperties,
            Environment environment,
            Clock clock
    ) {
        this.localUserRepository = localUserRepository;
        this.grantRepository = grantRepository;
        this.grantRequestRepository = grantRequestRepository;
        this.authorizationService = authorizationService;
        this.crmProperties = crmProperties;
        this.environment = environment;
        this.clock = clock;
    }

    @PostMapping("/request")
    @Transactional
    public ResponseEntity<Map<String, Object>> requestGrant(
            @Valid @RequestBody GrantRequestPayload payload,
            HttpServletRequest request
    ) {
        VerifiedPrincipal principal = CrmCustomerController.requirePrincipal(request);
        Instant now = clock.instant();

        // JIT-create user row with zero grants so authenticated users can request access
        CrmLocalUserEntity user = findOrCreateLocalUser(principal.issuer(), principal.subject(), now);
        if (!user.isTenantActive() || user.isAppDetached()) {
            throw new CrmExceptionHandler.ForbiddenException("Tenant or application is disabled");
        }
        if (!user.isActive()) {
            throw new CrmExceptionHandler.ForbiddenException("User account is disabled");
        }
        if (payload.maxAmount() != null && payload.maxAmount().signum() < 0) {
            throw new CrmExceptionHandler.BadRequestException("maxAmount must be >= 0");
        }

        CrmGrantRequestEntity entity = new CrmGrantRequestEntity(
                UUID.randomUUID(),
                user.getId(),
                payload.permission().trim(),
                normalizeBlank(payload.branch()),
                payload.maxAmount(),
                payload.validUntil(),
                normalizeBlank(payload.reason()),
                "PENDING",
                null,
                now,
                now
        );
        CrmGrantRequestEntity saved = grantRequestRepository.saveAndFlush(entity);
        return ResponseEntity.status(HttpStatus.CREATED).body(toRequestView(saved));
    }

    @PostMapping("/{requestId}/approve")
    @Transactional
    public ResponseEntity<Map<String, Object>> approveGrantRequest(
            @PathVariable("requestId") UUID requestId,
            HttpServletRequest request
    ) {
        VerifiedPrincipal caller = CrmCustomerController.requirePrincipal(request);
        requireCrmAdmin(caller);

        CrmGrantRequestEntity grantRequest = grantRequestRepository.findById(requestId)
                .orElseThrow(() -> new CrmExceptionHandler.ResourceNotFoundException("Grant request not found: " + requestId));

        if (!"PENDING".equals(grantRequest.getStatus())) {
            throw new CrmExceptionHandler.ConflictException("Grant request is already " + grantRequest.getStatus());
        }

        CrmLocalUserEntity targetUser = localUserRepository.findById(grantRequest.getLocalUserId())
                .orElseThrow(() -> new CrmExceptionHandler.ResourceNotFoundException("Target user not found"));

        Instant now = clock.instant();
        grantRequest.setStatus("APPROVED");
        grantRequest.setDecidedBy(caller.subject());
        grantRequest.setUpdatedAt(now);
        grantRequestRepository.saveAndFlush(grantRequest);

        CrmGrantEntity grant = new CrmGrantEntity(
                UUID.randomUUID(),
                targetUser.getId(),
                grantRequest.getPermission(),
                grantRequest.getBranch(),
                grantRequest.getMaxAmount(),
                now,
                grantRequest.getRequestedValidUntil(),
                false,
                caller.subject(),
                now,
                now
        );
        CrmGrantEntity savedGrant = grantRepository.saveAndFlush(grant);

        targetUser.incrementGrantVersion();
        targetUser.setUpdatedAt(now);
        localUserRepository.saveAndFlush(targetUser);

        invalidateUserAfterCommit(targetUser.getIssuer(), targetUser.getSubject());
        return ResponseEntity.ok(toGrantView(savedGrant));
    }

    @PostMapping("/direct")
    @Transactional
    public ResponseEntity<Map<String, Object>> directGrant(
            @Valid @RequestBody DirectGrantPayload payload,
            HttpServletRequest request
    ) {
        VerifiedPrincipal caller = CrmCustomerController.requirePrincipal(request);
        boolean isDevProfile = environment.acceptsProfiles(Profiles.of("dev"));
        if (!isDevProfile) {
            requireCrmAdmin(caller);
        }

        Instant now = clock.instant();
        String targetIssuer = normalizeBlank(payload.issuer()) != null
                ? payload.issuer().trim()
                : caller.issuer();
        String targetSubject = payload.subject().trim();

        if (payload.maxAmount() != null && payload.maxAmount().signum() < 0) {
            throw new CrmExceptionHandler.BadRequestException("maxAmount must be >= 0");
        }
        if (payload.validFrom() != null && payload.validUntil() != null
                && !payload.validUntil().isAfter(payload.validFrom())) {
            throw new CrmExceptionHandler.BadRequestException("validUntil must be after validFrom");
        }
        if (Boolean.FALSE.equals(payload.isCrmAdmin())
                && caller.issuer().equals(targetIssuer)
                && caller.subject().equals(targetSubject)) {
            throw new CrmExceptionHandler.ConflictException(
                    "CRM administrator cannot revoke their own crmAdmin privilege");
        }

        CrmLocalUserEntity targetUser = findOrCreateLocalUser(targetIssuer, targetSubject, now);
        if (payload.isCrmAdmin() != null) {
            targetUser.setCrmAdmin(payload.isCrmAdmin());
        }

        CrmGrantEntity savedGrant = null;
        if (normalizeBlank(payload.permission()) != null) {
            if (payload.validUntil() == null) {
                throw new CrmExceptionHandler.BadRequestException("validUntil is required when creating a grant");
            }
            Instant validFrom = payload.validFrom() != null ? payload.validFrom() : now;
            CrmGrantEntity grant = new CrmGrantEntity(
                    UUID.randomUUID(),
                    targetUser.getId(),
                    payload.permission().trim(),
                    normalizeBlank(payload.branch()),
                    payload.maxAmount(),
                    validFrom,
                    payload.validUntil(),
                    false,
                    caller.subject(),
                    now,
                    now
            );
            savedGrant = grantRepository.saveAndFlush(grant);
            targetUser.incrementGrantVersion();
        }

        targetUser.setUpdatedAt(now);
        localUserRepository.saveAndFlush(targetUser);
        invalidateUserAfterCommit(targetUser.getIssuer(), targetUser.getSubject());

        if (savedGrant != null) {
            Map<String, Object> view = toGrantView(savedGrant);
            view.put("isCrmAdmin", targetUser.isCrmAdmin());
            return ResponseEntity.status(HttpStatus.CREATED).body(view);
        }

        Map<String, Object> userView = new LinkedHashMap<>();
        userView.put("localUserId", targetUser.getId());
        userView.put("issuer", targetUser.getIssuer());
        userView.put("subject", targetUser.getSubject());
        userView.put("isCrmAdmin", targetUser.isCrmAdmin());
        return ResponseEntity.status(HttpStatus.CREATED).body(userView);
    }

    @PostMapping("/{grantId}/extend")
    @Transactional
    public ResponseEntity<Map<String, Object>> extendGrant(
            @PathVariable("grantId") UUID grantId,
            @Valid @RequestBody ExtendGrantPayload payload,
            HttpServletRequest request
    ) {
        VerifiedPrincipal caller = CrmCustomerController.requirePrincipal(request);
        requireCrmAdmin(caller);

        CrmGrantEntity grant = grantRepository.findById(grantId)
                .orElseThrow(() -> new CrmExceptionHandler.ResourceNotFoundException("Grant not found: " + grantId));

        // PDF H17 Step 04: extending a revoked grant MUST be rejected with 409 Conflict
        if (grant.isRevoked()) {
            throw new CrmExceptionHandler.ConflictException("Cannot extend a revoked grant; submit a new grant request.");
        }
        if (grant.getValidFrom() != null && !payload.validUntil().isAfter(grant.getValidFrom())) {
            throw new CrmExceptionHandler.BadRequestException("validUntil must be after validFrom");
        }

        Instant now = clock.instant();
        grant.setValidUntil(payload.validUntil());
        grant.setUpdatedAt(now);
        CrmGrantEntity saved = grantRepository.saveAndFlush(grant);

        CrmLocalUserEntity targetUser = localUserRepository.findById(grant.getLocalUserId())
                .orElseThrow(() -> new CrmExceptionHandler.ResourceNotFoundException("Target user not found"));
        targetUser.incrementGrantVersion();
        targetUser.setUpdatedAt(now);
        localUserRepository.saveAndFlush(targetUser);

        invalidateUserAfterCommit(targetUser.getIssuer(), targetUser.getSubject());
        return ResponseEntity.ok(toGrantView(saved));
    }

    @PostMapping("/{grantId}/revoke")
    @Transactional
    public ResponseEntity<Map<String, Object>> revokeGrant(
            @PathVariable("grantId") UUID grantId,
            HttpServletRequest request
    ) {
        VerifiedPrincipal caller = CrmCustomerController.requirePrincipal(request);
        requireCrmAdmin(caller);

        CrmGrantEntity grant = grantRepository.findById(grantId)
                .orElseThrow(() -> new CrmExceptionHandler.ResourceNotFoundException("Grant not found: " + grantId));

        Instant now = clock.instant();
        grant.setRevoked(true);
        grant.setUpdatedAt(now);
        CrmGrantEntity saved = grantRepository.saveAndFlush(grant);

        CrmLocalUserEntity targetUser = localUserRepository.findById(grant.getLocalUserId())
                .orElseThrow(() -> new CrmExceptionHandler.ResourceNotFoundException("Target user not found"));
        targetUser.incrementGrantVersion();
        targetUser.setUpdatedAt(now);
        localUserRepository.saveAndFlush(targetUser);

        invalidateUserAfterCommit(targetUser.getIssuer(), targetUser.getSubject());
        return ResponseEntity.ok(toGrantView(saved));
    }

    private void invalidateUserAfterCommit(String issuer, String subject) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    authorizationService.invalidateUser(issuer, subject);
                }
            });
        } else {
            authorizationService.invalidateUser(issuer, subject);
        }
    }

    private void requireCrmAdmin(VerifiedPrincipal caller) {
        CrmLocalUserEntity admin = localUserRepository
                .findByIssuerAndSubject(caller.issuer(), caller.subject())
                .orElseThrow(() -> new CrmExceptionHandler.ForbiddenException("Caller is not a CRM administrator"));
        if (!admin.isActive() || !admin.isTenantActive() || admin.isAppDetached() || !admin.isCrmAdmin()) {
            throw new CrmExceptionHandler.ForbiddenException("Caller does not have local CRM admin privileges");
        }
    }

    private CrmLocalUserEntity findOrCreateLocalUser(String issuer, String subject, Instant now) {
        return localUserRepository.findByIssuerAndSubject(issuer, subject)
                .orElseGet(() -> localUserRepository.saveAndFlush(new CrmLocalUserEntity(
                        UUID.randomUUID(),
                        issuer,
                        subject,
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
    }

    private static String normalizeBlank(String val) {
        return (val == null || val.isBlank()) ? null : val.trim();
    }

    private static Map<String, Object> toRequestView(CrmGrantRequestEntity req) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", req.getId());
        map.put("localUserId", req.getLocalUserId());
        map.put("permission", req.getPermission());
        map.put("branch", req.getBranch());
        map.put("maxAmount", req.getMaxAmount());
        map.put("validUntil", req.getRequestedValidUntil());
        map.put("reason", req.getReason());
        map.put("status", req.getStatus());
        map.put("decidedBy", req.getDecidedBy());
        return map;
    }

    private static Map<String, Object> toGrantView(CrmGrantEntity grant) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", grant.getId());
        map.put("localUserId", grant.getLocalUserId());
        map.put("permission", grant.getPermission());
        map.put("branch", grant.getBranch());
        map.put("maxAmount", grant.getMaxAmount());
        map.put("validFrom", grant.getValidFrom());
        map.put("validUntil", grant.getValidUntil());
        map.put("revoked", grant.isRevoked());
        map.put("approvedBy", grant.getApprovedBy());
        return map;
    }

    public record GrantRequestPayload(
            @NotBlank String permission,
            String branch,
            BigDecimal maxAmount,
            @NotNull Instant validUntil,
            String reason
    ) {
    }

    public record DirectGrantPayload(
            String issuer,
            @NotBlank String subject,
            String permission,
            String branch,
            BigDecimal maxAmount,
            Instant validFrom,
            Instant validUntil,
            Boolean isCrmAdmin
    ) {
    }

    public record ExtendGrantPayload(
            @NotNull Instant validUntil
    ) {
    }
}
