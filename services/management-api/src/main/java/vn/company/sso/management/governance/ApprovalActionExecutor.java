package vn.company.sso.management.governance;

import vn.company.sso.management.security.AdminPrincipal;

public interface ApprovalActionExecutor {

    ActionType supportedAction();

    void execute(ApprovalRequestEntity request, AdminPrincipal actor);

    default ApprovalStatus executeWithOutcome(ApprovalRequestEntity request, AdminPrincipal actor) {
        execute(request, actor);
        return ApprovalStatus.EXECUTED;
    }
}
