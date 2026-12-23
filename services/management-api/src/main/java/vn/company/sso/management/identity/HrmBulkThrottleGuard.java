package vn.company.sso.management.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vn.company.sso.management.observability.SsoPlatformMetrics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-tenant sliding-window rate limiter protecting HRM inbound sync endpoints from overload storms.
 */
@Component
public class HrmBulkThrottleGuard {

    private static final Logger log = LoggerFactory.getLogger(HrmBulkThrottleGuard.class);
    private static final Duration WINDOW = Duration.ofMinutes(1);
    public static final int DEFAULT_MAX_TRACKED_TENANTS = 10_000;
    private static final int OPPORTUNISTIC_PRUNE_INTERVAL = 64;

    private final boolean enabled;
    private final int maxEventsPerMinute;
    private final int maxBatchSize;
    private final int maxTrackedTenants;
    private final Clock clock;
    private final SsoPlatformMetrics platformMetrics;
    private final ConcurrentHashMap<String, TenantWindow> windowsByTenant = new ConcurrentHashMap<>();
    private final AtomicInteger operationCounter = new AtomicInteger();

    @Autowired
    public HrmBulkThrottleGuard(
            @Value("${sso.hrm.throttle.enabled:true}") boolean enabled,
            @Value("${sso.hrm.throttle.max-events-per-minute:600}") int maxEventsPerMinute,
            @Value("${sso.hrm.throttle.max-batch-size:500}") int maxBatchSize,
            ObjectProvider<SsoPlatformMetrics> platformMetricsProvider
    ) {
        this(
                enabled,
                maxEventsPerMinute,
                maxBatchSize,
                Clock.systemUTC(),
                DEFAULT_MAX_TRACKED_TENANTS,
                platformMetricsProvider != null ? platformMetricsProvider.getIfAvailable() : null
        );
    }

    public HrmBulkThrottleGuard(boolean enabled, int maxEventsPerMinute, int maxBatchSize) {
        this(enabled, maxEventsPerMinute, maxBatchSize, Clock.systemUTC(), DEFAULT_MAX_TRACKED_TENANTS, null);
    }

    public HrmBulkThrottleGuard(boolean enabled, int maxEventsPerMinute, int maxBatchSize, Clock clock) {
        this(enabled, maxEventsPerMinute, maxBatchSize, clock, DEFAULT_MAX_TRACKED_TENANTS, null);
    }

    public HrmBulkThrottleGuard(
            boolean enabled,
            int maxEventsPerMinute,
            int maxBatchSize,
            Clock clock,
            int maxTrackedTenants
    ) {
        this(enabled, maxEventsPerMinute, maxBatchSize, clock, maxTrackedTenants, null);
    }

    public HrmBulkThrottleGuard(
            boolean enabled,
            int maxEventsPerMinute,
            int maxBatchSize,
            Clock clock,
            int maxTrackedTenants,
            SsoPlatformMetrics platformMetrics
    ) {
        if (maxEventsPerMinute <= 0) {
            throw new IllegalArgumentException("maxEventsPerMinute must be > 0");
        }
        if (maxBatchSize <= 0) {
            throw new IllegalArgumentException("maxBatchSize must be > 0");
        }
        if (maxTrackedTenants <= 0) {
            throw new IllegalArgumentException("maxTrackedTenants must be > 0");
        }
        if (maxBatchSize > maxEventsPerMinute) {
            log.warn(
                    "HRM throttle configuration warning: maxBatchSize ({}) exceeds maxEventsPerMinute ({}); "
                            + "a full max-sized batch will always be rejected with HTTP 429",
                    maxBatchSize,
                    maxEventsPerMinute
            );
        }
        this.enabled = enabled;
        this.maxEventsPerMinute = maxEventsPerMinute;
        this.maxBatchSize = maxBatchSize;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.maxTrackedTenants = maxTrackedTenants;
        this.platformMetrics = platformMetrics;
    }

    public ThrottleDecision tryAcquire(String tenantSlug, int permits) {
        if (!enabled || permits <= 0) {
            return ThrottleDecision.allow();
        }
        String key = normalizeTenantKey(tenantSlug);
        maybePruneAndEnforceCap(key);

        while (true) {
            TenantWindow window = windowsByTenant.computeIfAbsent(key, k -> new TenantWindow(clock.instant()));
            ThrottleDecision decision = window.tryAcquire(permits, maxEventsPerMinute, clock);
            if (decision != null) {
                if (!decision.allowed() && platformMetrics != null) {
                    platformMetrics.incrementHrmBulkThrottled();
                }
                return decision;
            }
            windowsByTenant.remove(key, window);
        }
    }

