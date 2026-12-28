package vn.company.sso.management.secret;

import java.util.Map;
import java.util.Optional;

public interface SecretStore {

    void putSecret(String path, Map<String, String> data);

    Optional<Map<String, String>> getSecret(String path);

    void deleteSecret(String path);

    void destroySecret(String path);

    /**
     * Live health probe against the backing secret store (e.g. Vault /v1/sys/health).
     * Returns true only when initialized and unsealed.
     */
    default boolean probeHealth() {
        return true;
    }
}
