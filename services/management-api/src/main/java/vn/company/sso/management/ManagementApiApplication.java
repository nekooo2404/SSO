package vn.company.sso.management;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.config.SecurityProperties;
import vn.company.sso.management.secret.VaultProperties;

@SpringBootApplication
@EnableConfigurationProperties({GovernanceProperties.class, SecurityProperties.class, VaultProperties.class})
public class ManagementApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(ManagementApiApplication.class, args);
    }
}