    public void pruneExpired() {
        Instant now = clock.instant();
        for (Map.Entry<String, TenantWindow> entry : windowsByTenant.entrySet()) {
            TenantWindow window = entry.getValue();
            if (window != null && window.markEvictedIfExpiredAndEmpty(now)) {
                windowsByTenant.remove(entry.getKey(), window);
            }
        }
    }

    public int getTrackedTenantCount() {
        return windowsByTenant.size();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getMaxEventsPerMinute() {
        return maxEventsPerMinute;
    }

    public int getMaxBatchSize() {
        return maxBatchSize;
    }

    public void reset() {
        windowsByTenant.clear();
    }

    public void reset(String tenantSlug) {
        if (tenantSlug != null) {
            windowsByTenant.remove(normalizeTenantKey(tenantSlug));
        }
    }

    private void maybePruneAndEnforceCap(String incomingKey) {
        int count = operationCounter.incrementAndGet();
        boolean needsRoom = !windowsByTenant.containsKey(incomingKey) && windowsByTenant.size() >= maxTrackedTenants;
        if ((count & (OPPORTUNISTIC_PRUNE_INTERVAL - 1)) == 0 || needsRoom) {
            pruneExpired();
        }
        if (needsRoom && windowsByTenant.size() >= maxTrackedTenants) {
            enforceTenantMapCap(maxTrackedTenants - 1, incomingKey);
        }
    }

    private void enforceTenantMapCap(int targetMaxSize, String protectedKey) {
        while (windowsByTenant.size() > targetMaxSize) {
            String oldestKey = null;
            TenantWindow oldestWindow = null;
            Instant oldestActivity = null;
            for (Map.Entry<String, TenantWindow> entry : windowsByTenant.entrySet()) {
                if (Objects.equals(entry.getKey(), protectedKey)) {
                    continue;
                }
                TenantWindow w = entry.getValue();
                if (w == null) {
                    continue;
                }
                Instant activity = w.getLastActivityAt();
                if (oldestActivity == null || activity.isBefore(oldestActivity)) {
                    oldestActivity = activity;
                    oldestKey = entry.getKey();
                    oldestWindow = w;
                }
            }
            if (oldestKey == null) {
                break;
            }
            oldestWindow.forceMarkEvicted();
            windowsByTenant.remove(oldestKey, oldestWindow);
        }
    }

    private static String normalizeTenantKey(String tenantSlug) {
        return tenantSlug == null ? "" : tenantSlug.trim().toLowerCase(Locale.ROOT);
    }

    public record ThrottleDecision(boolean allowed, long retryAfterSeconds) {
        public static ThrottleDecision allow() {
            return new ThrottleDecision(true, 0L);
        }

        public static ThrottleDecision deny(long retryAfterSeconds) {
            return new ThrottleDecision(false, Math.max(1L, retryAfterSeconds));
        }
    }

    private record PermitEntry(Instant timestamp, int permits) {
    }

    private static final class TenantWindow {
        private final Deque<PermitEntry> entries = new ArrayDeque<>();
        private int currentPermits;
        private volatile Instant lastActivityAt;
        private boolean evicted;

        private TenantWindow(Instant createdAt) {
            this.lastActivityAt = createdAt;
        }

        Instant getLastActivityAt() {
            return lastActivityAt;
        }

        synchronized ThrottleDecision tryAcquire(int permits, int limit, Clock clock) {
            if (evicted) {
                return null;
            }
            Instant now = clock.instant();
            lastActivityAt = now;
            pruneExpiredEntries(now);

            long requestedTotal = (long) currentPermits + permits;
            if (requestedTotal > limit) {
                long needed = requestedTotal - limit;
                Instant releaseAt = now.plus(WINDOW);
                if (needed <= currentPermits) {
                    long freed = 0L;
                    for (PermitEntry entry : entries) {
                        freed += entry.permits();
                        if (freed >= needed) {
                            releaseAt = entry.timestamp().plus(WINDOW);
                            break;
                        }
                    }
                }
                long millisRemaining = Duration.between(now, releaseAt).toMillis();
                long retryAfterSeconds = Math.max(1L, (millisRemaining + 999L) / 1000L);
                return ThrottleDecision.deny(retryAfterSeconds);
            }

            entries.addLast(new PermitEntry(now, permits));
            currentPermits += permits;
            return ThrottleDecision.allow();
        }

        synchronized boolean markEvictedIfExpiredAndEmpty(Instant now) {
            pruneExpiredEntries(now);
            if (entries.isEmpty()) {
                evicted = true;
                return true;
            }
            return false;
        }

        synchronized void forceMarkEvicted() {
            evicted = true;
        }

        private void pruneExpiredEntries(Instant now) {
            Instant cutoff = now.minus(WINDOW);
            while (!entries.isEmpty() && !entries.peekFirst().timestamp().isAfter(cutoff)) {
                PermitEntry expired = entries.pollFirst();
                currentPermits -= expired.permits();
            }
        }
    }
}
