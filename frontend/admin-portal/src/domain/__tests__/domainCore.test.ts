import { describe, expect, it } from "vitest";
import {
  DARK_TOKENS,
  LIGHT_TOKENS,
  contrastRatio,
  verifyThemeContrastPairs
} from "../themeTokens";
import { partitionApprovals, summarizeApproval } from "../approvals";
import { computePermissionDiff, computeModuleProgress } from "../permissions";
import { buildNavigationGroups, parseHashRoute } from "../navigation";
import { collapseAuditEntries, formatVietnamDate, formatVietnamDateTime } from "../audit";
import { resolveSecuritySessions, resolveWebPushState, generateStrongTempPassword } from "../security";
import type {
  AdminMeResponse,
  ApprovalRequestResponse,
  AuditLogResponse,
  EmployeeGovernanceView,
  ProductCatalogResponse
} from "../../api/types";

describe("themeTokens (WCAG 2.2 AA Light & Dark contrast)", () => {
  it("satisfies >= 4.5:1 on every Light and Dark text/control token pair", () => {
    const lightReport = verifyThemeContrastPairs(LIGHT_TOKENS);
    const darkReport = verifyThemeContrastPairs(DARK_TOKENS);

    expect(lightReport.every((r) => r.pass)).toBe(true);
    expect(darkReport.every((r) => r.pass)).toBe(true);

    // Explicitly pin the P0-1 Dark Mode secondary button & sidebar nav ratios from the audit
    expect(contrastRatio(DARK_TOKENS.textControl, DARK_TOKENS.surfaceControl)).toBeGreaterThanOrEqual(7);
    expect(contrastRatio(DARK_TOKENS.navText, DARK_TOKENS.surfaceShell)).toBeGreaterThanOrEqual(7);
  });
});

describe("approvals domain", () => {
  const me: AdminMeResponse = {
    issuer: "https://sso.qtsgroup.vn/realms/platform",
    subject: "superadmin-sub",
    email: "superadmin",
    role: "GLOBAL_ADMIN",
    tenantId: null,
    authTime: "2026-12-29T08:00:00Z",
    global: true,
    persona: "GLOBAL_ADMIN"
  };

  const selfPending: ApprovalRequestResponse = {
    id: "req-1",
    operationId: "op-1",
    actionType: "USER_DELETE",
    tenantId: "t-1",
    targetId: "u-1",
    payloadJson: JSON.stringify({ fullName: "Nguyễn Minh An", employeeCode: "NV-024", email: "an@qts.vn" }),
    status: "PENDING",
    requesterIss: me.issuer,
    requesterSub: me.subject,
    approverIss: null,
    approverSub: null,
    decisionReason: null,
    expiresAt: "2026-12-30T08:00:00Z",
    version: 1,
    createdAt: "2026-12-29T08:00:00Z",
    updatedAt: "2026-12-29T08:00:00Z",
    targetDisplayName: "Nguyễn Minh An",
    targetEmployeeCode: "NV-024",
    targetEmail: "an@qts.vn",
    tenantDisplayName: "QTS Group",
    tenantSlug: "qts",
    requesterDisplayName: "superadmin",
    selfRequest: true,
    canApprove: false,
    canReject: false,
    canWithdraw: true
  };

  const peerPending: ApprovalRequestResponse = {
    ...selfPending,
    id: "req-2",
    operationId: "op-2",
    requesterSub: "other-admin-sub",
    requesterDisplayName: "Trần Bảo",
    selfRequest: false,
    canApprove: true,
    canReject: true,
    canWithdraw: false
  };

  it("partitions pending approvals strictly into needsMyApproval vs submittedByMe", () => {
    const withdrawnItem: ApprovalRequestResponse = { ...selfPending, id: "req-3", status: "WITHDRAWN" };
    const result = partitionApprovals([selfPending, peerPending, withdrawnItem], me);

    expect(result.needsMyApproval.map((r) => r.id)).toEqual(["req-2"]);
    expect(result.submittedByMe.map((r) => r.id)).toEqual(["req-1"]);
    expect(result.decided.map((r) => r.id)).toEqual(["req-3"]);
  });

  it("builds human-readable target summary without leaking raw UUIDs as primary title", () => {
    const summary = summarizeApproval(selfPending, "vi");
    expect(summary.targetHeadline).toContain("Nguyễn Minh An");
    expect(summary.targetHeadline).toContain("NV-024");
    expect(summary.unitLabel).toBe("QTS Group");
    expect(summary.executionStateNote).toContain("Chưa xóa");
  });
});

