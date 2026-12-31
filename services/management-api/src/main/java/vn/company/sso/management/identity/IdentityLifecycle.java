package vn.company.sso.management.identity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakOperationException;
import vn.company.sso.management.keycloak.KeycloakUserRequest;
import vn.company.sso.management.outbox.OutboxService;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.CorrelationIdFilter;
import vn.company.sso.management.tenant.TenantEntity;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Deep module concentrating identity provisioning, profile updates, commercial seat & email-domain
 * guardrails, Keycloak synchronization, monotonic outbox publishing, and onboarding email auditing.
 */
@Component
public class IdentityLifecycle {

    private static final Logger log = LoggerFactory.getLogger(IdentityLifecycle.class);
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final IdentityRecordRepository identityRecordRepository;
    private final KeycloakAdminGateway keycloakAdminGateway;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public IdentityLifecycle(
            IdentityRecordRepository identityRecordRepository,
            KeycloakAdminGateway keycloakAdminGateway,
            OutboxService outboxService,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.keycloakAdminGateway = Objects.requireNonNull(keycloakAdminGateway);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.auditService = Objects.requireNonNull(auditService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
    }

    /**
     * Enforces commercial Enterprise guardrails (allowedEmailDomains & seatLimit) at one seam.
     */
    public void assertCommercialQuotas(TenantEntity tenant, String email, boolean creatingNewActiveSeat) {
        Objects.requireNonNull(tenant, "tenant must not be null");
        if (StringUtils.hasText(email)) {
            List<String> allowedDomains = parseAllowedDomains(tenant.getAllowedEmailDomains());
            if (!allowedDomains.isEmpty()) {
                String domain = extractEmailDomain(email);
                if (domain == null || !allowedDomains.contains(domain)) {
                    throw new ForbiddenException(
                            "EMAIL_DOMAIN_NOT_ALLOWED: Email domain '" + (domain != null ? domain : "")
                                    + "' is not permitted for enterprise " + tenant.getSlug()
                    );
                }
            }
        }
        if (creatingNewActiveSeat && tenant.getSeatLimit() != null && tenant.getSeatLimit() > 0) {
            long activeSeats = countActiveSeats(tenant.getId());
            if (activeSeats >= tenant.getSeatLimit()) {
                throw new ForbiddenException(
                        "SEAT_LIMIT_REACHED: Enterprise " + tenant.getSlug() + " has reached its seat limit ("
                                + activeSeats + "/" + tenant.getSeatLimit() + ")"
                );
            }
        }
    }

    public long countActiveSeats(UUID tenantId) {
        return identityRecordRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .filter(i -> i.getStatus() == IdentityStatus.ACTIVE)
                .count();
    }

    public IdentityRecordEntity provision(ProvisionCmd cmd) {
        Objects.requireNonNull(cmd, "cmd must not be null");
        TenantEntity tenant = Objects.requireNonNull(cmd.tenant(), "tenant must not be null");

        String employeeCode = cmd.employeeCode().trim();
        String email = cmd.email().trim().toLowerCase(Locale.ROOT);
        String firstName = cmd.firstName().trim();
        String lastName = cmd.lastName().trim();
        String fullName = HrmSyncService.composeFullName(firstName, lastName, employeeCode);

        assertCommercialQuotas(tenant, email, true);

        if (identityRecordRepository.existsByTenantIdAndEmployeeCodeIgnoreCase(tenant.getId(), employeeCode)) {
            throw new ConflictException(
                    "Mã nhân sự '" + employeeCode + "' đã tồn tại trong đơn vị này. Hãy dùng mã khác hoặc cập nhật tài khoản hiện có."
            );
        }
        if (identityRecordRepository.existsByTenantIdAndEmailIgnoreCase(tenant.getId(), email)) {
            throw new ConflictException(
                    "Email '" + email + "' đã được dùng cho một tài khoản khác trong đơn vị này."
            );
        }

        boolean hasTempPassword = StringUtils.hasText(cmd.temporaryPassword());
        if (hasTempPassword) {
            validateTemporaryPassword(cmd.temporaryPassword());
        }

        boolean mfaDisabled = "DISABLED".equalsIgnoreCase(tenant.getMfaPolicy());
        boolean requireMfaOnFirstLogin = !mfaDisabled
                && (cmd.companyOwner() || "REQUIRED_ALL".equalsIgnoreCase(tenant.getMfaPolicy()));
        List<String> requiredActions = requireMfaOnFirstLogin
                ? HrmSyncService.ONBOARDING_REQUIRED_ACTIONS
                : List.of("UPDATE_PASSWORD");

        String subject;
        try {
            subject = keycloakAdminGateway.createUser(
                    tenant.getSlug(),
                    new KeycloakUserRequest(
                            employeeCode,
                            email,
                            firstName,
                            lastName,
                            true,
                            requiredActions
                    )
            );
        } catch (KeycloakOperationException ex) {
            if (ex.getHttpStatus() == 409) {
                throw new ConflictException(
                        "Tài khoản với mã nhân sự '" + employeeCode + "' hoặc email '" + email
                                + "' đã tồn tại trên hệ thống xác thực của đơn vị này."
                );
            }
            throw ex;
        }

        String correlationId = CorrelationIdFilter.currentCorrelationId();
        if (hasTempPassword) {
            try {
                keycloakAdminGateway.setTemporaryPassword(tenant.getSlug(), subject, cmd.temporaryPassword().trim());
            } catch (RuntimeException ex) {
                try {
                    keycloakAdminGateway.deleteUser(tenant.getSlug(), subject);
                } catch (RuntimeException cleanupEx) {
                    log.warn("Failed to rollback Keycloak user after setTemporaryPassword failure: {}", cleanupEx.getMessage());
                }
                throw ex;
            }
        } else {
            try {
                keycloakAdminGateway.sendExecuteActionsEmail(
                        tenant.getSlug(),
                        subject,
                        requiredActions
                );
            } catch (RuntimeException ex) {
                log.warn("Failed to send onboarding email for tenant={} employeeCode={} sub={}: {}",
                        tenant.getSlug(), employeeCode, subject, ex.getMessage());
                recordAudit(correlationId, cmd.actor(), tenant.getId(), cmd.auditAction() + "_EMAIL", subject, "WARNING",
                        Map.of(
                                "employeeCode", employeeCode,
                                "subject", subject,
                                "warning", "execute_actions_email_failed",
                                "error", ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName()
                        ));
            }
        }

        IdentityRecordEntity saved;
        try {
            saved = Objects.requireNonNull(transactionTemplate.execute(tx -> {
                Instant now = Instant.now();
                IdentityRecordEntity created = new IdentityRecordEntity(
                        UUID.randomUUID(),
                        tenant.getId(),
                        employeeCode,
                        tenant.getIssuerUrl(),
                        subject,
                        email,
                        fullName,
                        cmd.identitySource(),
                        1L,
                        IdentityStatus.ACTIVE,
                        false,
                        now,
                        now
                );
                created.setTempPasswordPending(hasTempPassword);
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
                payload.put("identitySource", created.getIdentitySource().name());
                if (cmd.companyOwner()) {
                    payload.put("companyOwner", true);
                }
                payload.put("reason", cmd.outboxReason());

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
        } catch (RuntimeException ex) {
            try {
                keycloakAdminGateway.deleteUser(tenant.getSlug(), subject);
            } catch (RuntimeException cleanupEx) {
                log.error("Failed compensating Keycloak deleteUser for orphaned user tenant={} sub={}: {}",
                        tenant.getSlug(), subject, cleanupEx.getMessage());
            }
            throw ex;
        }

        recordAudit(correlationId, cmd.actor(), tenant.getId(), cmd.auditAction(), saved.getId().toString(), "SUCCESS",
                Map.of("employeeCode", employeeCode, "email", email, "subject", subject,
                        "identitySource", saved.getIdentitySource().name()));
        return saved;
    }

    /**
     * Validates enterprise password complexity (matches Keycloak realm policy:
     * length>=12, uppercase, lowercase, digit, special char) before touching Keycloak.
     */
    public static String validateTemporaryPassword(String rawPassword) {
        if (!StringUtils.hasText(rawPassword)) {
            throw new IllegalArgumentException("Mật khẩu tạm không được để trống.");
        }
        String trimmed = rawPassword.trim();
        boolean hasUpper = trimmed.chars().anyMatch(Character::isUpperCase);
        boolean hasLower = trimmed.chars().anyMatch(Character::isLowerCase);
        boolean hasDigit = trimmed.chars().anyMatch(Character::isDigit);
        boolean hasSpecial = trimmed.chars().anyMatch(ch -> !Character.isLetterOrDigit(ch));
        if (trimmed.length() < 12 || !hasUpper || !hasLower || !hasDigit || !hasSpecial) {
            throw new IllegalArgumentException(
                    "Mật khẩu tạm phải có tối thiểu 12 ký tự, gồm chữ hoa, chữ thường, chữ số và ký tự đặc biệt."
            );
        }
        return trimmed;
    }

    /**
     * Sets (or resets) a temporary password on an existing identity in Keycloak,
     * enables the user if needed, clears brute-force lockouts, and marks tempPasswordPending=true.
     */
    public IdentityRecordEntity assignTemporaryPassword(
            AdminPrincipal actor,
            TenantEntity tenant,
            IdentityRecordEntity user,
            String rawTemporaryPassword
    ) {
        Objects.requireNonNull(tenant, "tenant must not be null");
        Objects.requireNonNull(user, "user must not be null");
        if (!Objects.equals(user.getTenantId(), tenant.getId())) {
            throw new ForbiddenException("Cross-tenant identity access denied");
        }
        if (user.getStatus() == IdentityStatus.DELETED || user.getStatus() == IdentityStatus.DELETING) {
            throw new ConflictException("Cannot set temporary password for a DELETED/DELETING employee");
        }

        String validPassword = validateTemporaryPassword(rawTemporaryPassword);
        keycloakAdminGateway.setTemporaryPassword(tenant.getSlug(), user.getSubject(), validPassword);

        IdentityRecordEntity saved = Objects.requireNonNull(transactionTemplate.execute(tx -> {
            IdentityRecordEntity managed = identityRecordRepository.findById(user.getId())
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + user.getId()));
            if (managed.getStatus() == IdentityStatus.DISABLED) {
                managed.setStatus(IdentityStatus.ACTIVE);
            }
            managed.setTempPasswordPending(true);
            managed.setUpdatedAt(Instant.now());
            return identityRecordRepository.saveAndFlush(managed);
        }));

        recordAudit(
                CorrelationIdFilter.currentCorrelationId(),
                actor,
                tenant.getId(),
                "TEMP_PASSWORD_SET",
                saved.getId().toString(),
                "SUCCESS",
                Map.of("employeeCode", saved.getEmployeeCode(), "subject", saved.getSubject())
        );
        return saved;
    }

    public java.util.Optional<List<String>> fetchKeycloakRequiredActions(String realmSlug, String subject) {
        return keycloakAdminGateway.getUserRequiredActions(realmSlug, subject);
    }

    public IdentityRecordEntity updateProfile(UpdateProfileCmd cmd) {
        Objects.requireNonNull(cmd, "cmd must not be null");
        TenantEntity tenant = Objects.requireNonNull(cmd.tenant(), "tenant must not be null");
        IdentityRecordEntity user = identityRecordRepository.findById(cmd.identityId())
                .orElseThrow(() -> new NotFoundException("Identity not found: " + cmd.identityId()));
        if (!Objects.equals(user.getTenantId(), tenant.getId())) {
            throw new ForbiddenException("Cross-tenant identity access denied");
        }
        if (user.getStatus() == IdentityStatus.DELETED) {
            throw new ConflictException("Cannot update a DELETED employee");
        }
        if (cmd.expectedVersion() != null && !Objects.equals(user.getVersion(), cmd.expectedVersion())) {
            throw new ConflictException(
                    "Optimistic lock conflict for identity " + cmd.identityId()
                            + ": expected version " + cmd.expectedVersion() + " but found " + user.getVersion()
            );
        }

        String updatedEmail = StringUtils.hasText(cmd.email())
                ? cmd.email().trim().toLowerCase(Locale.ROOT)
                : user.getEmail();
        assertCommercialQuotas(tenant, updatedEmail, false);

        String firstName = StringUtils.hasText(cmd.firstName())
                ? cmd.firstName().trim()
                : HrmSyncService.firstPart(user.getFullName());
        String lastName = StringUtils.hasText(cmd.lastName())
                ? cmd.lastName().trim()
                : HrmSyncService.lastPart(user.getFullName());
        String updatedFullName = (StringUtils.hasText(cmd.firstName()) || StringUtils.hasText(cmd.lastName()))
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

        IdentityRecordEntity saved = Objects.requireNonNull(transactionTemplate.execute(tx -> {
            IdentityRecordEntity managed = identityRecordRepository.findById(cmd.identityId())
                    .orElseThrow(() -> new NotFoundException("Identity not found: " + cmd.identityId()));
            if (cmd.expectedVersion() != null && !Objects.equals(managed.getVersion(), cmd.expectedVersion())) {
                throw new ConflictException(
                        "Optimistic lock conflict for identity " + cmd.identityId()
                                + ": expected version " + cmd.expectedVersion() + " but found " + managed.getVersion()
                );
            }
            managed.setEmail(updatedEmail);
            managed.setFullName(updatedFullName);
            managed.setSourceVersion(managed.getSourceVersion() + 1L);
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
            payload.put("reason", cmd.outboxReason());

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
            return managed;
        }));

        recordAudit(CorrelationIdFilter.currentCorrelationId(), cmd.actor(), tenant.getId(),
                cmd.auditAction(), saved.getId().toString(), "SUCCESS",
                Map.of("employeeCode", saved.getEmployeeCode(), "email", updatedEmail, "fullName", updatedFullName));
        return saved;
    }

    public List<String> parseAllowedDomains(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, STRING_LIST_TYPE).stream()
                    .filter(StringUtils::hasText)
                    .map(d -> d.trim().toLowerCase(Locale.ROOT))
                    .distinct()
                    .toList();
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    public static String extractEmailDomain(String email) {
        if (!StringUtils.hasText(email)) {
            return null;
        }
        String trimmed = email.trim().toLowerCase(Locale.ROOT);
        int at = trimmed.lastIndexOf('@');
        if (at <= 0 || at >= trimmed.length() - 1) {
            return null;
        }
        return trimmed.substring(at + 1);
    }

    private void recordAudit(
            String correlationId,
            AdminPrincipal actor,
            UUID tenantId,
            String action,
            String targetId,
            String outcome,
            Map<String, Object> details
    ) {
        String detailsJson;
        try {
            detailsJson = objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException e) {
            detailsJson = "{}";
        }
        auditService.record(new AuditRecordCmd(
                correlationId,
                null,
                actor != null ? actor.issuer() : null,
                actor != null ? actor.subject() : null,
                tenantId,
                action,
                "IDENTITY",
                targetId,
                outcome,
                detailsJson
        ));
    }

    public record ProvisionCmd(
            AdminPrincipal actor,
            TenantEntity tenant,
            String employeeCode,
            String email,
            String firstName,
            String lastName,
            IdentitySource identitySource,
            boolean companyOwner,
            String auditAction,
            String outboxReason,
            String temporaryPassword
    ) {
        public ProvisionCmd(
                AdminPrincipal actor,
                TenantEntity tenant,
                String employeeCode,
                String email,
                String firstName,
                String lastName,
                IdentitySource identitySource,
                boolean companyOwner,
                String auditAction,
                String outboxReason
        ) {
            this(actor, tenant, employeeCode, email, firstName, lastName, identitySource, companyOwner, auditAction, outboxReason, null);
        }
    }

    public record UpdateProfileCmd(
            AdminPrincipal actor,
            TenantEntity tenant,
            UUID identityId,
            String email,
            String firstName,
            String lastName,
            Long expectedVersion,
            String auditAction,
            String outboxReason
    ) {
    }
}
