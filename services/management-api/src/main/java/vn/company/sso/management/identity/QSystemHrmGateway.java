package vn.company.sso.management.identity;

import java.util.List;

public interface QSystemHrmGateway {

    List<QSystemEmployeeRecord> fetchEmployees(QSystemHrmTarget target);

    void notifyIdentityLink(QSystemHrmTarget target, QSystemIdentityLinkPayload payload);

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
