package vn.company.sso.management.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import vn.company.sso.management.config.GovernanceProperties;

import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public class StepUpOAuth2AuthorizationRequestResolver implements OAuth2AuthorizationRequestResolver {

    public static final int MAX_ALLOWED_MAX_AGE_SECONDS = 3600;
    private static final Pattern DIGITS_ONLY = Pattern.compile("^\\d+$");
    private static final Set<String> ALLOWED_KC_ACTIONS = Set.of(
            "webauthn-register-passwordless",
            "webauthn-register",
            "CONFIGURE_TOTP"
    );

    private final DefaultOAuth2AuthorizationRequestResolver delegate;
    private final String defaultStepUpAcr;
    private final Set<String> allowedAcrValues;

    public StepUpOAuth2AuthorizationRequestResolver(
            ClientRegistrationRepository clientRegistrationRepository,
            String authorizationRequestBaseUri
    ) {
        this(
                clientRegistrationRepository,
                authorizationRequestBaseUri,
                new GovernanceProperties()
        );
    }

    public StepUpOAuth2AuthorizationRequestResolver(
            ClientRegistrationRepository clientRegistrationRepository,
            String authorizationRequestBaseUri,
            GovernanceProperties governanceProperties
    ) {
        Objects.requireNonNull(clientRegistrationRepository, "clientRegistrationRepository must not be null");
        GovernanceProperties effectiveProps = governanceProperties != null ? governanceProperties : new GovernanceProperties();
        this.defaultStepUpAcr = effectiveProps.getStepUpRequiredAcr();
        this.allowedAcrValues = Set.copyOf(effectiveProps.getAcrLoaMap().keySet());
        this.delegate = new DefaultOAuth2AuthorizationRequestResolver(
                clientRegistrationRepository,
                authorizationRequestBaseUri
        );
        this.delegate.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
        OAuth2AuthorizationRequest authRequest = safeResolve(() -> delegate.resolve(request));
        return applyStepUpParameters(authRequest, request);
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
        OAuth2AuthorizationRequest authRequest =
                safeResolve(() -> delegate.resolve(request, clientRegistrationId));
        return applyStepUpParameters(authRequest, request);
    }

    private OAuth2AuthorizationRequest safeResolve(java.util.function.Supplier<OAuth2AuthorizationRequest> supplier) {
        try {
            return supplier.get();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private OAuth2AuthorizationRequest applyStepUpParameters(
            OAuth2AuthorizationRequest authRequest,
            HttpServletRequest request
    ) {
        if (authRequest == null || request == null) {
            return authRequest;
        }
        String rawMaxAge = request.getParameter("max_age");
        String rawPrompt = request.getParameter("prompt");
        String rawAcrValues = request.getParameter("acr_values");
        String rawKcAction = request.getParameter("kc_action");

        boolean hasValidMaxAge = rawMaxAge != null && !rawMaxAge.isBlank()
                && DIGITS_ONLY.matcher(rawMaxAge.trim()).matches();
        boolean forceLoginPrompt = rawPrompt != null && "login".equals(rawPrompt.trim());
        String validatedAcr = validateAcrValues(rawAcrValues);
        String validatedKcAction = validateKcAction(rawKcAction);

        // When step-up max_age is explicitly requested without acr_values, enforce the configured step-up ACR (LoA 2)
        if (validatedAcr == null && hasValidMaxAge && defaultStepUpAcr != null && !defaultStepUpAcr.isBlank()) {
            validatedAcr = defaultStepUpAcr;
        }

        if (!hasValidMaxAge && !forceLoginPrompt && validatedAcr == null && validatedKcAction == null) {
            return authRequest;
        }

        long capped = -1;
        if (hasValidMaxAge) {
            long parsed;
            try {
                parsed = Long.parseLong(rawMaxAge.trim());
            } catch (NumberFormatException ignored) {
                parsed = MAX_ALLOWED_MAX_AGE_SECONDS;
            }
            capped = Math.min(parsed, MAX_ALLOWED_MAX_AGE_SECONDS);
        }
        final long finalMaxAge = capped;
        final String finalAcrValues = validatedAcr;
        final String finalKcAction = validatedKcAction;
        return OAuth2AuthorizationRequest.from(authRequest)
                .additionalParameters(params -> {
                    if (finalMaxAge >= 0) {
                        params.put("max_age", String.valueOf(finalMaxAge));
                    }
                    if (finalAcrValues != null) {
                        params.put("acr_values", finalAcrValues);
                    }
                    if (forceLoginPrompt) {
                        params.put("prompt", "login");
                    }
                    if (finalKcAction != null) {
                        params.put("kc_action", finalKcAction);
                    }
                })
                .build();
    }

    private String validateKcAction(String rawKcAction) {
        if (rawKcAction == null || rawKcAction.isBlank()) {
            return null;
        }
        String trimmed = rawKcAction.trim();
        return ALLOWED_KC_ACTIONS.contains(trimmed) ? trimmed : null;
    }

    private String validateAcrValues(String rawAcrValues) {
        if (rawAcrValues == null || rawAcrValues.isBlank()) {
            return null;
        }
        String trimmed = rawAcrValues.trim();
        if (allowedAcrValues.contains(trimmed)) {
            return trimmed;
        }
        return null;
    }
}
