import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "../api/client";
import type {
  AdminMeResponse,
  ApprovalRequestResponse,
  DashboardSummaryResponse,
  EmployeeGovernanceView,
  ProductCatalogResponse,
  TrustStatusResponse
} from "../api/types";
import { ApprovalsPage } from "../pages/ApprovalsPage";
import { DashboardPage } from "../pages/DashboardPage";
import { TrustStatusPage } from "../pages/TrustStatusPage";
import { PermissionInspectorSheet } from "../features/permissions/PermissionInspectorSheet";

vi.mock("../api/client", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/client")>();
  return {
    ...actual,
    apiClient: {
      ...actual.apiClient,
      listApprovals: vi.fn(),
      approveRequest: vi.fn(),
      rejectRequest: vi.fn(),
      withdrawRequest: vi.fn(),
      getDashboardSummary: vi.fn(),
      getPublicTrustStatus: vi.fn()
    }
  };
});

const mockedClient = vi.mocked(apiClient);

const currentAdmin: AdminMeResponse = {
  issuer: "https://sso.qtsgroup.vn/realms/platform",
  subject: "superadmin-sub",
  email: "superadmin",
  role: "GLOBAL_ADMIN",
  tenantId: null,
  authTime: "2026-12-29T08:00:00Z",
  global: true,
  persona: "GLOBAL_ADMIN"
};

const baseApproval: ApprovalRequestResponse = {
  id: "apr-1",
  operationId: "op-del-001",
  actionType: "USER_DELETE",
  tenantId: "t-qts",
  targetId: "emp-24",
  payloadJson: JSON.stringify({ fullName: "Nguyễn Minh An", employeeCode: "NV-024", email: "an@qts.vn" }),
  status: "PENDING",
  requesterIss: currentAdmin.issuer,
  requesterSub: currentAdmin.subject,
  approverIss: null,
  approverSub: null,
  decisionReason: null,
  expiresAt: "2026-12-30T08:00:00Z",
  version: 2,
  createdAt: "2026-12-29T08:00:00Z",
  updatedAt: "2026-12-29T08:00:00Z",
  targetDisplayName: "Nguyễn Minh An",
  targetEmployeeCode: "NV-024",
  targetEmail: "an@qts.vn",
  tenantSlug: "qts",
  tenantDisplayName: "QTS Group",
  requesterDisplayName: "superadmin",
  approverDisplayName: null,
  actionImpactSummary: "Xóa tài khoản đăng nhập SSO của Nguyễn Minh An (QTS Group)",
  selfRequest: true,
  canApprove: false,
  canReject: false,
  canWithdraw: true
};

