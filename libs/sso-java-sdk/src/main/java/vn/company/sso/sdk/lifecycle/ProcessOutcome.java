package vn.company.sso.sdk.lifecycle;

/**
 * Outcome of processing a RabbitMQ lifecycle event.
 * Both {@link #IGNORED_DUPLICATE} and {@link #IGNORED_STALE} should be ACKed safely without re-applying state.
 */
public enum ProcessOutcome {
    PROCESSED,
    IGNORED_DUPLICATE,
    IGNORED_STALE
}
