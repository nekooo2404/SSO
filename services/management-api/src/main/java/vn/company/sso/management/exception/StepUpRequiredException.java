package vn.company.sso.management.exception;

public class StepUpRequiredException extends RuntimeException {

    private final int maxAge;

    public StepUpRequiredException(int maxAge, String message) {
        super(message);
        this.maxAge = maxAge;
    }

    public int getMaxAge() {
        return maxAge;
    }
}
