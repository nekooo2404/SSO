package vn.company.sso.sdk.bff;

/**
 * Outcome returned by {@link SingleFlightRefreshCoordinator#ensureFreshSession}.
 */
public record RefreshOutcome(
        Status status,
        SsoSessionRecord session,
        String reason
) {

    public enum Status {
        USE_CURRENT,
        REFRESHED,
        IDLE_LOCKED,
        REAUTH_REQUIRED,
        TEMPORARILY_UNAVAILABLE_503
    }

    public static RefreshOutcome useCurrent(SsoSessionRecord session) {
        return new RefreshOutcome(Status.USE_CURRENT, session, null);
    }

    public static RefreshOutcome refreshed(SsoSessionRecord newSession) {
        return new RefreshOutcome(Status.REFRESHED, newSession, null);
    }

    public static RefreshOutcome idleLocked(String reason) {
        return new RefreshOutcome(Status.IDLE_LOCKED, null, reason);
    }

    public static RefreshOutcome reauthRequired(String reason) {
        return new RefreshOutcome(Status.REAUTH_REQUIRED, null, reason);
    }

    public static RefreshOutcome temporarilyUnavailable503(String reason) {
        return new RefreshOutcome(Status.TEMPORARILY_UNAVAILABLE_503, null, reason);
    }
}
