package vn.company.sso.management.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

import java.util.Objects;
import java.util.regex.Pattern;

public class StepUpOAuth2AuthorizationRequestResolver implements OAuth2AuthorizationRequestResolver {

    public static final int MAX_ALLOWED_MAX_AGE_SECONDS = 3600;
    private static final Pattern DIGITS_ONLY = Pattern.compile("^\\d+$");

    private final DefaultOAuth2AuthorizationRequestResolver delegate;

    public StepUpOAuth2AuthorizationRequestResolver(
            ClientRegistrationRepository clientRegistrationRepository,
            String authorizationRequestBaseUri
    ) {
        Objects.requireNonNull(clientRegistrationRepository, "clientRegistrationRepository must not be null");
        this.delegate = new DefaultOAuth2AuthorizationRequestResolver(
                clientRegistrationRepository,
                authorizationRequestBaseUri
        );
        this.delegate.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
        OAuth2AuthorizationRequest authRequest = safeResolve(() -> delegate.resolve(request));
        return applyMaxAge(authRequest, request);
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
        OAuth2AuthorizationRequest authRequest =
                safeResolve(() -> delegate.resolve(request, clientRegistrationId));
        return applyMaxAge(authRequest, request);
    }

    private OAuth2AuthorizationRequest safeResolve(java.util.function.Supplier<OAuth2AuthorizationRequest> supplier) {
        try {
            return supplier.get();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private OAuth2AuthorizationRequest applyMaxAge(
            OAuth2AuthorizationRequest authRequest,
            HttpServletRequest request
    ) {
        if (authRequest == null || request == null) {
            return authRequest;
        }
        String rawMaxAge = request.getParameter("max_age");
        if (rawMaxAge == null || rawMaxAge.isBlank()) {
            return authRequest;
        }
        String trimmed = rawMaxAge.trim();
        if (!DIGITS_ONLY.matcher(trimmed).matches()) {
            return authRequest;
        }
        long parsed;
        try {
            parsed = Long.parseLong(trimmed);
        } catch (NumberFormatException ignored) {
            parsed = MAX_ALLOWED_MAX_AGE_SECONDS;
        }
        long capped = Math.min(parsed, MAX_ALLOWED_MAX_AGE_SECONDS);
        return OAuth2AuthorizationRequest.from(authRequest)
                .additionalParameters(params -> params.put("max_age", String.valueOf(capped)))
                .build();
    }
}
