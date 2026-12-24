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

    void sendExecuteActionsEmail(String realmSlug, String userId, List<String> actions);

    void deleteUser(String realmSlug, String userId);

    boolean clientExists(String realmSlug, String clientId);

    void createClient(String realmSlug, KeycloakClientRequest req);

    void setClientEnabled(String realmSlug, String clientId, boolean enabled);

    void deleteClient(String realmSlug, String clientId);
}
