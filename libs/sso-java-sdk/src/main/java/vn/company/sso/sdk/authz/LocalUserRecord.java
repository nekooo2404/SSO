package vn.company.sso.sdk.authz;

/**
 * Local application user state keyed by immutable {@code (issuer, subject)} pair.
 */
public record LocalUserRecord(
        String issuer,
        String subject,
        String tenantSlug,
        boolean active,
        boolean tenantActive,
        long grantVersion
) {
}
