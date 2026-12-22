package vn.company.sso.sdk.authz;

/**
 * Result of a local RBAC/ABAC authorization evaluation.
 */
public record GrantDecision(
        boolean allowed,
        int httpStatus,
        String reason
) {
    public static GrantDecision allow(String reason) {
        return new GrantDecision(true, 200, reason);
    }

    public static GrantDecision forbid(String reason) {
        return new GrantDecision(false, 403, reason);
    }

    public static GrantDecision serviceUnavailable(String reason) {
        return new GrantDecision(false, 503, reason);
    }
}
