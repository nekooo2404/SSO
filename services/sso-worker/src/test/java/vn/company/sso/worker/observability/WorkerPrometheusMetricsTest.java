package vn.company.sso.worker.observability;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpoint;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.company.sso.worker.SsoWorkerApplication;
import vn.company.sso.worker.config.WorkerProperties;
import vn.company.sso.worker.probe.AntiSsrfIpProbeService;
import vn.company.sso.worker.probe.CidrMatcher;
import vn.company.sso.worker.probe.DnsResolver;
import vn.company.sso.worker.probe.ProbeResult;
import vn.company.sso.worker.probe.ProbeTarget;

import java.net.InetAddress;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = {SsoWorkerApplication.class, WorkerPrometheusMetricsTest.TestWorkerConfig.class})
@AutoConfigureMockMvc
@AutoConfigureObservability
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:worker_prom_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "sso.worker.probe.enabled=false",
        "sso.worker.outbox.enabled=false",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "management.health.rabbit.enabled=false"
})
class WorkerPrometheusMetricsTest {

    @TestConfiguration
    static class TestWorkerConfig {
        @Bean("rabbitListenerContainerFactory")
        @Primary
        RabbitListenerContainerFactory<MessageListenerContainer> stubRabbitListenerContainerFactory() {
            return new RabbitListenerContainerFactory<>() {
                @Override
                public MessageListenerContainer createListenerContainer(RabbitListenerEndpoint endpoint) {
                    return mock(MessageListenerContainer.class);
                }

                @Override
                public MessageListenerContainer createListenerContainer() {
                    return mock(MessageListenerContainer.class);
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private WorkerMetrics workerMetrics;

    @Autowired
    private CidrMatcher cidrMatcher;

    @Autowired
    private WorkerProperties workerProperties;

    @MockitoBean
    private RabbitTemplate rabbitTemplate;

    @Test
    void prometheusEndpointReturns200AndExposesWorkerMetrics() throws Exception {
        InetAddress metadataIp = cidrMatcher.parseIpLiteralToInetAddress("169.254.169.254");
        DnsResolver metadataDns = fqdn -> List.of(metadataIp);
        AntiSsrfIpProbeService probeService = new AntiSsrfIpProbeService(
                cidrMatcher,
                metadataDns,
                workerProperties,
                (ip, port, cto, rto) -> {
                    throw new AssertionError("Connector must not be called for SSRF-blocked IP");
                },
                workerMetrics
        );

        ProbeResult probeResult = probeService.probe(new ProbeTarget(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "metadata.evil.local",
                List.of("10.20.30.0/24"),
                443,
                "/health",
                0
        ));
        assertThat(probeResult.passed()).isFalse();

        workerMetrics.incrementOutboxPublished();
        workerMetrics.incrementAckProcessed();

        MvcResult result = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .contains("sso_probe_ssrf_blocked_total")
                .contains("sso_worker_outbox_published_total")
                .contains("sso_worker_ack_processed_total");

        assertThat(extractMetricValue(body, "sso_probe_ssrf_blocked_total")).isGreaterThanOrEqualTo(1.0);
        assertThat(extractMetricValue(body, "sso_worker_outbox_published_total")).isGreaterThanOrEqualTo(1.0);
        assertThat(extractMetricValue(body, "sso_worker_ack_processed_total")).isGreaterThanOrEqualTo(1.0);
    }

    private static double extractMetricValue(String prometheusBody, String metricName) {
        for (String line : prometheusBody.split("\\r?\\n")) {
            if (line.startsWith(metricName + " ") || line.startsWith(metricName + "{")) {
                String[] parts = line.trim().split("\\s+");
                return Double.parseDouble(parts[parts.length - 1]);
            }
        }
        throw new AssertionError("Metric not found in Prometheus scrape output: " + metricName);
    }
}
