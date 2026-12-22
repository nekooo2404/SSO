package vn.company.sso.management.tenant;

public interface TenantProvisioner {

    IsolationMode supportedMode();

    void provision(TenantEntity tenant, String initialAdminUsername, String initialAdminEmail, String operationId);

    void disable(TenantEntity tenant);

    void decommission(TenantEntity tenant);
}
