package vn.company.sso.management.governance;

import vn.company.sso.management.security.AdminPrincipal;

public interface ApprovalActionExecutor {

    ActionType supportedAction();

    void execute(ApprovalRequestEntity request, AdminPrincipal actor);
}
