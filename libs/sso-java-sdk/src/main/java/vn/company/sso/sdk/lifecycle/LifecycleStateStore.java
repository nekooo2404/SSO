package vn.company.sso.sdk.lifecycle;

import java.util.Optional;

/**
 * Persistence contract tracking processed lifecycle {@code eventId}s and monotonic
 * {@code eventVersion} watermarks per {@code (issuer, subject)}.
 */
public interface LifecycleStateStore {

    boolean isEventProcessed(String eventId);

    Optional<Long> getLastEventVersion(String issuer, String subject);

    void markEventProcessed(String eventId, String issuer, String subject, long eventVersion);
}
