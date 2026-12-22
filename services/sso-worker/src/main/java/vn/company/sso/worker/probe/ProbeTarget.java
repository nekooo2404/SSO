package vn.company.sso.worker.probe;

import java.util.List;
import java.util.UUID;

public record ProbeTarget(
        UUID configId,
        UUID applicationId,
        String fqdn,
        List<String> serviceCidrs,
        int port,
        String healthPath,
        int currentAttempts
) {
}
