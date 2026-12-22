package vn.company.sso.sdk.bff;

import java.util.Objects;

/**
 * Classifies OAuth2 {@code /token} refresh failures into permanent ({@code invalid_grant})
 * vs transient ({@code 429}/{@code 5xx}/timeout) errors.
 */
public class TokenRefreshException extends RuntimeException {

    public enum ErrorType {
        INVALID_GRANT,
        TRANSIENT_ERROR
    }

    private final ErrorType errorType;
    private final int httpStatus;
    private final String errorCode;

    public TokenRefreshException(ErrorType errorType, int httpStatus, String errorCode, String message) {
        super(message);
        this.errorType = Objects.requireNonNull(errorType, "errorType must not be null");
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
    }

    public TokenRefreshException(
            ErrorType errorType,
            int httpStatus,
            String errorCode,
            String message,
            Throwable cause
    ) {
        super(message, cause);
        this.errorType = Objects.requireNonNull(errorType, "errorType must not be null");
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
    }

    public static TokenRefreshException invalidGrant(String message) {
        return new TokenRefreshException(ErrorType.INVALID_GRANT, 400, "invalid_grant", message);
    }

    public static TokenRefreshException transientError(int httpStatus, String errorCode, String message) {
        return new TokenRefreshException(ErrorType.TRANSIENT_ERROR, httpStatus, errorCode, message);
    }

    public static TokenRefreshException transientError(
            int httpStatus,
            String errorCode,
            String message,
            Throwable cause
    ) {
        return new TokenRefreshException(ErrorType.TRANSIENT_ERROR, httpStatus, errorCode, message, cause);
    }

    public ErrorType getErrorType() {
        return errorType;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public boolean isPermanent() {
        return errorType == ErrorType.INVALID_GRANT;
    }

    public boolean isTransient() {
        return errorType == ErrorType.TRANSIENT_ERROR;
    }
}
