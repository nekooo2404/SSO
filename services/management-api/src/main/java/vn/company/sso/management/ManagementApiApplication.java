package vn.company.sso.management;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.config.SecurityProperties;
import vn.company.sso.management.identity.HrmProperties;
import vn.company.sso.management.keycloak.KeycloakProperties;
import vn.company.sso.management.secret.VaultProperties;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({
        GovernanceProperties.class,
        SecurityProperties.class,
        VaultProperties.class,
        KeycloakProperties.class,
        HrmProperties.class
})
public class ManagementApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(ManagementApiApplication.class, args);
    }
}
