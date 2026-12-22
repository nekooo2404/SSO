package vn.company.sso.crm.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.company.sso.crm.config.CrmProperties;
import vn.company.sso.crm.domain.CrmLocalUserEntity;
import vn.company.sso.crm.domain.CrmLocalUserRepository;
import vn.company.sso.crm.domain.CrmProcessedEventEntity;
import vn.company.sso.crm.domain.CrmProcessedEventRepository;
import vn.company.sso.crm.domain.CrmRevokedSessionEntity;
import vn.company.sso.crm.domain.CrmRevokedSessionRepository;
import vn.company.sso.sdk.authz.LocalAuthorizationService;
import vn.company.sso.sdk.lifecycle.DeliveryAckPayload;
import vn.company.sso.sdk.lifecycle.LifecycleEventEnvelope;
import vn.company.sso.sdk.lifecycle.LifecycleEventProcessor;
import vn.company.sso.sdk.lifecycle.LifecycleStateStore;
import vn.company.sso.sdk.lifecycle.ProcessOutcome;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class CrmLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(CrmLifecycleService.class);
    private static final Set<String> USER_UPSERT_EVENT_TYPES = Set.of(
            "USER_CREATED",
            "USER_UPDATED",
            "USER_DISABLED",
            "USER_SUSPENDED",
            "USER_REVOKED",
            "USER_DELETED",
            "USER_ENABLED"
    );

    private final CrmLocalUserRepository localUserRepository;
    private final CrmProcessedEventRepository processedEventRepository;
    private final CrmRevokedSessionRepository revokedSessionRepository;
    private final LocalAuthorizationService authorizationService;
    private final CrmProperties crmProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final LifecycleEventProcessor processor;

    public CrmLifecycleService(
            CrmLocalUserRepository localUserRepository,
            CrmProcessedEventRepository processedEventRepository,
            CrmRevokedSessionRepository revokedSessionRepository,
            LocalAuthorizationService authorizationService,
            CrmProperties crmProperties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.localUserRepository = localUserRepository;
        this.processedEventRepository = processedEventRepository;
        this.revokedSessionRepository = revokedSessionRepository;
        this.authorizationService = authorizationService;
        this.crmProperties = crmProperties;
        this.objectMapper = objectMapper;
        this.clock = clock;

        LifecycleStateStore stateStore = new LifecycleStateStore() {
            @Override
            public boolean isEventProcessed(String eventId) {
                return processedEventRepository.existsById(eventId);
            }

            @Override
            public Optional<Long> getLastEventVersion(String issuer, String subject) {
                return localUserRepository.findByIssuerAndSubject(issuer, subject)
                        .map(CrmLocalUserEntity::getLastEventVersion);
            }

            @Override
            public void markEventProcessed(String eventId, String issuer, String subject, long eventVersion) {
                processedEventRepository.saveAndFlush(new CrmProcessedEventEntity(
                        eventId,
                        issuer,
                        subject,
                        eventVersion,
                        clock.instant()
                ));
            }
        };

        // Pass null for authorizationService so cache eviction runs strictly post-commit
        // (via TransactionSynchronization.afterCommit and post-commit listener hook)
        this.processor = new LifecycleEventProcessor(
                stateStore,
                this::applyEvent,
                null,
                clock
        );
    }

    @Transactional
    public ProcessOutcome processEventTransactional(LifecycleEventEnvelope event) {
        ProcessOutcome outcome = processor.process(event);
        if (outcome == ProcessOutcome.PROCESSED) {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        invalidateAuthorizationCache(event);
                    }
                });
            } else {
                invalidateAuthorizationCache(event);
            }
        }
        return outcome;
    }

    public void invalidateAuthorizationCache(LifecycleEventEnvelope event) {
        if (event == null || authorizationService == null) {
            return;
        }
        if (event.isSubjectScoped()) {
            authorizationService.invalidateUser(event.issuer(), event.subject());
        }
        String eventType = event.eventType() == null ? "" : event.eventType().trim().toUpperCase(Locale.ROOT);
        if (!event.isSubjectScoped() || eventType.startsWith("TENANT_") || "APP_DETACHED".equals(eventType)) {
            String tenantSlug = (event.tenantSlug() != null && !event.tenantSlug().isBlank())
                    ? event.tenantSlug().trim()
                    : crmProperties.getSso().getTenantSlug();
            if (tenantSlug != null && !tenantSlug.isBlank()) {
                authorizationService.invalidateTenant(tenantSlug);
            }
        }
    }

    public DeliveryAckPayload buildDeliveryAck(LifecycleEventEnvelope event) {
        return processor.buildDeliveryAck(
                event,
                crmProperties.getSso().getApplicationId(),
                crmProperties.getSso().getConsumerAppCode()
        );
    }

    private void applyEvent(LifecycleEventEnvelope event) {
        String eventType = event.eventType() == null
                ? ""
                : event.eventType().trim().toUpperCase(Locale.ROOT);
        Instant now = clock.instant();

        if (eventType.startsWith("TENANT_")) {
            applyTenantEvent(event, eventType, now);
            return;
        }

        if ("APP_DETACHED".equals(eventType)) {
            applyAppDetachedEvent(event, now);
            return;
        }

        if ("SESSION_REVOKED".equals(eventType)) {
            applySessionRevokedEvent(event, now);
            return;
        }

        // Guard crm_local_users upsert strictly to USER_* lifecycle events (never create phantom rows)
        if (!USER_UPSERT_EVENT_TYPES.contains(eventType)) {
            log.info("Ignoring non-user lifecycle eventId={} type={}", event.eventId(), eventType);
            return;
        }

        if (!event.isSubjectScoped()) {
            log.info("Skipping non-subject user lifecycle eventId={} type={}", event.eventId(), eventType);
            return;
        }

        PayloadProfile profile = extractProfile(event.payloadJson());
        String tenantSlug = (event.tenantSlug() != null && !event.tenantSlug().isBlank())
                ? event.tenantSlug().trim()
                : crmProperties.getSso().getTenantSlug();

        CrmLocalUserEntity user = localUserRepository
                .findByIssuerAndSubject(event.issuer(), event.subject())
                .orElseGet(() -> new CrmLocalUserEntity(
                        UUID.randomUUID(),
                        event.issuer(),
                        event.subject(),
                        tenantSlug,
                        profile.email(),
                        profile.fullName(),
                        true,
                        true,
                        false,
                        0L,
                        0L,
                        null,
                        now,
                        now
                ));

        if (profile.email() != null && !profile.email().isBlank()) {
            user.setEmail(profile.email());
        }
        if (profile.fullName() != null && !profile.fullName().isBlank()) {
            user.setFullName(profile.fullName());
        }
        user.setTenantSlug(tenantSlug);

        switch (eventType) {
            case "USER_DISABLED", "USER_SUSPENDED", "USER_REVOKED", "USER_DELETED" -> {
                // Lock local user and advance sessionsRevokedBefore so pre-disable JWTs never revive after USER_ENABLED
                user.setActive(false);
                advanceSessionsRevokedBefore(user, now);
                if (profile.sid() != null) {
                    recordRevokedSid(profile.sid(), event.issuer(), event.subject(), now);
                }
            }
            case "USER_ENABLED" -> {
                // Unlock user without auto-granting ANY local permissions and without clearing tenantActive or sessionsRevokedBefore
                user.setActive(true);
            }
            case "USER_CREATED", "USER_UPDATED" -> {
                // Upsert identity profile with ZERO default grants
                if (profile.status() != null) {
                    String st = profile.status().trim().toUpperCase(Locale.ROOT);
                    if ("DISABLED".equals(st) || "SUSPENDED".equals(st) || "DELETED".equals(st) || "DELETING".equals(st)) {
                        user.setActive(false);
                        advanceSessionsRevokedBefore(user, now);
                    } else if ("ACTIVE".equals(st)) {
                        user.setActive(true);
                    }
                }
            }
            default -> {
                // Guarded by USER_UPSERT_EVENT_TYPES above
            }
        }

        user.setLastEventVersion(event.eventVersion());
        user.setUpdatedAt(now);
        localUserRepository.saveAndFlush(user);
    }

    private void applyTenantEvent(LifecycleEventEnvelope event, String eventType, Instant now) {
        String tenantSlug = (event.tenantSlug() != null && !event.tenantSlug().isBlank())
                ? event.tenantSlug().trim()
                : crmProperties.getSso().getTenantSlug();
        boolean tenantActive;
        if ("TENANT_SUSPENDED".equals(eventType) || "TENANT_DELETED".equals(eventType) || "TENANT_DISABLED".equals(eventType)) {
            tenantActive = false;
        } else if ("TENANT_ACTIVATED".equals(eventType) || "TENANT_ENABLED".equals(eventType)) {
            tenantActive = true;
        } else {
            return;
        }
        List<CrmLocalUserEntity> users = localUserRepository.findByTenantSlug(tenantSlug);
        for (CrmLocalUserEntity user : users) {
            user.setTenantActive(tenantActive);
            if (!tenantActive) {
                advanceSessionsRevokedBefore(user, now);
            }
            user.setUpdatedAt(now);
        }
        if (!users.isEmpty()) {
            localUserRepository.saveAllAndFlush(users);
        }
    }

    private void applyAppDetachedEvent(LifecycleEventEnvelope event, Instant now) {
        PayloadProfile profile = extractProfile(event.payloadJson());
        if (!isAppDetachedForDemoCrm(event, profile)) {
            log.info("Ignoring APP_DETACHED eventId={} targeting another app (subject={}, clientId={}, applicationId={})",
                    event.eventId(), event.subject(), profile.clientId(), profile.applicationId());
            return;
        }
        String tenantSlug = (event.tenantSlug() != null && !event.tenantSlug().isBlank())
                ? event.tenantSlug().trim()
                : crmProperties.getSso().getTenantSlug();
        List<CrmLocalUserEntity> users = (event.issuer() != null && !event.issuer().isBlank())
                ? localUserRepository.findByIssuer(event.issuer().trim())
                : localUserRepository.findByTenantSlug(tenantSlug);
        for (CrmLocalUserEntity user : users) {
            user.setTenantActive(false);
            advanceSessionsRevokedBefore(user, now);
            user.setUpdatedAt(now);
        }
        if (!users.isEmpty()) {
            localUserRepository.saveAllAndFlush(users);
        }
    }

    private void applySessionRevokedEvent(LifecycleEventEnvelope event, Instant now) {
        PayloadProfile profile = extractProfile(event.payloadJson());
        if (profile.sid() != null) {
            String issuer = event.issuer() != null ? event.issuer().trim() : "";
            recordRevokedSid(profile.sid(), issuer, event.subject(), now);
        }
        if (!event.isSubjectScoped()) {
            return;
        }
        localUserRepository.findByIssuerAndSubject(event.issuer(), event.subject()).ifPresent(user -> {
            advanceSessionsRevokedBefore(user, now);
            if (event.eventVersion() > user.getLastEventVersion()) {
                user.setLastEventVersion(event.eventVersion());
            }
            user.setUpdatedAt(now);
            localUserRepository.saveAndFlush(user);
        });
    }

    private boolean isAppDetachedForDemoCrm(LifecycleEventEnvelope event, PayloadProfile profile) {
        String targetAppId = lowerOrNull(profile.applicationId());
        String targetClientId = lowerOrNull(profile.clientId());
        String targetAppCode = lowerOrNull(profile.appCode());
        String targetSubject = lowerOrNull(event.subject());

        // If no target app identifier was supplied at all, fail safe and apply to demo-crm.
        if (targetAppId == null && targetClientId == null && targetAppCode == null && targetSubject == null) {
            return true;
        }

        UUID configuredUuid = crmProperties.getSso().getApplicationId();
        String configuredAppId = configuredUuid != null ? configuredUuid.toString().toLowerCase(Locale.ROOT) : null;
        String configuredClientId = lowerOrNull(crmProperties.getSso().getExpectedAudience());
        String configuredAppCode = lowerOrNull(crmProperties.getSso().getConsumerAppCode());

        Set<String> localIds = new HashSet<>();
        if (configuredAppId != null) {
            localIds.add(configuredAppId);
        }
        if (configuredClientId != null) {
            localIds.add(configuredClientId);
        }
        if (configuredAppCode != null) {
            localIds.add(configuredAppCode);
        }

        if (targetAppId != null && configuredAppId != null && targetAppId.equals(configuredAppId)) {
            return true;
        }
        if (targetClientId != null && configuredClientId != null && targetClientId.equals(configuredClientId)) {
            return true;
        }
        if (targetAppCode != null && configuredAppCode != null && targetAppCode.equals(configuredAppCode)) {
            return true;
        }
        return targetSubject != null && localIds.contains(targetSubject);
    }

    private void recordRevokedSid(String sid, String issuer, String subject, Instant now) {
        String trimmed = sid.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        if (!revokedSessionRepository.existsById(trimmed)) {
            revokedSessionRepository.saveAndFlush(new CrmRevokedSessionEntity(
                    trimmed,
                    issuer != null ? issuer : "",
                    subject,
                    now
            ));
        }
    }

    private static void advanceSessionsRevokedBefore(CrmLocalUserEntity user, Instant now) {
        Instant cutoff = user.getSessionsRevokedBefore();
        if (cutoff == null || now.isAfter(cutoff)) {
            user.setSessionsRevokedBefore(now);
        }
    }

    private static String lowerOrNull(String val) {
        if (val == null || val.isBlank()) {
            return null;
        }
        return val.trim().toLowerCase(Locale.ROOT);
    }

    private PayloadProfile extractProfile(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return PayloadProfile.EMPTY;
        }
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            String email = textOrNull(root, "email");
            String fullName = textOrNull(root, "fullName");
            if (fullName == null) {
                fullName = textOrNull(root, "full_name");
            }
            String status = textOrNull(root, "status");
            String sid = textOrNull(root, "sid");
            String applicationId = textOrNull(root, "applicationId");
            String clientId = textOrNull(root, "clientId");
            String appCode = textOrNull(root, "appCode");
            return new PayloadProfile(email, fullName, status, sid, applicationId, clientId, appCode);
        } catch (Exception ex) {
            log.debug("Could not parse lifecycle payloadJson as JSON: {}", ex.getMessage());
            return PayloadProfile.EMPTY;
        }
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.path(field);
        if (child.isMissingNode() || child.isNull()) {
            return null;
        }
        String text = child.asText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private record PayloadProfile(
            String email,
            String fullName,
            String status,
            String sid,
            String applicationId,
            String clientId,
            String appCode
    ) {
        static final PayloadProfile EMPTY = new PayloadProfile(null, null, null, null, null, null, null);
    }
}
