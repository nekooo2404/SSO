package vn.company.sso.management.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

@Component
public class GovernanceStartupGuard implements InitializingBean {

    private final GovernanceProperties governanceProperties;
    private final Environment environment;

    public GovernanceStartupGuard(GovernanceProperties governanceProperties, Environment environment) {
        this.governanceProperties = governanceProperties;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        boolean prodActive = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(profile -> "prod".equalsIgnoreCase(profile));

        if (governanceProperties.isAutoApproveEnabled() && prodActive) {
            throw new IllegalStateException(
                    "Refusing to start management-api: sso.governance.auto-approve-enabled=true is forbidden when Spring profile 'prod' is active"
            );
        }
    }
}
