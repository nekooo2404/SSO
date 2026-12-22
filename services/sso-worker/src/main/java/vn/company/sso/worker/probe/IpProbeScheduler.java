package vn.company.sso.worker.probe;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.company.sso.worker.config.WorkerProperties;
import vn.company.sso.worker.persistence.WorkerJdbcRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Component
public class IpProbeScheduler {

    private static final Logger log = LoggerFactory.getLogger(IpProbeScheduler.class);

    private final WorkerJdbcRepository repository;
    private final AntiSsrfIpProbeService probeService;
    private final WorkerProperties properties;

    public IpProbeScheduler(
            WorkerJdbcRepository repository,
            AntiSsrfIpProbeService probeService,
            WorkerProperties properties
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.probeService = Objects.requireNonNull(probeService, "probeService must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Scheduled(
            fixedDelayString = "${sso.worker.probe.fixed-delay-ms:10000}",
            initialDelayString = "${sso.worker.probe.initial-delay-ms:5000}"
    )
    public int pollAndProbe() {
        if (!properties.getProbe().isEnabled()) {
            return 0;
        }
        int batchSize = Math.max(1, properties.getProbe().getBatchSize());
        int maxAttempts = Math.max(1, properties.getProbe().getMaxAttempts());
        List<ProbeTarget> targets = repository.findPendingProbeTargets(batchSize, maxAttempts);

        int processed = 0;
        for (ProbeTarget target : targets) {
            ProbeResult result;
            try {
                result = probeService.probe(target);
            } catch (RuntimeException ex) {
                log.error("Unexpected error while probing configId={} fqdn={}: {}",
                        target.configId(), target.fqdn(), ex.getMessage());
                result = ProbeResult.failed("Unexpected probe error: " + ex.getMessage());
            }
            Instant now = Instant.now();
            if (result.passed()) {
                repository.markProbePassed(target.configId(), now);
                log.info("IP probe PASSED configId={} appId={} fqdn={} resolvedIp={}",
                        target.configId(), target.applicationId(), target.fqdn(), result.resolvedIp());
            } else {
                int nextAttempts = target.currentAttempts() + 1;
                repository.recordProbeFailure(
                        target.configId(),
                        nextAttempts,
                        maxAttempts,
                        result.errorSummary(),
                        now
                );
                log.warn("IP probe FAILED configId={} appId={} fqdn={} attempt={}/{} reason={}",
                        target.configId(), target.applicationId(), target.fqdn(),
                        nextAttempts, maxAttempts, result.errorSummary());
            }
            processed++;
        }
        return processed;
    }
}
