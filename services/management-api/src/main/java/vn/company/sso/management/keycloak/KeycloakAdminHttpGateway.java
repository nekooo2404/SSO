package vn.company.sso.management.keycloak;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import vn.company.sso.management.secret.SecretStore;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

@Component
public class KeycloakAdminHttpGateway implements KeycloakAdminGateway {

    private static final List<String> HARDENED_DEFAULT_CLIENT_SCOPES = List.of("basic", "profile", "email", "acr");
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE_REF =
            new ParameterizedTypeReference<>() {
            };
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    private final RestClient restClient;
    private final SecretStore secretStore;
    private final KeycloakProperties properties;
    private final Object tokenLock = new Object();

    private volatile String cachedAccessToken;
    private volatile Instant tokenExpiresAt = Instant.EPOCH;

    @Autowired
    public KeycloakAdminHttpGateway(
            SecretStore secretStore,
            KeycloakProperties properties
    ) {
        this(RestClient.builder().requestFactory(createTimeoutRequestFactory()), secretStore, properties);
    }

    public KeycloakAdminHttpGateway(
            RestClient.Builder restClientBuilder,
            SecretStore secretStore,
            KeycloakProperties properties
    ) {
        this.secretStore = Objects.requireNonNull(secretStore, "secretStore must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        String baseUrl = stripTrailingSlashes(properties.getBaseUrl());
        this.restClient = Objects.requireNonNull(restClientBuilder, "restClientBuilder must not be null")
                .baseUrl(baseUrl)
                .build();
    }

    public static SimpleClientHttpRequestFactory createTimeoutRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    @Override
    public boolean realmExists(String realmSlug) {
        return executeWithClassification("realmExists(" + realmSlug + ")", () -> {
            try {
                restClient.get()
                        .uri("/admin/realms/{realm}", realmSlug)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken())
                        .retrieve()
                        .toBodilessEntity();
                return true;
            } catch (HttpClientErrorException.NotFound ignored) {
                return false;
            }
        });
    }

