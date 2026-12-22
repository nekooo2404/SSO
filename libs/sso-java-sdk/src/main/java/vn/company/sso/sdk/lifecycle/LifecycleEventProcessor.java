package vn.company.sso.sdk.lifecycle;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.company.sso.sdk.authz.LocalAuthorizationService;

import java.time.Clock;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Idempotent, monotonic-version lifecycle event processor for RabbitMQ consumers.
 * <ul>
 *     <li>Enforces {@code eventId} idempotency ({@link ProcessOutcome#IGNORED_DUPLICATE}).</li>
 *     <li>Enforces strictly increasing {@code eventVersion} per {@code (issuer, subject)}
 *         ({@link ProcessOutcome#IGNORED_STALE}).</li>
 *     <li>Immediately invalidates {@link LocalAuthorizationService} cache entries upon status/disable changes.</li>
 *     <li>Produces exact {@link DeliveryAckPayload} matching {@code sso-worker}'s {@code DeliveryAckMessage}.</li>
 * </ul>
 */
public class LifecycleEventProcessor {

    private static final Logger log = LoggerFactory.getLogger(LifecycleEventProcessor.class);
    private static final int LOCK_STRIPE_COUNT = 64;

    private final LifecycleStateStore stateStore;
    private final LifecycleEventHandler eventHandler;
    private final LocalAuthorizationService authorizationService;
    private final Clock clock;
    private final Object[] lockStripes;

    public LifecycleEventProcessor(
            LifecycleStateStore stateStore,
            LifecycleEventHandler eventHandler,
            LocalAuthorizationService authorizationService
    ) {
        this(stateStore, eventHandler, authorizationService, Clock.systemUTC());
    }

    public LifecycleEventProcessor(
            LifecycleStateStore stateStore,
            LifecycleEventHandler eventHandler,
            LocalAuthorizationService authorizationService,
            Clock clock
    ) {
        this.stateStore = Objects.requireNonNull(stateStore, "stateStore must not be null");
        this.eventHandler = Objects.requireNonNull(eventHandler, "eventHandler must not be null");
        this.authorizationService = authorizationService;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.lockStripes = new Object[LOCK_STRIPE_COUNT];
        for (int i = 0; i < LOCK_STRIPE_COUNT; i++) {
            this.lockStripes[i] = new Object();
        }
    }

    /**
     * Processes a single lifecycle event with duplicate/stale protection and immediate cache invalidation.
     */
    public ProcessOutcome process(LifecycleEventEnvelope event) {
        if (event == null || event.eventId() == null || event.eventId().isBlank()) {
            throw new IllegalArgumentException("LifecycleEventEnvelope and eventId must not be null or blank");
        }

        Object stripeLock = resolveLockStripe(event);
        synchronized (stripeLock) {
            if (stateStore.isEventProcessed(event.eventId())) {
                log.debug("Ignoring duplicate lifecycle eventId={} type={}", event.eventId(), event.eventType());
                return ProcessOutcome.IGNORED_DUPLICATE;
            }

            if (event.isSubjectScoped()) {
                Optional<Long> lastVersion = stateStore.getLastEventVersion(event.issuer(), event.subject());
                if (lastVersion != null && lastVersion.isPresent() && event.eventVersion() <= lastVersion.get()) {
                    log.debug("Ignoring stale lifecycle eventId={} type={} version={} <= lastVersion={} for ({}, {})",
                            event.eventId(), event.eventType(), event.eventVersion(), lastVersion.get(),
                            event.issuer(), event.subject());
                    return ProcessOutcome.IGNORED_STALE;
                }
            }

            eventHandler.handle(event);
            stateStore.markEventProcessed(event.eventId(), event.issuer(), event.subject(), event.eventVersion());
            invalidateAuthorizationCache(event);
            return ProcessOutcome.PROCESSED;
        }
    }

    /**
     * Builds the exact {@link DeliveryAckPayload} expected by {@code sso-worker}'s {@code DeliveryAckConsumer}.
     */
    public DeliveryAckPayload buildDeliveryAck(
            LifecycleEventEnvelope event,
            UUID applicationId,
            String consumerAppCode
    ) {
        if (event == null || event.eventId() == null || event.eventId().isBlank()) {
            throw new IllegalArgumentException("event and eventId must not be null or blank");
        }
        Objects.requireNonNull(applicationId, "applicationId must not be null");
        if (consumerAppCode == null || consumerAppCode.isBlank()) {
            throw new IllegalArgumentException("consumerAppCode must not be null or blank");
        }
        return new DeliveryAckPayload(event.eventId().trim(), applicationId, clock.instant(), consumerAppCode.trim());
    }

    private void invalidateAuthorizationCache(LifecycleEventEnvelope event) {
        if (authorizationService == null) {
            return;
        }
        if (event.isSubjectScoped()) {
            authorizationService.invalidateUser(event.issuer(), event.subject());
        }
        if (!event.isSubjectScoped() || isTenantScopedEventType(event.eventType())) {
            if (event.tenantSlug() != null && !event.tenantSlug().isBlank()) {
                authorizationService.invalidateTenant(event.tenantSlug());
            }
        }
    }

    private static boolean isTenantScopedEventType(String eventType) {
        return eventType != null && eventType.toUpperCase(Locale.ROOT).startsWith("TENANT_");
    }

    private Object resolveLockStripe(LifecycleEventEnvelope event) {
        String key = event.isSubjectScoped()
                ? "U:" + event.issuer() + "\0" + event.subject()
                : "E:" + event.eventId();
        int idx = Math.floorMod(key.hashCode(), LOCK_STRIPE_COUNT);
        return lockStripes[idx];
    }
}
