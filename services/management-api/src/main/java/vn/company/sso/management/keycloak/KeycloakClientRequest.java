package vn.company.sso.management.keycloak;

import java.util.List;

public record KeycloakClientRequest(
        String clientId,
        String name,
        String secret,
        String baseUrl,
        List<String> redirectUris,
        List<String> webOrigins,
        String backchannelLogoutUri,
        boolean enabled,
        String audience
) {
}
