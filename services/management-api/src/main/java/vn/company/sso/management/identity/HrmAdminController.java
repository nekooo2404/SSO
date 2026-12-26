package vn.company.sso.management.identity;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;

@RestController
@RequestMapping("/api/v1/admin/hrm")
public class HrmAdminController {

    private final QSystemHrmReconciliationService reconciliationService;
    private final AdminPrincipalResolver adminPrincipalResolver;

    public HrmAdminController(
            QSystemHrmReconciliationService reconciliationService,
            AdminPrincipalResolver adminPrincipalResolver
    ) {
        this.reconciliationService = reconciliationService;
        this.adminPrincipalResolver = adminPrincipalResolver;
    }

    @GetMapping("/status")
    public QSystemHrmReconciliationService.HrmSyncStatusSnapshot getStatus(Authentication authentication) {
        adminPrincipalResolver.resolve(authentication);
        return reconciliationService.getStatus();
    }

    @PostMapping("/sync")
    public QSystemHrmReconciliationService.HrmSyncStatusSnapshot triggerSync(Authentication authentication) {
        AdminPrincipal principal = adminPrincipalResolver.resolve(authentication);
        return reconciliationService.triggerManualReconcile(principal);
    }
}
