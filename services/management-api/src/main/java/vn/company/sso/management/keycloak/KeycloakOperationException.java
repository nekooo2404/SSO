package vn.company.sso.management.keycloak;

public class KeycloakOperationException extends RuntimeException {

    private final int httpStatus;
    private final boolean retryable;

    public KeycloakOperationException(String message, int httpStatus, boolean retryable) {
        super(message);
        this.httpStatus = httpStatus;
        this.retryable = retryable;
    }

    public KeycloakOperationException(String message, int httpStatus, boolean retryable, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
