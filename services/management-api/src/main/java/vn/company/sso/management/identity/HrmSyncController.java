package vn.company.sso.management.identity;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.security.HrmHmacFilter;

@RestController
@RequestMapping("/api/v1/hrm")
public class HrmSyncController {

    private final HrmSyncService hrmSyncService;

    public HrmSyncController(HrmSyncService hrmSyncService) {
        this.hrmSyncService = hrmSyncService;
    }

    @PostMapping("/identity-events")
    public ResponseEntity<HrmSyncResult> ingestIdentityEvent(
            @Valid @RequestBody HrmIdentityEventRequest request,
            @RequestHeader(value = HrmHmacFilter.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey
    ) {
        HrmSyncResult result = hrmSyncService.processEvent(request, idempotencyKey);
        return ResponseEntity.ok(result);
    }
}
