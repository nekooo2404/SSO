package vn.company.sso.sdk.lifecycle;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thread-safe, bounded in-memory {@link ReplayGuard} with opportunistic TTL pruning so
 * long-running services never leak heap.
 */
public class InMemoryReplayGuard implements ReplayGuard {

    public static final int DEFAULT_MAX_ENTRIES = 10_000;
    private static final int OPPORTUNISTIC_PRUNE_INTERVAL = 64;

    private final Clock clock;
    private final int maxEntries;
    private final ConcurrentHashMap<String, Instant> consumedUntilByJti = new ConcurrentHashMap<>();
    private final AtomicInteger operationCounter = new AtomicInteger();

    public InMemoryReplayGuard() {
        this(Clock.systemUTC(), DEFAULT_MAX_ENTRIES);
    }

    public InMemoryReplayGuard(Clock clock) {
        this(clock, DEFAULT_MAX_ENTRIES);
    }

    public InMemoryReplayGuard(Clock clock, int maxEntries) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be > 0");
        }
        this.maxEntries = maxEntries;
    }

    @Override
    public boolean tryConsume(String jti, Instant expiresAt) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");

        Instant now = clock.instant();
        maybeOpportunisticPrune(now);

        if (!consumedUntilByJti.containsKey(jti) && consumedUntilByJti.size() >= maxEntries) {
            pruneExpired(now);
            enforceCap(maxEntries - 1, jti);
        }

        AtomicBoolean consumed = new AtomicBoolean(false);
        consumedUntilByJti.compute(jti, (key, existingExpiry) -> {
            if (existingExpiry != null && now.isBefore(existingExpiry)) {
                return existingExpiry;
            }
            consumed.set(true);
            return now.isBefore(expiresAt) ? expiresAt : null;
        });
        if (consumed.get() && consumedUntilByJti.size() > maxEntries) {
            enforceCap(maxEntries, jti);
        }
        return consumed.get();
    }

    public void pruneExpired(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        for (Map.Entry<String, Instant> entry : consumedUntilByJti.entrySet()) {
            Instant expiry = entry.getValue();
            if (expiry == null || !now.isBefore(expiry)) {
                consumedUntilByJti.remove(entry.getKey(), expiry);
            }
        }
    }

    public int size() {
        return consumedUntilByJti.size();
    }

    private void maybeOpportunisticPrune(Instant now) {
        int count = operationCounter.incrementAndGet();
        if ((count & (OPPORTUNISTIC_PRUNE_INTERVAL - 1)) == 0 || consumedUntilByJti.size() > maxEntries) {
            pruneExpired(now);
        }
    }

    private void enforceCap(int targetMaxSize, String protectedJti) {
        while (consumedUntilByJti.size() > targetMaxSize) {
            String earliestKey = null;
            Instant earliestExpiry = null;
            for (Map.Entry<String, Instant> entry : consumedUntilByJti.entrySet()) {
                if (Objects.equals(entry.getKey(), protectedJti)) {
                    continue;
                }
                Instant expiry = entry.getValue();
                if (expiry == null) {
                    continue;
                }
                if (earliestExpiry == null || expiry.isBefore(earliestExpiry)) {
                    earliestExpiry = expiry;
                    earliestKey = entry.getKey();
                }
            }
            if (earliestKey == null) {
                break;
            }
            consumedUntilByJti.remove(earliestKey, earliestExpiry);
        }
    }
}
