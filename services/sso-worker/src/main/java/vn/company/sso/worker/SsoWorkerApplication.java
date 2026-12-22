package vn.company.sso.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;
import vn.company.sso.worker.config.WorkerProperties;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(WorkerProperties.class)
public class SsoWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(SsoWorkerApplication.class, args);
    }
}
