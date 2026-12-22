package vn.company.sso.management.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.exception.StepUpRequiredException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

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
        int maxAge = governanceProperties.getStepUpMaxAgeSeconds();
        Instant authTime = principal != null ? principal.authTime() : null;
        if (authTime == null) {
            throw new StepUpRequiredException(maxAge, "Missing auth_time claim; step-up MFA required");
        }
        long ageSeconds = Duration.between(authTime, clock.instant()).getSeconds();
        if (ageSeconds > maxAge || ageSeconds < -MAX_FUTURE_SKEW_SECONDS) {
            throw new StepUpRequiredException(
                    maxAge,
                    "Step-up MFA required; auth_time age " + ageSeconds + "s exceeds maxAge " + maxAge + "s"
            );
        }
    }
}
