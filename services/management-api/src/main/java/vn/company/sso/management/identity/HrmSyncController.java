package vn.company.sso.management.identity;

import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.NotFoundException;
import vn.company.sso.management.security.HrmHmacFilter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/hrm")
public class HrmSyncController {

    private final HrmSyncService hrmSyncService;
    private final HrmBulkThrottleGuard hrmBulkThrottleGuard;

    public HrmSyncController(HrmSyncService hrmSyncService, HrmBulkThrottleGuard hrmBulkThrottleGuard) {
        this.hrmSyncService = hrmSyncService;
        this.hrmBulkThrottleGuard = hrmBulkThrottleGuard;
    }

    @PostMapping("/identity-events")
    public ResponseEntity<?> ingestIdentityEvent(
            @Valid @RequestBody HrmIdentityEventRequest request,
            @RequestHeader(value = HrmHmacFilter.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey
    ) {
        String tenantSlug = request.tenantSlug().trim();
        HrmBulkThrottleGuard.ThrottleDecision decision = hrmBulkThrottleGuard.tryAcquire(tenantSlug, 1);
        if (!decision.allowed()) {
            return throttledResponse(tenantSlug, decision.retryAfterSeconds());
        }
        HrmSyncResult result = hrmSyncService.processEvent(request, idempotencyKey);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/identity-events/batch")
    public ResponseEntity<?> ingestIdentityEventBatch(
            @RequestBody List<HrmIdentityEventRequest> requests,
            @RequestHeader(value = HrmHmacFilter.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey
    ) {
        if (requests == null || requests.isEmpty()) {
            throw new IllegalArgumentException("Batch must contain at least 1 event");
        }
        int maxBatchSize = hrmBulkThrottleGuard.getMaxBatchSize();
        if (requests.size() > maxBatchSize) {
            throw new IllegalArgumentException(
                    "Batch size " + requests.size() + " exceeds maximum allowed " + maxBatchSize
            );
        }

        String tenantSlug = null;
        for (int i = 0; i < requests.size(); i++) {
            HrmIdentityEventRequest item = requests.get(i);
            if (item == null) {
                throw new IllegalArgumentException("Batch item at index " + i + " must not be null");
            }
            if (!StringUtils.hasText(item.tenantSlug())) {
                throw new IllegalArgumentException("Batch item at index " + i + " is missing tenantSlug");
            }
            if (!StringUtils.hasText(item.employeeCode())) {
                throw new IllegalArgumentException("Batch item at index " + i + " is missing employeeCode");
            }
            if (item.eventType() == null) {
                throw new IllegalArgumentException("Batch item at index " + i + " is missing eventType");
            }
            if (item.sourceVersion() < 0) {
                throw new IllegalArgumentException("Batch item at index " + i + " has negative sourceVersion");
            }
            String itemTenant = item.tenantSlug().trim();
            if (tenantSlug == null) {
                tenantSlug = itemTenant;
            } else if (!tenantSlug.equals(itemTenant)) {
                throw new IllegalArgumentException(
                        "Mixed-tenant batch is not allowed: found '" + tenantSlug + "' and '" + itemTenant + "'"
                );
            }
        }

        HrmBulkThrottleGuard.ThrottleDecision decision =
                hrmBulkThrottleGuard.tryAcquire(tenantSlug, requests.size());
        if (!decision.allowed()) {
            return throttledResponse(tenantSlug, decision.retryAfterSeconds());
        }

        List<HrmBatchItemResult> results = new ArrayList<>(requests.size());
        int processed = 0;
        int ignoredStale = 0;
        int failed = 0;
        for (int i = 0; i < requests.size(); i++) {
            HrmIdentityEventRequest item = requests.get(i);
            String itemIdempotencyKey = deriveBatchItemIdempotencyKey(idempotencyKey, i);
            try {
                HrmSyncResult result = hrmSyncService.processEvent(item, itemIdempotencyKey);
                if (HrmSyncResult.OUTCOME_IGNORED_STALE.equals(result.outcome())) {
                    ignoredStale++;
                } else {
                    processed++;
                }
                results.add(HrmBatchItemResult.success(i, result));
            } catch (IllegalArgumentException | ConflictException | NotFoundException ex) {
                failed++;
                String safeMessage = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                results.add(HrmBatchItemResult.failure(i, item.employeeCode(), safeMessage));
            }
        }

        return ResponseEntity.ok(new HrmBatchResponse(
                tenantSlug,
                requests.size(),
                processed,
                ignoredStale,
                failed,
                results
        ));
    }

    static String deriveBatchItemIdempotencyKey(String baseKey, int index) {
        if (!StringUtils.hasText(baseKey)) {
            return null;
        }
        String trimmed = baseKey.trim();
        String suffix = ":" + index;
        int maxPrefixLength = HrmHmacFilter.MAX_IDEMPOTENCY_KEY_LENGTH - suffix.length();
        String prefix = trimmed.length() > maxPrefixLength
                ? trimmed.substring(0, maxPrefixLength)
                : trimmed;
        return prefix + suffix;
    }

    private ResponseEntity<Map<String, Object>> throttledResponse(String tenantSlug, long retryAfterSeconds) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds))
                .body(Map.of(
                        "error", "TOO_MANY_REQUESTS",
                        "message", "HRM sync rate limit exceeded for tenant " + tenantSlug,
                        "retryAfterSeconds", retryAfterSeconds
                ));
    }

    public record HrmBatchResponse(
            String tenantSlug,
            int total,
            int processed,
            int ignoredStale,
            int failed,
            List<HrmBatchItemResult> results
    ) {
    }

    public record HrmBatchItemResult(
            int index,
            String status,
            String employeeCode,
            HrmSyncResult result,
            String error
    ) {
        static HrmBatchItemResult success(int index, HrmSyncResult result) {
            return new HrmBatchItemResult(index, result.outcome(), result.employeeCode(), result, null);
        }

        static HrmBatchItemResult failure(int index, String employeeCode, String error) {
            return new HrmBatchItemResult(index, "FAILED", employeeCode, null, error);
        }
    }
}
