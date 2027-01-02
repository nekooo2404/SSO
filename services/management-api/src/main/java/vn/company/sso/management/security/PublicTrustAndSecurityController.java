package vn.company.sso.management.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.app.AppStatus;
import vn.company.sso.management.app.ApplicationRepository;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakProperties;
import vn.company.sso.management.outbox.EventDeliveryRepository;
import vn.company.sso.management.outbox.OutboxEventRepository;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Public Trust & Live Status Center (/api/v1/public/**) plus Native QTS Self-Service
 * Security Center (/api/v1/auth/security/**) for every authenticated user persona.
 */
@RestController
public class PublicTrustAndSecurityController {

    private static final Set<String> HIGH_PRIVILEGE_PERSONAS = Set.of(
            "GLOBAL_ADMIN", "SECURITY_APPROVER", "COMPANY_OWNER", "TENANT_ADMIN", "APP_ADMIN"
    );

    private static final int MAX_PUSH_SUBSCRIPTIONS_PER_USER = 10;

    private final JdbcTemplate jdbcTemplate;
    private final TenantRepository tenantRepository;
    private final ApplicationRepository applicationRepository;
    private final EventDeliveryRepository eventDeliveryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final KeycloakProperties keycloakProperties;
    private final SecretStore secretStore;
    private final SessionContextService sessionContextService;
    private final WebPushSubscriptionRepository webPushSubscriptionRepository;
    private final WebPushDispatchService webPushDispatchService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TrustStatusPresenter trustStatusPresenter;
    private final StepUpMfaGuard stepUpMfaGuard;
    private final long trustCacheTtlSeconds;

    private volatile CachedTrustProbe cachedTrustProbe;

    private record CachedTrustProbe(
            Instant computedAt,
            boolean allOperational,
            long activeTenants,
            long activeApps,
            TrustStatusPresenter.ProbeSnapshot snapshot
    ) {
    }

    public PublicTrustAndSecurityController(
            JdbcTemplate jdbcTemplate,
            TenantRepository tenantRepository,
            ApplicationRepository applicationRepository,
            EventDeliveryRepository eventDeliveryRepository,
            OutboxEventRepository outboxEventRepository,
            KeycloakAdminGateway keycloakAdminGateway,
            KeycloakProperties keycloakProperties,
            SecretStore secretStore,
            SessionContextService sessionContextService,
            WebPushSubscriptionRepository webPushSubscriptionRepository,
            WebPushDispatchService webPushDispatchService,
            AuditService auditService,
            ObjectMapper objectMapper,
            TrustStatusPresenter trustStatusPresenter,
            StepUpMfaGuard stepUpMfaGuard,
            @Value("${sso.public-trust.cache-ttl-seconds:10}") long trustCacheTtlSeconds
    ) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.applicationRepository = Objects.requireNonNull(applicationRepository);
        this.eventDeliveryRepository = Objects.requireNonNull(eventDeliveryRepository);
        this.outboxEventRepository = Objects.requireNonNull(outboxEventRepository);
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.keycloakProperties = Objects.requireNonNull(keycloakProperties);
        this.secretStore = Objects.requireNonNull(secretStore);
        this.sessionContextService = Objects.requireNonNull(sessionContextService);
        this.webPushSubscriptionRepository = Objects.requireNonNull(webPushSubscriptionRepository);
        this.webPushDispatchService = Objects.requireNonNull(webPushDispatchService);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.trustStatusPresenter = Objects.requireNonNull(trustStatusPresenter);
        this.stepUpMfaGuard = Objects.requireNonNull(stepUpMfaGuard);
        this.trustCacheTtlSeconds = Math.max(0L, trustCacheTtlSeconds);
    }

    @GetMapping("/api/v1/public/trust-status")
    public TrustStatusResponse publicTrustStatus(
            @RequestParam(value = "lang", required = false, defaultValue = "vi") String lang
    ) {
        CachedTrustProbe probe = resolveTrustProbe();
        List<ServiceHealthItem> services = trustStatusPresenter.buildServices(probe.snapshot(), lang);
        List<SecurityControlItem> controls = trustStatusPresenter.buildControls(lang);

        return new TrustStatusResponse(
                probe.allOperational() ? "OPERATIONAL" : "DEGRADED",
                probe.computedAt(),
                "99.9%",
                "QTS Identity Enterprise v2.4",
                probe.activeTenants(),
                probe.activeApps(),
                services,
                controls
        );
    }

    private CachedTrustProbe resolveTrustProbe() {
        Instant now = Instant.now();
        CachedTrustProbe existing = cachedTrustProbe;
        if (trustCacheTtlSeconds > 0
                && existing != null
                && now.isBefore(existing.computedAt().plusSeconds(trustCacheTtlSeconds))) {
            return existing;
        }
        synchronized (this) {
            existing = cachedTrustProbe;
            now = Instant.now();
            if (trustCacheTtlSeconds > 0
                    && existing != null
                    && now.isBefore(existing.computedAt().plusSeconds(trustCacheTtlSeconds))) {
                return existing;
            }
            CachedTrustProbe fresh = computeTrustProbe();
            if (trustCacheTtlSeconds > 0) {
                cachedTrustProbe = fresh;
            }
            return fresh;
        }
    }

    private CachedTrustProbe computeTrustProbe() {
        boolean allOperational = true;

        // 1. PostgreSQL live probe
        long dbStart = System.nanoTime();
        long activeTenants = 0;
        long activeApps = 0;
        long dlqCount = 0;
        boolean postgresOk = false;
        long dbMs;
        try {
            Integer ping = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            dbMs = Math.max(1L, (System.nanoTime() - dbStart) / 1_000_000L);
            if (ping != null && ping == 1) {
                postgresOk = true;
                activeTenants = tenantRepository.countByStatus(TenantStatus.ACTIVE);
                activeApps = applicationRepository.countByStatus(AppStatus.ACTIVE);
                dlqCount = eventDeliveryRepository.countByStatusIn(List.of("FAILED", "DLQ"))
                        + outboxEventRepository.countByStatus("FAILED");
            } else {
                allOperational = false;
            }
        } catch (Exception ex) {
            dbMs = Math.max(1L, (System.nanoTime() - dbStart) / 1_000_000L);
            allOperational = false;
        }

        // 2. Keycloak Identity Provider live probe
        long kcStart = System.nanoTime();
        boolean keycloakOk;
        long kcMs;
        try {
            keycloakAdminGateway.realmExists("platform");
            kcMs = Math.max(1L, (System.nanoTime() - kcStart) / 1_000_000L);
            keycloakOk = true;
        } catch (Exception ex) {
            kcMs = Math.max(1L, (System.nanoTime() - kcStart) / 1_000_000L);
            keycloakOk = false;
            allOperational = false;
        }

        // 3. Vault KMS live probe
        long vaultStart = System.nanoTime();
        boolean vaultHealthy = false;
        try {
            vaultHealthy = secretStore.probeHealth();
        } catch (Exception ignored) {
            vaultHealthy = false;
        }
        long vaultMs = Math.max(1L, (System.nanoTime() - vaultStart) / 1_000_000L);
        if (!vaultHealthy) {
            allOperational = false;
        }
        if (dlqCount > 0) {
            allOperational = false;
        }

        return new CachedTrustProbe(
                Instant.now(),
                allOperational,
                activeTenants,
                activeApps,
                new TrustStatusPresenter.ProbeSnapshot(postgresOk, dbMs, keycloakOk, kcMs, vaultHealthy, vaultMs, dlqCount)
        );
    }

    @GetMapping("/api/v1/public/branding")
    public PublicBrandingResponse publicBranding(@RequestParam("realm") String realm) {
        if (!StringUtils.hasText(realm)) {
            return PublicBrandingResponse.unmatched();
        }
        String normalized = realm.trim().toLowerCase(Locale.ROOT);
        if ("platform".equals(normalized) || "master".equals(normalized)) {
            return PublicBrandingResponse.unmatched();
        }
        Optional<TenantEntity> tenantOpt = tenantRepository.findBySlug(normalized)
                .filter(t -> t.getStatus() == TenantStatus.ACTIVE);
        if (tenantOpt.isEmpty()) {
            return PublicBrandingResponse.unmatched();
        }
        TenantEntity tenant = tenantOpt.get();
        return new PublicBrandingResponse(
                true,
                tenant.getSlug(),
                tenant.getDisplayName(),
                tenant.getLogoUrl(),
                tenant.getPrimaryColor(),
                tenant.getMfaPolicy()
        );
    }

    @GetMapping("/api/v1/auth/security/overview")
    public UserSecurityOverviewResponse securityOverview(Authentication authentication) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        String realmSlug = extractRealmSlug(session.issuer());
        String mfaPolicy = resolveTenantMfaPolicy(session.tenantId(), realmSlug);
        boolean mfaRequiredForRole = isMfaRequiredForPersona(mfaPolicy, session.persona());

        List<KeycloakAdminGateway.KeycloakUserSession> rawSessions = List.of();
        List<KeycloakAdminGateway.KeycloakUserCredential> rawCreds = List.of();
        boolean keycloakSynced = true;
        if (StringUtils.hasText(realmSlug) && StringUtils.hasText(session.subject())) {
            try {
                rawSessions = keycloakAdminGateway.listUserSessions(realmSlug, session.subject());
                rawCreds = keycloakAdminGateway.listUserCredentials(realmSlug, session.subject());
            } catch (Exception ignored) {
                keycloakSynced = false;
            }
        }

        String currentSessionId = sessionContextService.extractCurrentSessionId(authentication);

        List<ActiveSessionView> sessions = rawSessions.stream()
                .map(s -> new ActiveSessionView(
                        s.id(),
                        StringUtils.hasText(s.ipAddress()) ? s.ipAddress() : "Hidden",
                        s.startedAtEpochMs() > 0 ? Instant.ofEpochMilli(s.startedAtEpochMs()) : null,
                        s.lastAccessEpochMs() > 0 ? Instant.ofEpochMilli(s.lastAccessEpochMs()) : null,
                        s.clients() != null ? s.clients() : List.of(),
                        currentSessionId != null && currentSessionId.equals(s.id())
                ))
                .toList();

        List<SecurityCredentialView> credentials = rawCreds.stream()
                .map(c -> new SecurityCredentialView(
                        c.id(),
                        c.type(),
                        StringUtils.hasText(c.userLabel()) ? c.userLabel() : c.type(),
                        c.createdAtEpochMs() > 0 ? Instant.ofEpochMilli(c.createdAtEpochMs()) : null
                ))
                .toList();

        boolean hasTotp = credentials.stream().anyMatch(c -> "otp".equalsIgnoreCase(c.type()) || "totp".equalsIgnoreCase(c.type()));
        boolean hasPasskey = credentials.stream().anyMatch(c -> c.type() != null && c.type().toLowerCase(Locale.ROOT).contains("webauthn"));

        int score = 40;
        if (hasTotp) {
            score += 30;
        }
        if (hasPasskey) {
            score += 20;
        }
        if (sessions.size() <= 3) {
            score += 10;
        } else if (sessions.size() <= 6) {
            score += 5;
        }
        score = Math.min(100, score);

        String publicBase = stripTrailingSlashes(keycloakProperties.getPublicBaseUrl());
        String effectiveRealm = StringUtils.hasText(realmSlug) ? realmSlug : "platform";
        String accountConsoleUrl = StringUtils.hasText(session.accountConsoleUrl())
                ? session.accountConsoleUrl()
                : publicBase + "/realms/" + effectiveRealm + "/account/#/security/signingin";
        String enrollPasskeyUrl = publicBase + "/realms/" + effectiveRealm + "/account/#/security/signingin";
        String enrollTotpUrl = publicBase + "/realms/" + effectiveRealm + "/account/#/security/signingin";

        return new UserSecurityOverviewResponse(
                session.email() != null ? session.email() : session.subject(),
                session.persona(),
                effectiveRealm,
                mfaPolicy,
                mfaRequiredForRole,
                hasTotp,
                hasPasskey,
                score,
                keycloakSynced,
                sessions,
                credentials,
                enrollPasskeyUrl,
                enrollTotpUrl,
                accountConsoleUrl,
                currentSessionId
        );
    }

    @DeleteMapping("/api/v1/auth/security/sessions/{sessionId}")
    public ResponseEntity<Map<String, Object>> revokeOwnSession(
            @PathVariable("sessionId") String sessionId,
            Authentication authentication
    ) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        String realmSlug = extractRealmSlug(session.issuer());
        if (!StringUtils.hasText(realmSlug) || !StringUtils.hasText(sessionId)) {
            throw new IllegalArgumentException("Invalid session identifier");
        }
        List<KeycloakAdminGateway.KeycloakUserSession> ownSessions =
                keycloakAdminGateway.listUserSessions(realmSlug, session.subject());
        boolean ownsSession = ownSessions.stream().anyMatch(s -> sessionId.equals(s.id()));
        if (!ownsSession) {
            throw new NotFoundException("Active session not found for current user");
        }
        keycloakAdminGateway.deleteSession(realmSlug, sessionId);
        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                session.issuer(),
                session.subject(),
                session.tenantId(),
                "SELF_SESSION_REVOKE",
                "USER_SESSION",
                sessionId,
                "REVOKED",
                toJson(Map.of("realm", realmSlug))
        ));
        return ResponseEntity.ok(Map.of("revoked", true, "sessionId", sessionId));
    }

    @PostMapping("/api/v1/auth/security/sessions/revoke-others")
    public ResponseEntity<Map<String, Object>> revokeOtherOwnSessions(Authentication authentication) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        String realmSlug = extractRealmSlug(session.issuer());
        if (!StringUtils.hasText(realmSlug)) {
            throw new ForbiddenException("Unable to determine user realm");
        }
        String currentSessionId = sessionContextService.extractCurrentSessionId(authentication);
        if (!StringUtils.hasText(currentSessionId)) {
            throw new IllegalArgumentException("Current session ID (sid) is unavailable; use full sign-out instead");
        }
        List<KeycloakAdminGateway.KeycloakUserSession> ownSessions =
                keycloakAdminGateway.listUserSessions(realmSlug, session.subject());
        int revokedCount = 0;
        for (KeycloakAdminGateway.KeycloakUserSession s : ownSessions) {
            if (StringUtils.hasText(s.id()) && !currentSessionId.equals(s.id())) {
                keycloakAdminGateway.deleteSession(realmSlug, s.id());
                revokedCount++;
            }
        }
        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                session.issuer(),
                session.subject(),
                session.tenantId(),
                "SELF_SESSION_REVOKE_OTHERS",
                "USER",
                session.subject(),
                "REVOKED",
                toJson(Map.of("realm", realmSlug, "revokedCount", revokedCount, "preservedSessionId", currentSessionId))
        ));
        return ResponseEntity.ok(Map.of(
                "revokedCount", revokedCount,
                "preservedSessionId", currentSessionId
        ));
    }

    @PostMapping("/api/v1/auth/security/sessions/revoke-all")
    public ResponseEntity<Map<String, Object>> revokeAllOwnSessions(Authentication authentication) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        String realmSlug = extractRealmSlug(session.issuer());
        if (!StringUtils.hasText(realmSlug)) {
            throw new ForbiddenException("Unable to determine user realm");
        }
        keycloakAdminGateway.revokeUserSessions(realmSlug, session.subject());
        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                session.issuer(),
                session.subject(),
                session.tenantId(),
                "SELF_SESSIONS_REVOKE_ALL",
                "USER",
                session.subject(),
                "REVOKED",
                toJson(Map.of("realm", realmSlug))
        ));
        return ResponseEntity.ok(Map.of("revokedAll", true));
    }

    @PostMapping("/api/v1/auth/security/mfa/request-setup")
    public ResponseEntity<Map<String, Object>> requestMfaSetup(
            @Valid @RequestBody MfaSetupRequest body,
            Authentication authentication
    ) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        String realmSlug = extractRealmSlug(session.issuer());
        if (!StringUtils.hasText(realmSlug)) {
            throw new ForbiddenException("Unable to determine user realm");
        }
        String normalizedType = body.method().trim().toUpperCase(Locale.ROOT);
        String kcAction = switch (normalizedType) {
            case "PASSKEY", "WEBAUTHN" -> "webauthn-register-passwordless";
            case "TOTP", "OTP" -> "CONFIGURE_TOTP";
            default -> throw new IllegalArgumentException("method must be PASSKEY or TOTP");
        };
        boolean emailSent = false;
        try {
            keycloakAdminGateway.sendExecuteActionsEmail(realmSlug, session.subject(), List.of(kcAction));
            emailSent = true;
        } catch (Exception ignored) {
            // SMTP may not be configured in realm; caller falls back to direct Keycloak signing-in URL
        }
        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                session.issuer(),
                session.subject(),
                session.tenantId(),
                "SELF_MFA_SETUP_REQUEST",
                "USER",
                session.subject(),
                emailSent ? "EMAIL_SENT" : "REDIRECT_READY",
                toJson(Map.of("method", normalizedType, "realm", realmSlug))
        ));
        String redirectUrl = stripTrailingSlashes(keycloakProperties.getPublicBaseUrl())
                + "/realms/" + realmSlug + "/account/#/security/signingin";
        String aiaUrl = "/oauth2/authorization/" + realmSlug + "?kc_action=" + kcAction;
        return ResponseEntity.ok(Map.of(
                "emailSent", emailSent,
                "aiaUrl", aiaUrl,
                "redirectUrl", redirectUrl,
                "action", kcAction
        ));
    }

    @PostMapping("/api/v1/auth/security/mfa/disable-totp")
    public ResponseEntity<Map<String, Object>> disableOwnTotp(Authentication authentication) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        requireSelfServiceStepUp(authentication);
        String realmSlug = extractRealmSlug(session.issuer());
        if (!StringUtils.hasText(realmSlug)) {
            throw new ForbiddenException("Unable to determine user realm");
        }
        String mfaPolicy = resolveTenantMfaPolicy(session.tenantId(), realmSlug);
        boolean mfaRequiredForRole = isMfaRequiredForPersona(mfaPolicy, session.persona());

        List<KeycloakAdminGateway.KeycloakUserCredential> creds =
                keycloakAdminGateway.listUserCredentials(realmSlug, session.subject());
        List<KeycloakAdminGateway.KeycloakUserCredential> totpCreds = creds.stream()
                .filter(PublicTrustAndSecurityController::isTotpCredential)
                .toList();
        boolean hasPasskeyBackup = creds.stream().anyMatch(PublicTrustAndSecurityController::isPasskeyCredential);

        if (mfaRequiredForRole && !hasPasskeyBackup) {
            throw new ConflictException(
                    "MFA_REQUIRED_BY_POLICY: Chính sách bảo mật hiện tại yêu cầu tối thiểu 1 phương thức xác thực 2 bước. Hãy thêm Passkey dự phòng hoặc chuyển chính sách đơn vị sang Tắt/Tùy chọn trước khi tắt OTP."
            );
        }

        for (KeycloakAdminGateway.KeycloakUserCredential cred : totpCreds) {
            keycloakAdminGateway.deleteUserCredential(realmSlug, session.subject(), cred.id());
        }
        keycloakAdminGateway.removeUserRequiredAction(realmSlug, session.subject(), "CONFIGURE_TOTP");

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                session.issuer(),
                session.subject(),
                session.tenantId(),
                "SELF_TOTP_DISABLED",
                "USER",
                session.subject(),
                "DISABLED",
                toJson(Map.of("realm", realmSlug, "removedCount", totpCreds.size(), "hasPasskeyBackup", hasPasskeyBackup))
        ));
        return ResponseEntity.ok(Map.of("disabled", true, "removedCount", totpCreds.size()));
    }

    @DeleteMapping("/api/v1/auth/security/mfa/credentials/{credentialId}")
    public ResponseEntity<Map<String, Object>> removeOwnMfaCredential(
            @PathVariable("credentialId") String credentialId,
            Authentication authentication
    ) {
        if (!StringUtils.hasText(credentialId) || credentialId.length() > 128) {
            throw new IllegalArgumentException("Invalid credentialId");
        }
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        requireSelfServiceStepUp(authentication);
        String realmSlug = extractRealmSlug(session.issuer());
        if (!StringUtils.hasText(realmSlug)) {
            throw new ForbiddenException("Unable to determine user realm");
        }
        String mfaPolicy = resolveTenantMfaPolicy(session.tenantId(), realmSlug);
        boolean mfaRequiredForRole = isMfaRequiredForPersona(mfaPolicy, session.persona());

        List<KeycloakAdminGateway.KeycloakUserCredential> creds =
                keycloakAdminGateway.listUserCredentials(realmSlug, session.subject());
        KeycloakAdminGateway.KeycloakUserCredential target = creds.stream()
                .filter(c -> credentialId.equals(c.id()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Credential not found: " + credentialId));

        boolean targetIsTotp = isTotpCredential(target);
        boolean targetIsPasskey = isPasskeyCredential(target);
        if (!targetIsTotp && !targetIsPasskey) {
            throw new ForbiddenException("Only OTP or Passkey MFA credentials can be removed from this endpoint");
        }

        long remainingMfaFactors = creds.stream()
                .filter(c -> !credentialId.equals(c.id()))
                .filter(c -> isTotpCredential(c) || isPasskeyCredential(c))
                .count();
        if (mfaRequiredForRole && remainingMfaFactors == 0) {
            throw new ConflictException(
                    "MFA_REQUIRED_BY_POLICY: Chính sách bảo mật hiện tại yêu cầu tối thiểu 1 phương thức xác thực 2 bước. Hãy thêm phương thức khác trước khi gỡ phương thức cuối cùng."
            );
        }

        keycloakAdminGateway.deleteUserCredential(realmSlug, session.subject(), credentialId);
        if (targetIsTotp && !mfaRequiredForRole) {
            keycloakAdminGateway.removeUserRequiredAction(realmSlug, session.subject(), "CONFIGURE_TOTP");
        }

        auditService.record(new AuditRecordCmd(
                CorrelationIdFilter.currentCorrelationId(),
                null,
                session.issuer(),
                session.subject(),
                session.tenantId(),
                "SELF_MFA_CREDENTIAL_REMOVED",
                "USER",
                credentialId,
                "REMOVED",
                toJson(Map.of(
                        "realm", realmSlug,
                        "credentialType", target.type() != null ? target.type() : "",
                        "remainingMfaFactors", remainingMfaFactors
                ))
        ));
        return ResponseEntity.ok(Map.of("removed", true, "credentialId", credentialId));
    }

    @GetMapping("/api/v1/auth/security/push/config")
    public PushConfigResponse pushConfig(Authentication authentication) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        int count = webPushSubscriptionRepository
                .findByUserIssuerAndUserSubject(session.issuer(), session.subject())
                .size();
        return new PushConfigResponse(
                webPushDispatchService.isConfigured(),
                webPushDispatchService.getVapidPublicKey(),
                count
        );
    }

    @PostMapping("/api/v1/auth/security/push/test")
    public WebPushDispatchService.PushDispatchSummary testPush(Authentication authentication) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        return webPushDispatchService.sendToUser(
                session.issuer(),
                session.subject(),
                "QTS Identity · Kiểm tra Thông báo đẩy",
                "Kết nối Web Push VAPID (RFC 8291/8292) đang hoạt động bình thường trên thiết bị của bạn.",
                "/#/security",
                "qts-sso-test"
        );
    }

    @PostMapping("/api/v1/auth/security/push/subscribe")
    public ResponseEntity<Map<String, Object>> subscribePush(
            @Valid @RequestBody PushSubscribeRequest body,
            HttpServletRequest servletRequest,
            Authentication authentication
    ) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        String endpoint = body.endpoint().trim();
        WebPushDispatchService.validatePushEndpoint(endpoint);
        Instant now = Instant.now();
        String rawUa = servletRequest != null ? servletRequest.getHeader("User-Agent") : null;
        final String safeUa = (rawUa != null && rawUa.length() > 500) ? rawUa.substring(0, 500) : rawUa;
        WebPushSubscriptionEntity entity = webPushSubscriptionRepository.findByEndpoint(endpoint)
                .map(existing -> {
                    boolean sameOwner = session.issuer().equals(existing.getUserIssuer())
                            && session.subject().equals(existing.getUserSubject());
                    if (!sameOwner) {
                        throw new vn.company.sso.management.exception.ConflictException(
                                "Push endpoint is already registered to another user"
                        );
                    }
                    existing.setTenantId(session.tenantId());
                    existing.setP256dh(body.p256dh().trim());
                    existing.setAuthSecret(body.auth().trim());
                    existing.setUserAgent(safeUa);
                    existing.setLastUsedAt(now);
                    return existing;
                })
                .orElseGet(() -> {
                    int existingCount = webPushSubscriptionRepository
                            .findByUserIssuerAndUserSubject(session.issuer(), session.subject())
                            .size();
                    if (existingCount >= MAX_PUSH_SUBSCRIPTIONS_PER_USER) {
                        throw new ConflictException(
                                "Maximum of " + MAX_PUSH_SUBSCRIPTIONS_PER_USER
                                        + " push notification devices reached; remove an old device first."
                        );
                    }
                    return new WebPushSubscriptionEntity(
                            java.util.UUID.randomUUID(),
                            session.issuer(),
                            session.subject(),
                            session.tenantId(),
                            endpoint,
                            body.p256dh().trim(),
                            body.auth().trim(),
                            safeUa,
                            now,
                            now
                    );
                });
        webPushSubscriptionRepository.saveAndFlush(entity);
        return ResponseEntity.ok(Map.of("subscribed", true, "id", entity.getId().toString()));
    }

    private void requireSelfServiceStepUp(Authentication authentication) {
        Instant authTime = null;
        String acr = null;
        if (authentication instanceof org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken oauth2
                && oauth2.getPrincipal() instanceof org.springframework.security.oauth2.core.oidc.user.OidcUser oidc) {
            authTime = extractInstantClaim(oidc.getClaim("auth_time"));
            if (authTime == null && oidc.getIdToken() != null) {
                authTime = oidc.getIdToken().getIssuedAt();
            }
            Object acrClaim = oidc.getClaim("acr");
            acr = acrClaim != null ? String.valueOf(acrClaim).trim() : null;
        } else if (authentication instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwtAuth) {
            authTime = extractInstantClaim(jwtAuth.getToken().getClaim("auth_time"));
            Object acrClaim = jwtAuth.getToken().getClaim("acr");
            acr = acrClaim != null ? String.valueOf(acrClaim).trim() : null;
        }
        stepUpMfaGuard.requireStepUp(authTime, acr, StepUpOperation.POLICY_CHANGE);
    }

    private static Instant extractInstantClaim(Object claim) {
        if (claim == null) return null;
        if (claim instanceof Instant instant) return instant;
        if (claim instanceof Number num) return Instant.ofEpochSecond(num.longValue());
        try {
            return Instant.ofEpochSecond(Long.parseLong(String.valueOf(claim).trim()));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    @DeleteMapping("/api/v1/auth/security/push/subscribe")
    public ResponseEntity<Map<String, Object>> unsubscribePush(
            @RequestParam("endpoint") String endpoint,
            Authentication authentication
    ) {
        SessionContextService.SessionContextResponse session = sessionContextService.resolveSession(authentication);
        webPushSubscriptionRepository.findByEndpoint(endpoint.trim())
                .filter(e -> session.issuer().equals(e.getUserIssuer()) && session.subject().equals(e.getUserSubject()))
                .ifPresent(webPushSubscriptionRepository::delete);
        return ResponseEntity.ok(Map.of("unsubscribed", true));
    }

    private String resolveTenantMfaPolicy(java.util.UUID tenantId, String realmSlug) {
        if (tenantId == null) {
            return "platform".equalsIgnoreCase(realmSlug) ? "REQUIRED_ALL" : "RISK_BASED";
        }
        return tenantRepository.findById(tenantId)
                .map(TenantEntity::getMfaPolicy)
                .orElse("RISK_BASED");
    }

    private static boolean isTotpCredential(KeycloakAdminGateway.KeycloakUserCredential c) {
        return c != null && c.type() != null
                && ("otp".equalsIgnoreCase(c.type()) || "totp".equalsIgnoreCase(c.type()));
    }

    private static boolean isPasskeyCredential(KeycloakAdminGateway.KeycloakUserCredential c) {
        return c != null && c.type() != null
                && c.type().toLowerCase(Locale.ROOT).contains("webauthn");
    }

    private static boolean isMfaRequiredForPersona(String mfaPolicy, String persona) {
        if ("DISABLED".equalsIgnoreCase(mfaPolicy) || "OPTIONAL".equalsIgnoreCase(mfaPolicy)) {
            return false;
        }
        if ("REQUIRED_ALL".equalsIgnoreCase(mfaPolicy)) {
            return true;
        }
        return persona != null && HIGH_PRIVILEGE_PERSONAS.contains(persona.toUpperCase(Locale.ROOT));
    }

    private static String extractRealmSlug(String issuer) {
        if (!StringUtils.hasText(issuer)) {
            return null;
        }
        int idx = issuer.indexOf("/realms/");
        if (idx < 0) {
            return null;
        }
        String tail = issuer.substring(idx + "/realms/".length());
        int slash = tail.indexOf('/');
        return (slash >= 0 ? tail.substring(0, slash) : tail).trim();
    }

    private static String stripTrailingSlashes(String value) {
        if (value == null) return "";
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') end--;
        return value.substring(0, end);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    public record MfaSetupRequest(@NotBlank String method) {
    }

    public record PushSubscribeRequest(
            @NotBlank String endpoint,
            @NotBlank String p256dh,
            @NotBlank String auth
    ) {
    }

    public record PushConfigResponse(
            boolean vapidConfigured,
            String vapidPublicKey,
            int subscribedDevices
    ) {
    }

    public record ServiceHealthItem(
            String code,
            String name,
            String status,
            long latencyMs,
            String detail,
            String impactGroup
    ) {
    }

    public record SecurityControlItem(
            String code,
            String title,
            String status,
            String description,
            String specUrl
    ) {
    }

    public record TrustStatusResponse(
            String overallStatus,
            Instant checkedAt,
            String uptimeTarget,
            String platformVersion,
            long activeTenants,
            long activeApps,
            List<ServiceHealthItem> services,
            List<SecurityControlItem> controls
    ) {
    }

    public record PublicBrandingResponse(
            boolean matched,
            String tenantSlug,
            String displayName,
            String logoUrl,
            String primaryColor,
            String mfaPolicy
    ) {
        static PublicBrandingResponse unmatched() {
            return new PublicBrandingResponse(false, null, null, null, null, "RISK_BASED");
        }
    }

    public record ActiveSessionView(
            String id,
            String ipAddress,
            Instant startedAt,
            Instant lastAccessAt,
            List<String> clients,
            boolean current
    ) {
    }

    public record SecurityCredentialView(
            String id,
            String type,
            String label,
            Instant createdAt
    ) {
    }

    public record UserSecurityOverviewResponse(
            String accountLabel,
            String persona,
            String realmSlug,
            String mfaPolicy,
            boolean mfaRequiredForRole,
            boolean hasTotp,
            boolean hasPasskey,
            int securityScore,
            boolean keycloakSynced,
            List<ActiveSessionView> sessions,
            List<SecurityCredentialView> credentials,
            String enrollPasskeyUrl,
            String enrollTotpUrl,
            String accountConsoleUrl,
            String currentSessionId
    ) {
    }
}
