package vn.company.sso.management.entitlement;

public enum GovernanceMode {
    /** Tenant currently has no active software entitlements. */
    NO_APPS,
    /** Tenant has exactly 1 active software entitlement: Company Owner acts directly as its App Owner/Admin. */
    SINGLE_APP_OWNER,
    /** Tenant has 2+ active software entitlements: Company Owner manages Core HRM & delegates App Admins per software. */
    MULTI_APP_DELEGATED
}