describe("permissions domain", () => {
  const catalogProduct: ProductCatalogResponse = {
    productCode: "qsystem",
    displayName: "QSystem ERP",
    description: "ERP",
    active: true,
    updatedAt: "2026-12-29T00:00:00Z",
    modules: [
      {
        code: "hr",
        name: "Nhân sự",
        core: true,
        features: [
          { code: "hr.read", name: "Xem hồ sơ" },
          { code: "hr.edit", name: "Sửa hồ sơ" }
        ]
      },
      {
        code: "finance",
        name: "Tài chính",
        core: false,
        features: [{ code: "finance.approve", name: "Duyệt chi" }]
      }
    ]
  };

  const employees: EmployeeGovernanceView[] = [
    {
      identityId: "emp-1",
      employeeCode: "NV-001",
      issuer: "https://sso.qtsgroup.vn/realms/qts",
      subject: "sub-emp-1",
      email: "a@qts.vn",
      fullName: "Bùi Đức Hòa",
      status: "ACTIVE",
      companyOwner: true,
      adminOfProducts: ["qsystem"],
      grants: [
        {
          productCode: "qsystem",
          appRole: "DIRECTOR",
          active: true,
          grantedModules: ["hr", "finance"],
          grantedFeatures: ["hr.read", "hr.edit", "finance.approve"],
          effectiveModules: ["hr", "finance"],
          effectiveFeatures: ["hr.read", "hr.edit", "finance.approve"],
          isAppAdmin: true,
          updatedAt: "2026-12-29T00:00:00Z"
        }
      ]
    },
    {
      identityId: "emp-2",
      employeeCode: "NV-002",
      issuer: "https://sso.qtsgroup.vn/realms/qts",
      subject: "sub-emp-2",
      email: "b@qts.vn",
      fullName: "Lê Minh",
      status: "ACTIVE",
      companyOwner: false,
      adminOfProducts: [],
      grants: [
        {
          productCode: "qsystem",
          appRole: "EMPLOYEE",
          active: true,
          grantedModules: ["hr"],
          grantedFeatures: ["hr.read"],
          effectiveModules: ["hr"],
          effectiveFeatures: ["hr.read"],
          isAppAdmin: false,
          updatedAt: "2026-12-29T00:00:00Z"
        }
      ]
    }
  ];

  it("computes added/removed diffs and affected active users accurately", () => {
    const diff = computePermissionDiff(
      { enabled: true, modules: ["hr", "finance"], features: ["hr.read", "hr.edit", "finance.approve"] },
      { enabled: true, modules: ["hr"], features: ["hr.read"] },
      "qsystem",
      employees
    );

    expect(diff.hasChanges).toBe(true);
    expect(diff.removedModules).toEqual(["finance"]);
    expect(diff.removedFeatures).toEqual(["finance.approve", "hr.edit"]);
    expect(diff.addedFeatures).toEqual([]);
    expect(diff.affectedUserCount).toBe(1);
    expect(diff.affectedUserNames).toEqual(["Bùi Đức Hòa"]);
  });

  it("computes indeterminate partial progress for module groups", () => {
    const progress = computeModuleProgress(catalogProduct.modules[0], ["hr.read"]);
    expect(progress.selectedCount).toBe(1);
    expect(progress.totalCount).toBe(2);
    expect(progress.state).toBe("partial");
  });
});

describe("navigation domain", () => {
  const globalAdmin: AdminMeResponse = {
    issuer: "https://sso.qtsgroup.vn/realms/platform",
    subject: "sa",
    email: "superadmin",
    role: "GLOBAL_ADMIN",
    tenantId: null,
    authTime: null,
    global: true,
    persona: "GLOBAL_ADMIN"
  };

  const companyOwner: AdminMeResponse = {
    issuer: "https://sso.qtsgroup.vn/realms/qts",
    subject: "owner-1",
    email: "owner@qts.vn",
    role: "TENANT_ADMIN",
    tenantId: "tenant-qts-id",
    authTime: null,
    global: false,
    persona: "COMPANY_OWNER",
    companyOwner: true,
    tenantSlug: "qts",
    tenantDisplayName: "QTS"
  };

  it("builds 3-group sidebar without standalone Governance and with separate Sync & Audit for Global Admin", () => {
    const groups = buildNavigationGroups(globalAdmin, "vi");
    const keys = groups.flatMap((g) => g.items.map((i) => i.key));
    expect(keys).toEqual([
      "dashboard",
      "approvals",
      "tenants",
      "users",
      "apps",
      "sync",
      "audit",
      "security"
    ]);
  });

  it("routes Company Owner to 'Đơn vị của tôi' and redirects legacy #/governance cleanly", () => {
    const groups = buildNavigationGroups(companyOwner, "vi");
    const keys = groups.flatMap((g) => g.items.map((i) => i.key));
    expect(keys).toContain("my-unit");
    expect(keys).not.toContain("sync");
    expect(keys).not.toContain("audit");

    const parsed = parseHashRoute("#/governance", companyOwner);
    expect(parsed.section).toBe("unit-detail");
    expect(parsed.tenantId).toBe("tenant-qts-id");
    expect(parsed.unitTab).toBe("packages");
  });

  it("parses #/tenants/:id/:tab for Global Admin", () => {
    const parsed = parseHashRoute("#/tenants/abc-123/branding", globalAdmin);
    expect(parsed).toEqual({ section: "unit-detail", tenantId: "abc-123", unitTab: "branding" });
  });
});

