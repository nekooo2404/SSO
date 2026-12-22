package vn.company.sso.management.secret;

import java.util.Map;
import java.util.Optional;

public interface SecretStore {

    void putSecret(String path, Map<String, String> data);

    Optional<Map<String, String>> getSecret(String path);

    void deleteSecret(String path);

    void destroySecret(String path);
}
