package vn.company.sso.management.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.exception.StepUpRequiredException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Enforces RFC 9470 §6.1 Step-Up Authentication: verifies BOTH achieved Level of Authentication
 * (via {@code acr} -> LoA mapping) AND {@code auth_time} freshness against per-operation policies.
 */
@Component
public class StepUpMfaGuard {

    private static final long MAX_FUTURE_SKEW_SECONDS = 60;

    private final GovernanceProperties governanceProperties;
    private final Clock clock;

    @Autowired
    public StepUpMfaGuard(GovernanceProperties governanceProperties) {
        this(governanceProperties, Clock.systemUTC());
    }

    public StepUpMfaGuard(GovernanceProperties governanceProperties, Clock clock) {
        this.governanceProperties = Objects.requireNonNull(governanceProperties, "governanceProperties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public void requireFreshMfa(AdminPrincipal principal) {
        requireStepUp(principal, StepUpOperation.SENSITIVE_ADMIN_MUTATION);
    }

    public void requireStepUp(AdminPrincipal principal, StepUpOperation operation) {
        requireStepUp(
                principal != null ? principal.authTime() : null,
                principal != null ? principal.acr() : null,
                operation
        );
    }

    public void requireStepUp(Instant authTime, String currentAcr, StepUpOperation operation) {
        StepUpOperation effectiveOp = operation != null ? operation : StepUpOperation.SENSITIVE_ADMIN_MUTATION;
        int maxAge = resolveMaxAgeSeconds(effectiveOp);
        String requiredAcr = governanceProperties.getStepUpRequiredAcr();

        if (governanceProperties.isStepUpEnforceAcr()) {
            int requiredLoa = Math.max(2, governanceProperties.resolveLoa(requiredAcr));
            if (currentAcr == null || currentAcr.isBlank()) {
                throw new StepUpRequiredException(
                        maxAge,
                        requiredAcr,
                        null,
                        "MISSING_ACR",
                        effectiveOp,
                        "Missing acr claim; step-up MFA (" + requiredAcr + ") required for " + effectiveOp
                );
            }
            int achievedLoa = governanceProperties.resolveLoa(currentAcr);
            if (achievedLoa < requiredLoa) {
                throw new StepUpRequiredException(
                        maxAge,
                        requiredAcr,
                        currentAcr,
                        "INSUFFICIENT_ACR",
                        effectiveOp,
                        "Session acr=" + currentAcr + " (LoA " + achievedLoa + ") is below required "
                                + requiredAcr + " (LoA " + requiredLoa + ") for " + effectiveOp
                );
            }
        }

        if (authTime == null) {
            throw new StepUpRequiredException(
                    maxAge,
                    requiredAcr,
                    currentAcr,
                    "MISSING_AUTH_TIME",
                    effectiveOp,
                    "Missing auth_time claim; step-up MFA required for " + effectiveOp
            );
        }
        long ageSeconds = Duration.between(authTime, clock.instant()).getSeconds();
        if (ageSeconds > maxAge) {
            throw new StepUpRequiredException(
                    maxAge,
                    requiredAcr,
                    currentAcr,
                    "STALE_AUTH_TIME",
                    effectiveOp,
                    "Step-up MFA required; auth_time age " + ageSeconds + "s exceeds maxAge " + maxAge + "s for " + effectiveOp
            );
        }
        if (ageSeconds < -MAX_FUTURE_SKEW_SECONDS) {
            throw new StepUpRequiredException(
                    maxAge,
                    requiredAcr,
                    currentAcr,
                    "INVALID_AUTH_TIME",
                    effectiveOp,
                    "Step-up MFA required; auth_time is in the future (" + ageSeconds + "s) for " + effectiveOp
            );
        }
    }

    public int resolveMaxAgeSeconds(StepUpOperation operation) {
        if (operation == null) {
            return governanceProperties.getStepUpMaxAgeSeconds();
        }
        return switch (operation) {
            case SECRET_HANDOFF -> governanceProperties.getStepUpSecretHandoffMaxAgeSeconds();
            case POLICY_CHANGE -> governanceProperties.getStepUpPolicyChangeMaxAgeSeconds();
            case APPROVAL_DECISION, SENSITIVE_ADMIN_MUTATION -> governanceProperties.getStepUpMaxAgeSeconds();
        };
    }
}
