package vn.company.sso.management.tenant;

public interface TenantProvisioner {

    IsolationMode supportedMode();

    void provision(TenantEntity tenant, String initialAdminUsername, String initialAdminEmail, String operationId);

    default void provision(
            TenantEntity tenant,
            String initialAdminUsername,
            String initialAdminEmail,
            String initialAdminFullName,
            String operationId
    ) {
        provision(tenant, initialAdminUsername, initialAdminEmail, operationId);
    }

    void disable(TenantEntity tenant);

    void rename(TenantEntity tenant, String oldSlug, String newSlug);

    void decommission(TenantEntity tenant);
}
