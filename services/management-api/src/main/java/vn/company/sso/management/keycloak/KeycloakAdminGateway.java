package vn.company.sso.management.keycloak;

import java.util.List;

public interface KeycloakAdminGateway {

    boolean realmExists(String realmSlug);

    void createRealmFromJson(String realmJson);

    void detachDefaultRolesScope(String realmSlug);

    void setRealmEnabled(String realmSlug, boolean enabled);

    void renameRealm(String oldRealmSlug, String newRealmSlug);

    void deleteRealm(String realmSlug);

    String createUser(String realmSlug, KeycloakUserRequest req);

    void updateUser(String realmSlug, String userId, KeycloakUserRequest req);

    void setUserEnabled(String realmSlug, String userId, boolean enabled);

    void revokeUserSessions(String realmSlug, String userId);

    default List<KeycloakUserSession> listUserSessions(String realmSlug, String userId) {
        return List.of();
    }

    default List<KeycloakUserCredential> listUserCredentials(String realmSlug, String userId) {
        return List.of();
    }

    default void deleteUserCredential(String realmSlug, String userId, String credentialId) {
    }

    default void removeUserRequiredAction(String realmSlug, String userId, String action) {
    }

    default void deleteSession(String realmSlug, String sessionId) {
    }

    default void syncRealmMfaPolicy(String realmSlug, String mfaPolicy) {
        syncRealmMfaPolicy(realmSlug, mfaPolicy, java.util.Set.of());
    }

    default void syncRealmMfaPolicy(String realmSlug, String mfaPolicy, java.util.Set<String> protectedAdminSubjects) {
    }

    void sendExecuteActionsEmail(String realmSlug, String userId, List<String> actions);

    default void setTemporaryPassword(String realmSlug, String userId, String temporaryPassword) {
    }

    default java.util.Optional<List<String>> getUserRequiredActions(String realmSlug, String userId) {
        return java.util.Optional.empty();
    }

    void deleteUser(String realmSlug, String userId);

    boolean clientExists(String realmSlug, String clientId);

    void createClient(String realmSlug, KeycloakClientRequest req);

    void setClientEnabled(String realmSlug, String clientId, boolean enabled);

    void deleteClient(String realmSlug, String clientId);

    record KeycloakUserSession(
            String id,
            String ipAddress,
            long startedAtEpochMs,
            long lastAccessEpochMs,
            List<String> clients
    ) {
    }

    record KeycloakUserCredential(
            String id,
            String type,
            String userLabel,
            long createdAtEpochMs
    ) {
    }
}
