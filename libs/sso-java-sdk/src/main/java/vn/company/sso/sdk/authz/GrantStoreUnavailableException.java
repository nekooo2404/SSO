package vn.company.sso.sdk.authz;

/**
 * Raised by {@link LocalGrantStore} when the backing authorization store is unreachable or failing,
 * instructing {@link LocalAuthorizationService} to fail closed with HTTP 503.
 */
public class GrantStoreUnavailableException extends RuntimeException {

    public GrantStoreUnavailableException(String message) {
        super(message);
    }

    public GrantStoreUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