describe("audit domain", () => {
  const mkLog = (id: string, action: string, outcome: string, createdAt: string): AuditLogResponse => ({
    id,
    correlationId: `corr-${id}`,
    operationId: `op-${id}`,
    actorIss: "system:hrm-reconciler",
    actorSub: "hrm-scheduler",
    tenantId: "t-1",
    action,
    targetType: "HRM_SYNC",
    targetId: "qts",
    outcome,
    detailsJson: "{}",
    createdAt
  });

  it("collapses consecutive automated HRM sync successes while NEVER absorbing errors or manual actions", () => {
    const rows = collapseAuditEntries([
      mkLog("1", "HRM_RECONCILE_RUN", "SUCCESS", "2026-12-29T08:10:00Z"),
      mkLog("2", "HRM_RECONCILE_RUN", "SUCCESS", "2026-12-29T08:05:00Z"),
      mkLog("3", "HRM_RECONCILE_RUN", "FAILED", "2026-12-29T08:00:00Z"),
      mkLog("4", "USER_DELETE", "SUBMITTED", "2026-12-29T07:55:00Z"),
      mkLog("5", "HRM_RECONCILE_RUN", "SUCCESS", "2026-12-29T07:50:00Z")
    ]);

    expect(rows).toHaveLength(4);
    expect(rows[0].kind).toBe("collapsed-run");
    if (rows[0].kind === "collapsed-run") {
      expect(rows[0].count).toBe(2);
    }
    expect(rows[1].kind).toBe("entry");
    if (rows[1].kind === "entry") {
      expect(rows[1].entry.outcome).toBe("FAILED");
    }
    expect(rows[2].kind).toBe("entry");
    if (rows[2].kind === "entry") {
      expect(rows[2].entry.action).toBe("USER_DELETE");
    }
    expect(rows[3].kind).toBe("entry");
  });

  it("formats timestamps in Vietnam UTC+7 and dates in dd/mm/yyyy", () => {
    expect(formatVietnamDateTime("2026-12-29T01:30:00Z")).toBe("29/12/2026 08:30");
    expect(formatVietnamDate("2026-12-29T01:30:00Z")).toBe("29/12/2026");
  });
});

describe("security domain", () => {
  it("marks current session strictly by currentSessionId and NEVER guesses when sid is absent", () => {
    const sessions = [
      { id: "sid-1", ipAddress: "10.0.0.1", startedAt: null, lastAccessAt: null, clients: ["admin-portal"] },
      { id: "sid-2", ipAddress: "10.0.0.1", startedAt: null, lastAccessAt: null, clients: ["qsystem"] }
    ];

    const matched = resolveSecuritySessions(sessions, "sid-2");
    expect(matched.find((s) => s.id === "sid-2")?.isCurrent).toBe(true);
    expect(matched.find((s) => s.id === "sid-1")?.isCurrent).toBe(false);

    const unknown = resolveSecuritySessions(sessions, null);
    expect(unknown.every((s) => s.isCurrent === false)).toBe(true);
  });

  it("separates browser notification permission from device push subscription cleanly", () => {
    const grantedUnsubscribed = resolveWebPushState("granted", 0, true);
    expect(grantedUnsubscribed.permissionState).toBe("granted");
    expect(grantedUnsubscribed.subscriptionState).toBe("unsubscribed");
    expect(grantedUnsubscribed.canRegisterDevice).toBe(true);
    expect(grantedUnsubscribed.canSendTest).toBe(false);

    const blocked = resolveWebPushState("denied", 0, true);
    expect(blocked.permissionState).toBe("denied");
    expect(blocked.canRegisterDevice).toBe(false);
  });

  it("generateStrongTempPassword satisfies Keycloak enterprise complexity rules (>=12, upper, lower, digit, symbol)", () => {
    for (let i = 0; i < 10; i++) {
      const pwd = generateStrongTempPassword();
      expect(pwd.length).toBeGreaterThanOrEqual(12);
      expect(/[A-Z]/.test(pwd)).toBe(true);
      expect(/[a-z]/.test(pwd)).toBe(true);
      expect(/[0-9]/.test(pwd)).toBe(true);
      expect(/[^A-Za-z0-9]/.test(pwd)).toBe(true);
    }
  });
});