describe("Wave 1 P0 UI — ApprovalsPage, PermissionInspectorSheet, DashboardPage, TrustStatusPage", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("ApprovalsPage shows read-only tracking + Withdraw (never Approve/Reject) for requester", async () => {
    mockedClient.listApprovals.mockResolvedValue([baseApproval]);
    mockedClient.withdrawRequest.mockResolvedValue({ ...baseApproval, status: "WITHDRAWN", canWithdraw: false });

    render(<ApprovalsPage locale="vi" currentUser={currentAdmin} />);

    // Default tab when needsMyApproval is 0 and submittedByMe > 0 switches or shows submitted tab cleanly
    await waitFor(() => {
      expect(screen.getByRole("heading", { name: /Nguyễn Minh An/ })).toBeInTheDocument();
    });
    expect(screen.getByText(/Chờ quản trị viên khác duyệt/)).toBeInTheDocument();
    expect(screen.getByText(/Chưa xóa tài khoản/)).toBeInTheDocument();
    expect(screen.queryByTestId("approve-btn-op-del-001")).not.toBeInTheDocument();
    expect(screen.queryByTestId("reject-btn-op-del-001")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: /Rút yêu cầu/i }));
    await waitFor(() => {
      expect(mockedClient.withdrawRequest).toHaveBeenCalledWith("apr-1", {
        expectedVersion: 2,
        reason: undefined
      });
    });
  });

  it("ApprovalsPage requires non-blank reason on Reject and confirms impact before Approve", async () => {
    const peerReq: ApprovalRequestResponse = {
      ...baseApproval,
      id: "apr-2",
      operationId: "op-del-002",
      requesterSub: "other-sub",
      requesterDisplayName: "Trần Bảo",
      selfRequest: false,
      canApprove: true,
      canReject: true,
      canWithdraw: false
    };
    mockedClient.listApprovals.mockResolvedValue([peerReq]);
    mockedClient.approveRequest.mockResolvedValue({ ...peerReq, status: "EXECUTED" });

    render(<ApprovalsPage locale="vi" currentUser={currentAdmin} />);

    await waitFor(() => {
      expect(screen.getByText(/Đến lượt bạn xem xét/)).toBeInTheDocument();
    });

    // Reject without reason must be blocked client-side
    fireEvent.click(screen.getByTestId("reject-btn-op-del-002"));
    expect(mockedClient.rejectRequest).not.toHaveBeenCalled();
    expect(screen.getByText(/Vui lòng nhập lý do từ chối/i)).toBeInTheDocument();

    // Approve opens impact confirmation dialog first
    fireEvent.click(screen.getByTestId("approve-btn-op-del-002"));
    expect(mockedClient.approveRequest).not.toHaveBeenCalled();
    const confirmBtn = screen.getByRole("button", { name: /Phê duyệt yêu cầu xóa/i });
    fireEvent.click(confirmBtn);

    await waitFor(() => {
      expect(mockedClient.approveRequest).toHaveBeenCalledWith("apr-2", {
        expectedVersion: 2,
        reason: undefined
      });
    });
  });

  it("PermissionInspectorSheet clearly separates Unit vs Personal scope, shows affected users, and guards dirty close", async () => {
    const product: ProductCatalogResponse = {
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
        }
      ]
    };
    const employees: EmployeeGovernanceView[] = [
      {
        identityId: "emp-1",
        employeeCode: "NV-001",
        issuer: "https://sso.qtsgroup.vn/realms/qts",
        subject: "sub-emp-1",
        email: "hoa@qts.vn",
        fullName: "Bùi Đức Hòa",
        status: "ACTIVE",
        companyOwner: true,
        adminOfProducts: ["qsystem"],
        grants: [
          {
            productCode: "qsystem",
            appRole: "DIRECTOR",
            active: true,
            grantedModules: ["hr"],
            grantedFeatures: ["hr.read", "hr.edit"],
            effectiveModules: ["hr"],
            effectiveFeatures: ["hr.read", "hr.edit"],
            isAppAdmin: true,
            updatedAt: "2026-12-29T00:00:00Z"
          }
        ]
      }
    ];
    const onClose = vi.fn();
    const onSave = vi.fn().mockResolvedValue(undefined);

    render(
      <PermissionInspectorSheet
        open
        scope="UNIT"
        locale="vi"
        unitName="QTS Group"
        product={product}
        baseline={{ enabled: true, modules: ["hr"], features: ["hr.read", "hr.edit"] }}
        activeEmployees={employees}
        onClose={onClose}
        onSave={onSave}
      />
    );

    expect(screen.getByText(/QUYỀN TOÀN ĐƠN VỊ/i)).toBeInTheDocument();
    expect(screen.getByText(/2\/2 đã chọn/)).toBeInTheDocument();

    // Uncheck "Sửa hồ sơ" -> shows affected user count in sticky review footer
    const editCheckbox = screen.getByLabelText(/Sửa hồ sơ/i);
    fireEvent.click(editCheckbox);
    expect(screen.getByText(/Bỏ 1 chức năng/i)).toBeInTheDocument();
    expect(screen.getByText(/1 người bị ảnh hưởng/i)).toBeInTheDocument();

    // Pressing Escape when dirty must trigger dirty-close confirmation instead of closing immediately
    fireEvent.keyDown(window, { key: "Escape" });
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByText(/thay đổi chưa lưu/i)).toBeInTheDocument();
  });

  it("DashboardPage prioritizes 'Công việc của bạn' splitting needsMyApproval vs submittedByMe", async () => {
    const summary: DashboardSummaryResponse = {
      totalTenants: 1,
      activeTenants: 1,
      totalApps: 2,
      activeApps: 2,
      pendingApprovals: 1,
      pendingApprovalsForMe: 0,
      pendingApprovalsSubmittedByMe: 1,
      pendingOutboxEvents: 0,
      failedOutboxEvents: 0,
      pendingDeliveries: 0,
      dlqDeliveries: 0,
      securityHealthScore: 100,
      mfaEnforcedTenants: 1,
      brandedTenants: 0,
      checkedAt: "2026-12-29T08:30:00Z"
    };
    mockedClient.getDashboardSummary.mockResolvedValue(summary);

    render(<DashboardPage locale="vi" />);

    await waitFor(() => {
      expect(screen.getByText(/Công việc của bạn/i)).toBeInTheDocument();
    });
    expect(screen.getAllByText(/Cần tôi duyệt/i).length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByText(/Tôi đã gửi/i).length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText(/Cập nhật lúc/i)).toBeInTheDocument();
  });

  it("TrustStatusPage renders operational verdict hero, Vietnamese controls, and OpenID Connect Back-Channel Logout 1.0 (never RFC 8962)", async () => {
    const trust: TrustStatusResponse = {
      overallStatus: "OPERATIONAL",
      checkedAt: "2026-12-29T08:30:00Z",
      uptimeTarget: "99.9%",
      platformVersion: "QTS Identity Enterprise v2.4",
      activeTenants: 1,
      activeApps: 2,
      services: [
        {
          code: "keycloak",
          name: "Hệ thống đăng nhập OIDC",
          status: "OPERATIONAL",
          latencyMs: 12,
          detail: "Hỗ trợ đăng nhập PKCE, Passkey và mã xác thực 2 lớp",
          impactGroup: "SIGN_IN"
        }
      ],
      controls: [
        {
          code: "BCL",
          title: "OpenID Connect Back-Channel Logout 1.0",
          status: "ACTIVE",
          description: "Thu hồi phiên đăng nhập đồng loạt trên các ứng dụng đã kết nối ngay khi người dùng đăng xuất.",
          specUrl: "https://openid.net/specs/openid-connect-backchannel-1_0.html"
        }
      ]
    };
    mockedClient.getPublicTrustStatus.mockResolvedValue(trust);

    render(
      <TrustStatusPage
        locale="vi"
        theme="light"
        onToggleTheme={() => {}}
        onToggleLocale={() => {}}
        onBackToPortal={() => {}}
      />
    );

    await waitFor(() => {
      expect(screen.getByText(/Đăng nhập hoạt động bình thường/i)).toBeInTheDocument();
    });
    expect(screen.getByText(/OpenID Connect Back-Channel Logout 1\.0/)).toBeInTheDocument();
    expect(screen.queryByText(/8962/)).not.toBeInTheDocument();
    expect(screen.getByText(/Chi tiết kỹ thuật/i)).toBeInTheDocument();
  });
});