    @Override
    public void createRealmFromJson(String realmJson) {
        executeVoidWithClassification("createRealmFromJson", () -> restClient.post()
                .uri("/admin/realms")
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(realmJson)
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public void detachDefaultRolesScope(String realmSlug) {
        executeVoidWithClassification("detachDefaultRolesScope(" + realmSlug + ")", () -> {
            JsonNode scopes = restClient.get()
                    .uri("/admin/realms/{realm}/default-default-client-scopes", realmSlug)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .retrieve()
                    .body(JsonNode.class);
            if (scopes == null || !scopes.isArray()) {
                return;
            }
            for (JsonNode scope : scopes) {
                if ("roles".equals(scope.path("name").asText())) {
                    String scopeId = scope.path("id").asText();
                    if (StringUtils.hasText(scopeId)) {
                        restClient.delete()
                                .uri("/admin/realms/{realm}/default-default-client-scopes/{scopeId}", realmSlug, scopeId)
                                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                                .retrieve()
                                .toBodilessEntity();
                    }
                    break;
                }
            }
        });
    }

    @Override
    public void setRealmEnabled(String realmSlug, boolean enabled) {
        executeVoidWithClassification("setRealmEnabled(" + realmSlug + "," + enabled + ")", () -> {
            Map<String, Object> existing = restClient.get()
                    .uri("/admin/realms/{realm}", realmSlug)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .retrieve()
                    .body(MAP_TYPE_REF);
            if (existing == null) {
                throw new KeycloakOperationException(
                        "Realm not found in Keycloak: realm=" + realmSlug,
                        404,
                        false
                );
            }
            Map<String, Object> updated = new LinkedHashMap<>(existing);
            updated.put("enabled", enabled);
            restClient.put()
                    .uri("/admin/realms/{realm}", realmSlug)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(updated)
                    .retrieve()
                    .toBodilessEntity();
        });
    }

    @Override
    public void renameRealm(String oldRealmSlug, String newRealmSlug) {
        executeVoidWithClassification("renameRealm(" + oldRealmSlug + "->" + newRealmSlug + ")", () -> {
            Map<String, Object> existing = restClient.get()
                    .uri("/admin/realms/{realm}", oldRealmSlug)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .retrieve()
                    .body(MAP_TYPE_REF);
            if (existing == null) {
                throw new KeycloakOperationException(
                        "Realm not found in Keycloak: realm=" + oldRealmSlug,
                        404,
                        false
                );
            }
            Map<String, Object> updated = new LinkedHashMap<>(existing);
            updated.put("realm", newRealmSlug);
            restClient.put()
                    .uri("/admin/realms/{realm}", oldRealmSlug)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(updated)
                    .retrieve()
                    .toBodilessEntity();

            updateAdminPortalCallbackUri(oldRealmSlug, newRealmSlug);
        });
    }

    private void updateAdminPortalCallbackUri(String oldRealmSlug, String newRealmSlug) {
        Optional<String> internalIdOpt = findClientInternalId(newRealmSlug, "admin-portal");
        if (internalIdOpt.isEmpty()) {
            return;
        }
        String internalId = internalIdOpt.get();
        Map<String, Object> existingClient = restClient.get()
                .uri("/admin/realms/{realm}/clients/{id}", newRealmSlug, internalId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .retrieve()
                .body(MAP_TYPE_REF);
        if (existingClient == null) {
            return;
        }
        Object rawRedirectUris = existingClient.get("redirectUris");
        if (!(rawRedirectUris instanceof List<?> uriList) || uriList.isEmpty()) {
            return;
        }
        String oldSuffix = "/login/oauth2/code/" + oldRealmSlug;
        String newSuffix = "/login/oauth2/code/" + newRealmSlug;
        boolean changed = false;
        java.util.ArrayList<String> nextUris = new java.util.ArrayList<>(uriList.size());
        for (Object item : uriList) {
            if (item instanceof String uri) {
                if (uri.endsWith(oldSuffix)) {
                    nextUris.add(uri.substring(0, uri.length() - oldSuffix.length()) + newSuffix);
                    changed = true;
                } else {
                    nextUris.add(uri);
                }
            }
        }
        if (!changed) {
            return;
        }
        Map<String, Object> updatedClient = new LinkedHashMap<>(existingClient);
        updatedClient.put("redirectUris", nextUris);
        restClient.put()
                .uri("/admin/realms/{realm}/clients/{id}", newRealmSlug, internalId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(updatedClient)
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public void deleteRealm(String realmSlug) {
        executeVoidWithClassification("deleteRealm(" + realmSlug + ")", () -> {
            try {
                restClient.delete()
                        .uri("/admin/realms/{realm}", realmSlug)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken())
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException.NotFound ignored) {
                // Idempotent delete
            }
        });
    }

    @Override
    public String createUser(String realmSlug, KeycloakUserRequest req) {
        Objects.requireNonNull(req, "req must not be null");
        return executeWithClassification("createUser(" + realmSlug + "," + req.username() + ")", () -> {
            Map<String, Object> body = toUserPayload(req);
            ResponseEntity<Void> response = restClient.post()
                    .uri("/admin/realms/{realm}/users", realmSlug)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();

            URI location = response.getHeaders().getLocation();
            if (location != null && StringUtils.hasText(location.getPath())) {
                String path = stripTrailingSlashes(location.getPath());
                int idx = path.lastIndexOf('/');
                if (idx >= 0 && idx + 1 < path.length()) {
                    return path.substring(idx + 1);
                }
            }

            JsonNode users = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/admin/realms/{realm}/users")
                            .queryParam("username", req.username())
                            .queryParam("exact", true)
                            .build(realmSlug))
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .retrieve()
                    .body(JsonNode.class);
            if (users != null && users.isArray() && !users.isEmpty()) {
                String userId = users.get(0).path("id").asText();
                if (StringUtils.hasText(userId)) {
                    return userId;
                }
            }
            throw new KeycloakOperationException(
                    "Keycloak created user but did not return user ID for username=" + req.username(),
                    502,
                    true
            );
        });
    }

    @Override
    public void updateUser(String realmSlug, String userId, KeycloakUserRequest req) {
        Objects.requireNonNull(req, "req must not be null");
        executeVoidWithClassification("updateUser(" + realmSlug + "," + userId + ")", () -> restClient.put()
                .uri("/admin/realms/{realm}/users/{userId}", realmSlug, userId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(toUserPayload(req, false))
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public void setUserEnabled(String realmSlug, String userId, boolean enabled) {
        executeVoidWithClassification("setUserEnabled(" + realmSlug + "," + userId + ")", () -> restClient.put()
                .uri("/admin/realms/{realm}/users/{userId}", realmSlug, userId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("enabled", enabled))
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public void revokeUserSessions(String realmSlug, String userId) {
        executeVoidWithClassification("revokeUserSessions(" + realmSlug + "," + userId + ")", () -> restClient.post()
                .uri("/admin/realms/{realm}/users/{userId}/logout", realmSlug, userId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public List<KeycloakUserSession> listUserSessions(String realmSlug, String userId) {
        return executeWithClassification("listUserSessions(" + realmSlug + "," + userId + ")", () -> {
            try {
                JsonNode array = restClient.get()
                        .uri("/admin/realms/{realm}/users/{userId}/sessions", realmSlug, userId)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken())
                        .retrieve()
                        .body(JsonNode.class);
                if (array == null || !array.isArray()) {
                    return List.of();
                }
                java.util.ArrayList<KeycloakUserSession> result = new java.util.ArrayList<>();
                for (JsonNode item : array) {
                    String id = item.path("id").asText("");
                    if (!StringUtils.hasText(id)) {
                        continue;
                    }
                    String ip = item.path("ipAddress").asText("");
                    long start = item.path("start").asLong(0L);
                    long lastAccess = item.path("lastAccess").asLong(0L);
                    java.util.ArrayList<String> clients = new java.util.ArrayList<>();
                    JsonNode clientsNode = item.path("clients");
                    if (clientsNode != null && clientsNode.isObject()) {
                        clientsNode.elements().forEachRemaining(v -> {
                            String name = v.asText("");
                            if (StringUtils.hasText(name)) {
                                clients.add(name);
                            }
                        });
                    }
                    result.add(new KeycloakUserSession(id, ip, start, lastAccess, clients));
                }
                return result;
            } catch (HttpClientErrorException.NotFound ignored) {
                return List.of();
            }
        });
    }

    @Override
    public List<KeycloakUserCredential> listUserCredentials(String realmSlug, String userId) {
        return executeWithClassification("listUserCredentials(" + realmSlug + "," + userId + ")", () -> {
            try {
                JsonNode array = restClient.get()
                        .uri("/admin/realms/{realm}/users/{userId}/credentials", realmSlug, userId)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken())
                        .retrieve()
                        .body(JsonNode.class);
                if (array == null || !array.isArray()) {
                    return List.of();
                }
                java.util.ArrayList<KeycloakUserCredential> result = new java.util.ArrayList<>();
                for (JsonNode item : array) {
                    String id = item.path("id").asText("");
                    String type = item.path("type").asText("");
                    if (!StringUtils.hasText(type)) {
                        continue;
                    }
                    String label = item.path("userLabel").asText("");
                    long created = item.path("createdDate").asLong(0L);
                    result.add(new KeycloakUserCredential(id, type, label, created));
                }
                return result;
            } catch (HttpClientErrorException.NotFound ignored) {
                return List.of();
            }
        });
    }

    @Override
    public void deleteSession(String realmSlug, String sessionId) {
        executeVoidWithClassification("deleteSession(" + realmSlug + "," + sessionId + ")", () -> {
            try {
                restClient.delete()
                        .uri("/admin/realms/{realm}/sessions/{sessionId}", realmSlug, sessionId)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken())
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException.NotFound ignored) {
                // Idempotent session revoke
            }
        });
    }

    @Override
    public void deleteUserCredential(String realmSlug, String userId, String credentialId) {
        if (!StringUtils.hasText(realmSlug) || !StringUtils.hasText(userId) || !StringUtils.hasText(credentialId)) {
            return;
        }
        executeVoidWithClassification("deleteUserCredential(" + realmSlug + "," + userId + ")", () -> {
            try {
                restClient.delete()
                        .uri("/admin/realms/{realm}/users/{userId}/credentials/{credentialId}", realmSlug, userId, credentialId)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken())
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException.NotFound ignored) {
                // Already removed
            }
        });
    }

    @Override
    public void removeUserRequiredAction(String realmSlug, String userId, String action) {
        if (!StringUtils.hasText(realmSlug) || !StringUtils.hasText(userId) || !StringUtils.hasText(action)) {
            return;
        }
        executeVoidWithClassification("removeUserRequiredAction(" + realmSlug + "," + userId + "," + action + ")", () -> {
            try {
                JsonNode user = restClient.get()
                        .uri("/admin/realms/{realm}/users/{userId}", realmSlug, userId)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken())
                        .retrieve()
                        .body(JsonNode.class);
                if (user == null) {
                    return;
                }
                java.util.ArrayList<String> actions = new java.util.ArrayList<>();
                JsonNode reqActions = user.path("requiredActions");
                if (reqActions != null && reqActions.isArray()) {
                    for (JsonNode item : reqActions) {
                        if (StringUtils.hasText(item.asText())) {
                            actions.add(item.asText());
                        }
                    }
                }
                if (actions.remove(action)) {
                    restClient.put()
                            .uri("/admin/realms/{realm}/users/{userId}", realmSlug, userId)
                            .header(HttpHeaders.AUTHORIZATION, bearerToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("requiredActions", actions))
                            .retrieve()
                            .toBodilessEntity();
                }
            } catch (HttpClientErrorException.NotFound ignored) {
                // User not found
            }
        });
    }

    @Override
    public void syncRealmMfaPolicy(String realmSlug, String mfaPolicy) {
        syncRealmMfaPolicy(realmSlug, mfaPolicy, java.util.Set.of());
    }

    @Override
    public void syncRealmMfaPolicy(String realmSlug, String mfaPolicy, java.util.Set<String> protectedAdminSubjects) {
        if (!StringUtils.hasText(realmSlug) || "master".equalsIgnoreCase(realmSlug) || "platform".equalsIgnoreCase(realmSlug)) {
            return;
        }
        java.util.Set<String> adminSubs = protectedAdminSubjects != null ? protectedAdminSubjects : java.util.Set.of();
        boolean disableAll = "DISABLED".equalsIgnoreCase(mfaPolicy);
        boolean requireAll = "REQUIRED_ALL".equalsIgnoreCase(mfaPolicy);
        executeVoidWithClassification("syncRealmMfaPolicy(" + realmSlug + "," + mfaPolicy + ")", () -> {
            // 1. Update realm-level CONFIGURE_TOTP defaultAction so new users inherit the MFA policy
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> action = restClient.get()
                        .uri("/admin/realms/{realm}/authentication/required-actions/CONFIGURE_TOTP", realmSlug)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken())
                        .retrieve()
                        .body(Map.class);
                if (action != null) {
                    Map<String, Object> updated = new LinkedHashMap<>(action);
                    updated.put("enabled", true);
                    updated.put("defaultAction", requireAll);
                    restClient.put()
                            .uri("/admin/realms/{realm}/authentication/required-actions/CONFIGURE_TOTP", realmSlug)
                            .header(HttpHeaders.AUTHORIZATION, bearerToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(updated)
                            .retrieve()
                            .toBodilessEntity();
                }
            } catch (HttpClientErrorException.NotFound ignored) {
                // Realm does not define CONFIGURE_TOTP action
            }

            // 2. Sync existing enabled users in this realm:
            //    - DISABLED clears CONFIGURE_TOTP requiredAction for all users (no forced 2-step verification).
            //    - REQUIRED_ALL forces enrollment for every unenrolled user.
            //    - Protected active admins retain minimum MFA enrollment under OPTIONAL / RISK_BASED.
            JsonNode users = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/admin/realms/{realm}/users")
                            .queryParam("max", 500)
                            .build(realmSlug))
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .retrieve()
                    .body(JsonNode.class);
            if (users == null || !users.isArray()) {
                return;
            }
            for (JsonNode user : users) {
                String uid = user.path("id").asText("");
                boolean enabled = user.path("enabled").asBoolean(false);
                if (!StringUtils.hasText(uid) || !enabled) {
                    continue;
                }
                boolean mustRequireMfa = !disableAll && (requireAll || adminSubs.contains(uid));
                java.util.ArrayList<String> actions = new java.util.ArrayList<>();
                JsonNode reqActions = user.path("requiredActions");
                if (reqActions != null && reqActions.isArray()) {
                    for (JsonNode a : reqActions) {
                        if (StringUtils.hasText(a.asText())) {
                            actions.add(a.asText());
                        }
                    }
                }
                boolean hasAction = actions.contains("CONFIGURE_TOTP");
                if (mustRequireMfa) {
                    if (hasAction) {
                        continue;
                    }
                    List<KeycloakUserCredential> creds = listUserCredentials(realmSlug, uid);
                    boolean alreadyEnrolled = creds.stream().anyMatch(c ->
                            "otp".equalsIgnoreCase(c.type())
                                    || "totp".equalsIgnoreCase(c.type())
                                    || (c.type() != null && c.type().toLowerCase(java.util.Locale.ROOT).contains("webauthn"))
                    );
                    if (!alreadyEnrolled) {
                        actions.add("CONFIGURE_TOTP");
                        restClient.put()
                                .uri("/admin/realms/{realm}/users/{userId}", realmSlug, uid)
                                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(Map.of("requiredActions", actions))
                                .retrieve()
                                .toBodilessEntity();
                    }
                } else if (hasAction) {
                    actions.remove("CONFIGURE_TOTP");
                    restClient.put()
                            .uri("/admin/realms/{realm}/users/{userId}", realmSlug, uid)
                            .header(HttpHeaders.AUTHORIZATION, bearerToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("requiredActions", actions))
                            .retrieve()
                            .toBodilessEntity();
                }
            }
        });
    }

    @Override
    public void sendExecuteActionsEmail(String realmSlug, String userId, List<String> actions) {
        executeVoidWithClassification("sendExecuteActionsEmail(" + realmSlug + "," + userId + ")", () -> restClient.put()
                .uri("/admin/realms/{realm}/users/{userId}/execute-actions-email", realmSlug, userId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(actions != null ? actions : List.of())
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public void setTemporaryPassword(String realmSlug, String userId, String temporaryPassword) {
        if (!StringUtils.hasText(temporaryPassword)) {
            return;
        }
        // Guarantee the account is enabled and email-verified so the temporary password works immediately on first sign-in
        executeVoidWithClassification("enableUserForTempPassword(" + realmSlug + "," + userId + ")", () -> restClient.put()
                .uri("/admin/realms/{realm}/users/{userId}", realmSlug, userId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("enabled", true, "emailVerified", true))
                .retrieve()
                .toBodilessEntity());
        Map<String, Object> body = Map.of(
                "type", "password",
                "value", temporaryPassword,
                "temporary", true
        );
        executeVoidWithClassification("setTemporaryPassword(" + realmSlug + "," + userId + ")", () -> restClient.put()
                .uri("/admin/realms/{realm}/users/{userId}/reset-password", realmSlug, userId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity());
        // Clear any prior brute-force lockout/failure counter so the fresh temporary password works immediately
        try {
            restClient.delete()
                    .uri("/admin/realms/{realm}/attack-detection/brute-force/users/{userId}", realmSlug, userId)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .retrieve()
                    .toBodilessEntity();
        } catch (RuntimeException ignored) {
            // Non-fatal if brute-force detection is disabled or user has no recorded failures
        }
    }

    @Override
    public java.util.Optional<List<String>> getUserRequiredActions(String realmSlug, String userId) {
        if (!StringUtils.hasText(realmSlug) || !StringUtils.hasText(userId)) {
            return java.util.Optional.empty();
        }
        try {
            JsonNode user = restClient.get()
                    .uri("/admin/realms/{realm}/users/{userId}", realmSlug, userId)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .retrieve()
                    .body(JsonNode.class);
            if (user == null || user.isMissingNode()) {
                return java.util.Optional.empty();
            }
            java.util.ArrayList<String> actions = new java.util.ArrayList<>();
            JsonNode arr = user.path("requiredActions");
            if (arr != null && arr.isArray()) {
                for (JsonNode item : arr) {
                    if (StringUtils.hasText(item.asText())) {
                        actions.add(item.asText());
                    }
                }
            }
            return java.util.Optional.of(List.copyOf(actions));
        } catch (RuntimeException ignored) {
            return java.util.Optional.empty();
        }
    }

    @Override
    public void deleteUser(String realmSlug, String userId) {
        executeVoidWithClassification("deleteUser(" + realmSlug + "," + userId + ")", () -> {
            try {
                restClient.delete()
                        .uri("/admin/realms/{realm}/users/{userId}", realmSlug, userId)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken())
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException.NotFound ignored) {
                // Idempotent delete
            }
        });
    }

    @Override
    public boolean clientExists(String realmSlug, String clientId) {
        return executeWithClassification("clientExists(" + realmSlug + "," + clientId + ")", () ->
                findClientInternalId(realmSlug, clientId).isPresent()
        );
    }

    @Override
    public void createClient(String realmSlug, KeycloakClientRequest req) {
        Objects.requireNonNull(req, "req must not be null");
        executeVoidWithClassification("createClient(" + realmSlug + "," + req.clientId() + ")", () -> {
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("pkce.code.challenge.method", "S256");
            if (StringUtils.hasText(req.backchannelLogoutUri())) {
                attributes.put("backchannel.logout.url", req.backchannelLogoutUri());
                attributes.put("backchannel.logout.session.required", "true");
            }

            String effectiveAudience = StringUtils.hasText(req.audience()) ? req.audience() : req.clientId();
            Map<String, Object> audienceMapper = new LinkedHashMap<>();
            audienceMapper.put("name", req.clientId() + "-audience");
            audienceMapper.put("protocol", "openid-connect");
            audienceMapper.put("protocolMapper", "oidc-audience-mapper");
            audienceMapper.put("consentRequired", false);
            audienceMapper.put("config", Map.of(
                    "included.custom.audience", effectiveAudience,
                    "id.token.claim", "false",
                    "access.token.claim", "true"
            ));

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("clientId", req.clientId());
            body.put("name", StringUtils.hasText(req.name()) ? req.name() : req.clientId());
            body.put("enabled", req.enabled());
            body.put("protocol", "openid-connect");
            body.put("publicClient", false);
            body.put("secret", req.secret());
            body.put("baseUrl", req.baseUrl());
            body.put("standardFlowEnabled", true);
            body.put("implicitFlowEnabled", false);
            body.put("directAccessGrantsEnabled", false);
            body.put("serviceAccountsEnabled", false);
            body.put("fullScopeAllowed", false);
            body.put("redirectUris", req.redirectUris() != null ? req.redirectUris() : List.of());
            body.put("webOrigins", req.webOrigins() != null ? req.webOrigins() : List.of());
            body.put("attributes", attributes);
            body.put("defaultClientScopes", HARDENED_DEFAULT_CLIENT_SCOPES);
            body.put("optionalClientScopes", List.of());
            body.put("protocolMappers", List.of(audienceMapper));

            restClient.post()
                    .uri("/admin/realms/{realm}/clients", realmSlug)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        });
    }

    @Override
    public void setClientEnabled(String realmSlug, String clientId, boolean enabled) {
        executeVoidWithClassification("setClientEnabled(" + realmSlug + "," + clientId + ")", () -> {
            String internalId = findClientInternalId(realmSlug, clientId)
                    .orElseThrow(() -> new KeycloakOperationException(
                            "Client not found in Keycloak: realm=" + realmSlug + ", clientId=" + clientId,
                            404,
                            false
                    ));
            Map<String, Object> existing = restClient.get()
                    .uri("/admin/realms/{realm}/clients/{id}", realmSlug, internalId)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .retrieve()
                    .body(MAP_TYPE_REF);
            if (existing == null) {
                throw new KeycloakOperationException(
                        "Client representation not found in Keycloak: realm=" + realmSlug + ", clientId=" + clientId,
                        404,
                        false
                );
            }
            Map<String, Object> updated = new LinkedHashMap<>(existing);
            updated.put("enabled", enabled);
            restClient.put()
                    .uri("/admin/realms/{realm}/clients/{id}", realmSlug, internalId)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(updated)
                    .retrieve()
                    .toBodilessEntity();
        });
    }

    @Override
    public void deleteClient(String realmSlug, String clientId) {
        executeVoidWithClassification("deleteClient(" + realmSlug + "," + clientId + ")", () ->
                findClientInternalId(realmSlug, clientId).ifPresent(internalId -> {
                    try {
                        restClient.delete()
                                .uri("/admin/realms/{realm}/clients/{id}", realmSlug, internalId)
                                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                                .retrieve()
                                .toBodilessEntity();
                    } catch (HttpClientErrorException.NotFound ignored) {
                        // Idempotent delete
                    }
                })
        );
    }

    private Optional<String> findClientInternalId(String realmSlug, String clientId) {
        JsonNode clients = restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/admin/realms/{realm}/clients")
                        .queryParam("clientId", clientId)
                        .build(realmSlug))
                .header(HttpHeaders.AUTHORIZATION, bearerToken())
                .retrieve()
                .body(JsonNode.class);
        if (clients == null || !clients.isArray()) {
            return Optional.empty();
        }
        for (JsonNode client : clients) {
            if (clientId.equals(client.path("clientId").asText())) {
                String id = client.path("id").asText();
                if (StringUtils.hasText(id)) {
                    return Optional.of(id);
                }
            }
        }
        return Optional.empty();
    }

    private Map<String, Object> toUserPayload(KeycloakUserRequest req) {
        return toUserPayload(req, true);
    }

    private Map<String, Object> toUserPayload(KeycloakUserRequest req, boolean includeUsername) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (includeUsername && StringUtils.hasText(req.username())) {
            body.put("username", req.username());
            // Admin-provisioned enterprise accounts should never be blocked by unverified-email checks
            body.put("emailVerified", true);
        }
        body.put("email", req.email());
        if (req.firstName() != null) {
            body.put("firstName", req.firstName());
        }
        if (req.lastName() != null) {
            body.put("lastName", req.lastName());
        }
        body.put("enabled", req.enabled());
        if (req.requiredActions() != null) {
            body.put("requiredActions", req.requiredActions());
        }
        return body;
    }

    private String bearerToken() {
        return "Bearer " + resolveAccessToken();
    }

    private String resolveAccessToken() {
        Instant now = Instant.now();
        String existing = cachedAccessToken;
        if (existing != null && now.isBefore(tokenExpiresAt)) {
            return existing;
        }
        synchronized (tokenLock) {
            now = Instant.now();
            if (cachedAccessToken != null && now.isBefore(tokenExpiresAt)) {
                return cachedAccessToken;
            }
            Map<String, String> creds = secretStore.getSecret(properties.getAdminSecretPath())
                    .orElseThrow(() -> new KeycloakOperationException(
                            "Keycloak admin credentials not found in SecretStore at " + properties.getAdminSecretPath(),
                            503,
                            true
                    ));

            String clientId = StringUtils.hasText(creds.get("client_id")) ? creds.get("client_id") : "admin-cli";
            String clientSecret = creds.get("client_secret");
            String username = creds.get("username");
            String password = creds.get("password");

            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("client_id", clientId);
            if (StringUtils.hasText(username) && StringUtils.hasText(password)) {
                form.add("grant_type", "password");
                form.add("username", username);
                form.add("password", password);
                if (StringUtils.hasText(clientSecret)) {
                    form.add("client_secret", clientSecret);
                }
            } else if (StringUtils.hasText(clientSecret)) {
                form.add("grant_type", "client_credentials");
                form.add("client_secret", clientSecret);
            } else {
                throw new KeycloakOperationException(
                        "Keycloak admin secret at " + properties.getAdminSecretPath() + " is missing usable credentials",
                        500,
                        false
                );
            }

            JsonNode tokenResp;
            try {
                tokenResp = restClient.post()
                        .uri("/realms/{realm}/protocol/openid-connect/token", properties.getTokenRealm())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form)
                        .retrieve()
                        .body(JsonNode.class);
            } catch (RestClientResponseException ex) {
                int status = ex.getStatusCode().value();
                boolean retryable = (status == 429 || status >= 500);
                throw new KeycloakOperationException(
                        "Keycloak token endpoint failed with HTTP " + status,
                        status,
                        retryable,
                        ex
                );
            } catch (ResourceAccessException ex) {
                throw new KeycloakOperationException(
                        "Keycloak token endpoint failed due to network/timeout error",
                        503,
                        true,
                        ex
                );
            }

            if (tokenResp == null || !StringUtils.hasText(tokenResp.path("access_token").asText())) {
                throw new KeycloakOperationException("Keycloak token endpoint did not return access_token", 502, true);
            }
            String token = tokenResp.path("access_token").asText();
            long expiresIn = tokenResp.path("expires_in").asLong(60L);
            long ttlSeconds = expiresIn > 30 ? expiresIn - 15 : Math.max(1L, expiresIn / 2);
            cachedAccessToken = token;
            tokenExpiresAt = Instant.now().plusSeconds(ttlSeconds);
            return token;
        }
    }

    private void executeVoidWithClassification(String operation, Runnable action) {
        executeWithClassification(operation, () -> {
            action.run();
            return null;
        });
    }

    private <T> T executeWithClassification(String operation, Supplier<T> action) {
        boolean retriedOnUnauthorized = false;
        while (true) {
            try {
                return action.get();
            } catch (KeycloakOperationException ex) {
                throw ex;
            } catch (RestClientResponseException ex) {
                int status = ex.getStatusCode().value();
                if (status == 401) {
                    invalidateCachedToken();
                    if (!retriedOnUnauthorized) {
                        retriedOnUnauthorized = true;
                        continue;
                    }
                }
                boolean retryable = (status == 429 || status >= 500);
                throw new KeycloakOperationException(
                        "Keycloak operation " + operation + " failed with HTTP " + status,
                        status,
                        retryable,
                        ex
                );
            } catch (ResourceAccessException ex) {
                throw new KeycloakOperationException(
                        "Keycloak operation " + operation + " failed due to network/timeout error",
                        503,
                        true,
                        ex
                );
            }
        }
    }

    private void invalidateCachedToken() {
        synchronized (tokenLock) {
            cachedAccessToken = null;
            tokenExpiresAt = Instant.EPOCH;
        }
    }

    private static String stripTrailingSlashes(String value) {
        if (value == null) {
            return "";
        }
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }
}
