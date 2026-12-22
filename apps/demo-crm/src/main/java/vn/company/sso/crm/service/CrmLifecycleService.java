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
import vn.company.sso.sdk.authz.LocalAuthorizationService;
import vn.company.sso.sdk.lifecycle.DeliveryAckPayload;
import vn.company.sso.sdk.lifecycle.LifecycleEventEnvelope;
import vn.company.sso.sdk.lifecycle.LifecycleEventProcessor;
import vn.company.sso.sdk.lifecycle.LifecycleStateStore;
import vn.company.sso.sdk.lifecycle.ProcessOutcome;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class CrmLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(CrmLifecycleService.class);

    private final CrmLocalUserRepository localUserRepository;
    private final CrmProcessedEventRepository processedEventRepository;
    private final LocalAuthorizationService authorizationService;
    private final CrmProperties crmProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final LifecycleEventProcessor processor;

    public CrmLifecycleService(
            CrmLocalUserRepository localUserRepository,
            CrmProcessedEventRepository processedEventRepository,
            LocalAuthorizationService authorizationService,
            CrmProperties crmProperties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.localUserRepository = localUserRepository;
        this.processedEventRepository = processedEventRepository;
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
        if (!event.isSubjectScoped() || eventType.startsWith("TENANT_")) {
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

        if (!event.isSubjectScoped()) {
            log.info("Skipping non-subject lifecycle eventId={} type={}", event.eventId(), eventType);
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
                // Lock local user so LocalAuthorizationService immediately denies with 403 USER_INACTIVE
                user.setActive(false);
            }
            case "USER_ENABLED" -> {
                // Unlock user without auto-granting ANY local permissions
                user.setActive(true);
            }
            case "USER_CREATED", "USER_UPDATED" -> {
                // Upsert identity profile with ZERO default grants
                if (profile.status() != null) {
                    String st = profile.status().trim().toUpperCase(Locale.ROOT);
                    if ("DISABLED".equals(st) || "SUSPENDED".equals(st) || "DELETED".equals(st) || "DELETING".equals(st)) {
                        user.setActive(false);
                    } else if ("ACTIVE".equals(st)) {
                        user.setActive(true);
                    }
                }
            }
            default -> log.info("Observed lifecycle eventId={} type={} for ({}, {})",
                    event.eventId(), eventType, event.issuer(), event.subject());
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
            user.setUpdatedAt(now);
        }
        if (!users.isEmpty()) {
            localUserRepository.saveAllAndFlush(users);
        }
    }

    private PayloadProfile extractProfile(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return new PayloadProfile(null, null, null);
        }
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            String email = textOrNull(root, "email");
            String fullName = textOrNull(root, "fullName");
            if (fullName == null) {
                fullName = textOrNull(root, "full_name");
            }
            String status = textOrNull(root, "status");
            return new PayloadProfile(email, fullName, status);
        } catch (Exception ex) {
            log.debug("Could not parse lifecycle payloadJson as JSON: {}", ex.getMessage());
            return new PayloadProfile(null, null, null);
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

    private record PayloadProfile(String email, String fullName, String status) {
    }
}
