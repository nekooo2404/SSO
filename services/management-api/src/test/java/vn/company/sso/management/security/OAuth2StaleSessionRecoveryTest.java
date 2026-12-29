package vn.company.sso.management.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import vn.company.sso.management.config.SecurityConfig;

import static org.assertj.core.api.Assertions.assertThat;

class OAuth2StaleSessionRecoveryTest {

    private final ClientRegistrationRepository registrations = registrationId -> {
        if ("qts".equals(registrationId) || "platform".equals(registrationId)) {
            return ClientRegistration.withRegistrationId(registrationId)
                    .clientId("admin-portal")
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                    .authorizationUri("https://sso.qtsgroup.vn/realms/" + registrationId + "/protocol/openid-connect/auth")
                    .tokenUri("https://sso.qtsgroup.vn/realms/" + registrationId + "/protocol/openid-connect/token")
                    .build();
        }
        return null;
    };

    private final AuthenticationFailureHandler failureHandler =
            new SecurityConfig().oauth2FailureHandler(registrations);

    @Test
    void firstStaleCallbackAutomaticallyStartsFreshAuthorizationRequest() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/login/oauth2/code/qts");
        MockHttpServletResponse res = new MockHttpServletResponse();

        failureHandler.onAuthenticationFailure(
                req,
                res,
                new OAuth2AuthenticationException(new OAuth2Error("authorization_request_not_found"))
        );

        assertThat(res.getRedirectedUrl()).isEqualTo("/oauth2/authorization/qts");
    }

    @Test
    void secondConsecutiveStaleCallbackBreaksLoopAndRedirectsToExpiredNotice() throws Exception {
        MockHttpSession session = new MockHttpSession();

        MockHttpServletRequest req1 = new MockHttpServletRequest("GET", "/login/oauth2/code/qts");
        req1.setSession(session);
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        failureHandler.onAuthenticationFailure(
                req1,
                res1,
                new OAuth2AuthenticationException(new OAuth2Error("invalid_state_parameter"))
        );
        assertThat(res1.getRedirectedUrl()).isEqualTo("/oauth2/authorization/qts");

        MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/login/oauth2/code/qts");
        req2.setSession(session);
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        failureHandler.onAuthenticationFailure(
                req2,
                res2,
                new OAuth2AuthenticationException(new OAuth2Error("invalid_state_parameter"))
        );
        assertThat(res2.getRedirectedUrl()).isEqualTo("/?auth_error=expired");
    }

    @Test
    void unknownOrUnsafeRegistrationIdNeverRedirectsToArbitraryPath() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/login/oauth2/code/unknown-realm");
        MockHttpServletResponse res = new MockHttpServletResponse();

        failureHandler.onAuthenticationFailure(
                req,
                res,
                new OAuth2AuthenticationException(new OAuth2Error("authorization_request_not_found"))
        );

        assertThat(res.getRedirectedUrl()).isEqualTo("/?auth_error=expired");
    }

    @Test
    void nonStaleOAuth2ErrorRedirectsToGenericAuthError() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/login/oauth2/code/qts");
        MockHttpServletResponse res = new MockHttpServletResponse();

        failureHandler.onAuthenticationFailure(
                req,
                res,
                new OAuth2AuthenticationException(new OAuth2Error("access_denied"))
        );

        assertThat(res.getRedirectedUrl()).isEqualTo("/?auth_error=1");
    }
}
