package vn.company.sso.management.identity;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-tenant sliding-window rate limiter protecting HRM inbound sync endpoints from overload storms.
 */
@Component
public class HrmBulkThrottleGuard {

    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final boolean enabled;
    private final int maxEventsPerMinute;
    private final int maxBatchSize;
    private final Clock clock;
    private final ConcurrentHashMap<String, TenantWindow> windowsByTenant = new ConcurrentHashMap<>();

    @Autowired
    public HrmBulkThrottleGuard(
            @Value("${sso.hrm.throttle.enabled:true}") boolean enabled,
            @Value("${sso.hrm.throttle.max-events-per-minute:300}") int maxEventsPerMinute,
            @Value("${sso.hrm.throttle.max-batch-size:500}") int maxBatchSize
    ) {
        this(enabled, maxEventsPerMinute, maxBatchSize, Clock.systemUTC());
    }

    public HrmBulkThrottleGuard(boolean enabled, int maxEventsPerMinute, int maxBatchSize, Clock clock) {
        if (maxEventsPerMinute <= 0) {
            throw new IllegalArgumentException("maxEventsPerMinute must be > 0");
        }
        if (maxBatchSize <= 0) {
            throw new IllegalArgumentException("maxBatchSize must be > 0");
        }
        this.enabled = enabled;
        this.maxEventsPerMinute = maxEventsPerMinute;
        this.maxBatchSize = maxBatchSize;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public ThrottleDecision tryAcquire(String tenantSlug, int permits) {
        if (!enabled || permits <= 0) {
            return ThrottleDecision.allow();
        }
        String key = normalizeTenantKey(tenantSlug);
        TenantWindow window = windowsByTenant.computeIfAbsent(key, k -> new TenantWindow());
        return window.tryAcquire(permits, maxEventsPerMinute, clock.instant());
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

        synchronized ThrottleDecision tryAcquire(int permits, int limit, Instant now) {
            Instant cutoff = now.minus(WINDOW);
            while (!entries.isEmpty() && !entries.peekFirst().timestamp().isAfter(cutoff)) {
                PermitEntry expired = entries.pollFirst();
                currentPermits -= expired.permits();
            }

            if (currentPermits + permits > limit) {
                int needed = (currentPermits + permits) - limit;
                Instant releaseAt = now.plus(WINDOW);
                if (needed <= currentPermits) {
                    int freed = 0;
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
    }
}
