package vn.company.sso.sdk.authz;

import java.util.Optional;

/**
 * Application-owned store providing local user status and RBAC/ABAC grants keyed by {@code (issuer, subject)}.
 */
@FunctionalInterface
public interface LocalGrantStore {

    /**
     * Loads the local user and all associated grants for {@code (issuer, subject)}.
     *
     * @throws GrantStoreUnavailableException when the backing store cannot be queried
     */
    Optional<LocalGrantSnapshot> loadUserAndGrants(String issuer, String subject) throws GrantStoreUnavailableException;
}
