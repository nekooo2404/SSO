package vn.company.sso.management.identity;

import java.util.List;

public interface QSystemHrmGateway {

    List<QSystemEmployeeRecord> fetchEmployees(QSystemHrmTarget target);

    void notifyIdentityLink(QSystemHrmTarget target, QSystemIdentityLinkPayload payload);

    default SiloHealthProbeResult probeSiloHealth(String baseUrl) {
        return new SiloHealthProbeResult(false, 0, null, null, null, 0, "Health probe not implemented");
    }

    default boolean pushEntitlementSnapshot(QSystemHrmTarget target, String productCode, Object snapshotPayload) {
        return false;
    }

    record SiloHealthProbeResult(
            boolean healthy,
            int latencyMs,
            String tenantSlug,
            String governanceMode,
            String commercialStatus,
            int enabledModuleCount,
            String summary
    ) {
    }

    record QSystemHrmTarget(
            String baseUrl,
            String tenantSlug,
            String hmacSecretPath
    ) {
    }

    record QSystemEmployeeRecord(
            String userId,
            String employeeCode,
            String email,
            String fullName,
            String status,
            boolean legalHold,
            long sourceVersion,
            String ssoIssuer,
            String ssoSubject
    ) {
    }

    record QSystemIdentityLinkPayload(
            String userId,
            String employeeCode,
            String issuer,
            String subject,
            String tenantSlug,
            long sourceVersion
    ) {
    }
}
