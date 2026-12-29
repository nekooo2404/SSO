package vn.company.sso.management.exception;

import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.security.StepUpOperation;

public class StepUpRequiredException extends RuntimeException {

    private final int maxAge;
    private final String requiredAcr;
    private final String currentAcr;
    private final String reason;
    private final StepUpOperation operation;

    public StepUpRequiredException(int maxAge, String message) {
        this(maxAge, GovernanceProperties.DEFAULT_LOA2_ACR, null, "STEP_UP_REQUIRED", StepUpOperation.SENSITIVE_ADMIN_MUTATION, message);
    }

    public StepUpRequiredException(
            int maxAge,
            String requiredAcr,
            String currentAcr,
            String reason,
            StepUpOperation operation,
            String message
    ) {
        super(message);
        this.maxAge = maxAge;
        this.requiredAcr = requiredAcr;
        this.currentAcr = currentAcr;
        this.reason = reason;
        this.operation = operation;
    }

    public int getMaxAge() {
        return maxAge;
    }

    public String getRequiredAcr() {
        return requiredAcr;
    }

    public String getCurrentAcr() {
        return currentAcr;
    }

    public String getReason() {
        return reason;
    }

    public StepUpOperation getOperation() {
        return operation;
    }
}
