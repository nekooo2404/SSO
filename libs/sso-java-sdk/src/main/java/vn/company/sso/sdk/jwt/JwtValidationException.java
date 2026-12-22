package vn.company.sso.sdk.jwt;

/**
 * Exception raised during offline JWT or JWKS validation carrying the exact HTTP status
 * that the calling application must return (401 for authentication/token errors, 503 for JWKS outage).
 */
public class JwtValidationException extends RuntimeException {

    private final int httpStatus;
    private final String errorCode;

    public JwtValidationException(int httpStatus, String errorCode, String message) {
        super(message);
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
    }

    public JwtValidationException(int httpStatus, String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
