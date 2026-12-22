package vn.company.sso.sdk.bff;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks real interactive user activity per BFF session so App Idle timeout (default 30m)
 * cannot be indefinitely extended by background polling, heartbeats, or unread-badge pings.
 */
public class RealActivityTracker {

    private final ConcurrentHashMap<String, Instant> lastActivityBySession = new ConcurrentHashMap<>();

    /**
     * Records session activity. Updates {@code lastActivity} ONLY when {@code backgroundPolling} is {@code false}.
     */
    public void recordActivity(String sessionId, boolean backgroundPolling, Instant now) {
        if (sessionId == null || sessionId.isBlank() || backgroundPolling) {
            return;
        }
        Objects.requireNonNull(now, "now must not be null");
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
}
