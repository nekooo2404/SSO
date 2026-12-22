package vn.company.sso.sdk.bff;

/**
 * Abstraction for executing the OAuth2 {@code /token} refresh call against the SSO provider.
 */
@FunctionalInterface
public interface TokenRefresher {

    TokenRefreshResult refresh(String sessionId, String refreshToken) throws TokenRefreshException;
}
