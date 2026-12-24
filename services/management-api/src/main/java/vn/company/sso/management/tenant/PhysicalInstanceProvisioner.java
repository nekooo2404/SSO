package vn.company.sso.management.tenant;

import org.springframework.stereotype.Component;

@Component
public class PhysicalInstanceProvisioner implements TenantProvisioner {

    private static final String UNSUPPORTED_MESSAGE =
            "Physical instance provisioning requires Phase 4 K8s automation";

    @Override
    public IsolationMode supportedMode() {
        return IsolationMode.PHYSICAL_INSTANCE;
    }

    @Override
    public void provision(
            TenantEntity tenant,
            String initialAdminUsername,
            String initialAdminEmail,
            String operationId
    ) {
        throw new UnsupportedOperationException(UNSUPPORTED_MESSAGE);
    }

    @Override
    public void disable(TenantEntity tenant) {
        throw new UnsupportedOperationException(UNSUPPORTED_MESSAGE);
    }

    @Override
    public void rename(TenantEntity tenant, String oldSlug, String newSlug) {
        throw new UnsupportedOperationException(UNSUPPORTED_MESSAGE);
    }

    @Override
    public void decommission(TenantEntity tenant) {
        throw new UnsupportedOperationException(UNSUPPORTED_MESSAGE);
    }
}
