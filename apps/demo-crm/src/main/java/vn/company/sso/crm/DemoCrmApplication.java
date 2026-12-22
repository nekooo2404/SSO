package vn.company.sso.crm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import vn.company.sso.crm.config.CrmProperties;

@SpringBootApplication
@EnableConfigurationProperties(CrmProperties.class)
public class DemoCrmApplication {

    public static void main(String[] args) {
        SpringApplication.run(DemoCrmApplication.class, args);
    }
}
