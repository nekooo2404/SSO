package vn.company.sso.crm.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Component
public class CrmSsoMetrics {

    private static final List<String> INITIAL_JWT_REJECTION_REASONS = List.of(
            "UNKNOWN_KID",
            "JWKS_UNAVAILABLE",
            "INVALID_SIGNATURE",
            "TOKEN_EXPIRED",
            "SESSION_REVOKED"
    );

    private static final List<String> INITIAL_BCL_OUTCOMES = List.of(
            "accepted",
            "rejected",
            "offline"
    );

    private final MeterRegistry meterRegistry;

    public CrmSsoMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
        for (String reason : INITIAL_JWT_REJECTION_REASONS) {
            jwtRejectedCounter(reason);
        }
        for (String outcome : INITIAL_BCL_OUTCOMES) {
            bclReceivedCounter(outcome);
        }
    }

    public void recordJwtRejected(String reason) {
        jwtRejectedCounter(normalizeReason(reason)).increment();
    }

    public void recordBclReceived(String outcome) {
        bclReceivedCounter(normalizeOutcome(outcome)).increment();
    }

    public double getJwtRejectedCount(String reason) {
        return jwtRejectedCounter(normalizeReason(reason)).count();
    }

    public double getBclReceivedCount(String outcome) {
        return bclReceivedCounter(normalizeOutcome(outcome)).count();
    }

    private Counter jwtRejectedCounter(String normalizedReason) {
        return Counter.builder("sso_jwt_rejected")
                .description("Total Bearer JWT authentication attempts rejected by demo-crm")
                .tag("reason", normalizedReason)
                .register(meterRegistry);
    }

    private Counter bclReceivedCounter(String normalizedOutcome) {
        return Counter.builder("sso_bcl_received")
                .description("Total OIDC back-channel logout requests received by demo-crm")
                .tag("outcome", normalizedOutcome)
                .register(meterRegistry);
    }

    private static String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "UNKNOWN";
        }
        String sanitized = reason.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
        return sanitized.isEmpty() ? "UNKNOWN" : sanitized;
    }

    private static String normalizeOutcome(String outcome) {
        if (outcome == null || outcome.isBlank()) {
            return "unknown";
        }
        String sanitized = outcome.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        return sanitized.isEmpty() ? "unknown" : sanitized;
    }
}
