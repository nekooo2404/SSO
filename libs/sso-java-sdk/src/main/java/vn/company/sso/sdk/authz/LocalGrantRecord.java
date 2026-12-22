package vn.company.sso.sdk.authz;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Local time-bounded, revocable RBAC/ABAC grant record owned strictly by the application.
 */
public record LocalGrantRecord(
        String grantId,
        String permission,
        Instant validFrom,
        Instant validUntil,
        boolean revoked,
        Map<String, Object> abacScope
) {
    public LocalGrantRecord {
        abacScope = (abacScope == null || abacScope.isEmpty())
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(abacScope));
    }
}
