package vn.company.sso.management.keycloak;

import java.util.List;

public record KeycloakUserRequest(
        String username,
        String email,
        String firstName,
        String lastName,
        boolean enabled,
        List<String> requiredActions
) {
}
