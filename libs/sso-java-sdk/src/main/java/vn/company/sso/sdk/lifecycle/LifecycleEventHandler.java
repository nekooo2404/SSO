package vn.company.sso.sdk.lifecycle;

/**
 * Application callback invoked for each accepted, non-duplicate, non-stale lifecycle event.
 */
@FunctionalInterface
public interface LifecycleEventHandler {

    void handle(LifecycleEventEnvelope event);
}
