package vn.company.sso.sdk.authz;

import java.util.List;

/**
 * Point-in-time snapshot of a local user and all their assigned grants.
 */
public record LocalGrantSnapshot(
        LocalUserRecord user,
        List<LocalGrantRecord> grants
) {
    public LocalGrantSnapshot {
        grants = grants == null ? List.of() : List.copyOf(grants);
    }
}
