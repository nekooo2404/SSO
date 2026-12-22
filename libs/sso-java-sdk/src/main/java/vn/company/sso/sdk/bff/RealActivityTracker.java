package vn.company.sso.sdk.bff;

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks real interactive user activity per BFF session so App Idle timeout (default 30m)
 * cannot be indefinitely extended by background polling, heartbeats, or unread-badge pings.
 * Enforces bounded memory via opportunistic TTL pruning and a configurable max-entry cap.
 */
public class RealActivityTracker {

    public static final int DEFAULT_MAX_TRACKED_SESSIONS = 10_000;

    private final int maxTrackedSessions;
    private final ConcurrentHashMap<String, Instant> lastActivityBySession = new ConcurrentHashMap<>();

    public RealActivityTracker() {
        this(DEFAULT_MAX_TRACKED_SESSIONS);
    }

    public RealActivityTracker(int maxTrackedSessions) {
        if (maxTrackedSessions <= 0) {
            throw new IllegalArgumentException("maxTrackedSessions must be > 0");
        }
        this.maxTrackedSessions = maxTrackedSessions;
    }

    /**
     * Records session activity. Updates {@code lastActivity} ONLY when {@code backgroundPolling} is {@code false}.
     */
    public void recordActivity(String sessionId, boolean backgroundPolling, Instant now) {
        if (sessionId == null || sessionId.isBlank() || backgroundPolling) {
            return;
        }
        Objects.requireNonNull(now, "now must not be null");
        if (!lastActivityBySession.containsKey(sessionId) && lastActivityBySession.size() >= maxTrackedSessions) {
            evictOldest();
        }
        lastActivityBySession.merge(sessionId, now,
                (existing, candidate) -> candidate.isAfter(existing) ? candidate : existing);
    }

    /**
     * Checks whether the session has been idle for at least {@code appIdleTimeout}.
     */
    public boolean isIdleExpired(String sessionId, Duration appIdleTimeout, Instant now) {
        Objects.requireNonNull(appIdleTimeout, "appIdleTimeout must not be null");
        Objects.requireNonNull(now, "now must not be null");
        if (sessionId == null || sessionId.isBlank()) {
            return true;
        }
        Instant lastActivity = lastActivityBySession.get(sessionId);
        if (lastActivity == null) {
            return false;
        }
        return !now.isBefore(lastActivity.plus(appIdleTimeout));
    }

    public Optional<Instant> getLastActivity(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(lastActivityBySession.get(sessionId));
    }

    public void removeSession(String sessionId) {
        if (sessionId != null) {
            lastActivityBySession.remove(sessionId);
        }
    }

    /**
     * Prunes all sessions whose last recorded real user activity is older than or equal to {@code appIdleTimeout}.
     */
    public int pruneExpired(Duration appIdleTimeout, Instant now) {
        Objects.requireNonNull(appIdleTimeout, "appIdleTimeout must not be null");
        Objects.requireNonNull(now, "now must not be null");
        Instant cutoff = now.minus(appIdleTimeout);
        int removed = 0;
        for (Map.Entry<String, Instant> entry : lastActivityBySession.entrySet()) {
            Instant last = entry.getValue();
            if (last != null && !last.isAfter(cutoff)) {
                if (lastActivityBySession.remove(entry.getKey(), last)) {
                    removed++;
                }
            }
        }
        return removed;
    }

    public int trackedSessionCount() {
        return lastActivityBySession.size();
    }

    private void evictOldest() {
        String oldestKey = null;
        Instant oldestInstant = null;
        Iterator<Map.Entry<String, Instant>> it = lastActivityBySession.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Instant> entry = it.next();
            if (oldestInstant == null || entry.getValue().isBefore(oldestInstant)) {
                oldestInstant = entry.getValue();
                oldestKey = entry.getKey();
            }
        }
        if (oldestKey != null) {
            lastActivityBySession.remove(oldestKey, oldestInstant);
        }
    }
}
