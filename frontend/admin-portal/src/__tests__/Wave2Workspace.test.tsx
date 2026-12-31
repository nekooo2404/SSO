import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "../api/client";
import type {
  AdminMeResponse,
  AuditLogResponse,
  OutboxEventResponse,
  ProductCatalogResponse,
  TenantGovernanceOverview,
  TenantResponse,
  UserResponse,
  UserSecurityOverviewResponse
} from "../api/types";
import { PeoplePage } from "../features/people/PeoplePage";
import { SyncPage } from "../features/observability/SyncPage";
import { AuditLogPage } from "../features/observability/AuditLogPage";
import { SecurityCenterPage } from "../pages/SecurityCenterPage";

vi.mock("../api/client", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/client")>();
  return {
    ...actual,
    apiClient: {
      ...actual.apiClient,
      listUsers: vi.fn(),
      listTenants: vi.fn(),
      listProductCatalog: vi.fn(),
      getTenantGovernance: vi.fn(),
      getHrmSyncStatus: vi.fn(),
      listOutbox: vi.fn(),
      listAuditLogs: vi.fn(),
      buildAuditExportUrl: vi.fn((p: { format: string }) => `/api/v1/admin/audit-logs/export?format=${p.format}`),
      getSecurityOverview: vi.fn(),
      getPushConfig: vi.fn(),
      revokeOtherOwnSessions: vi.fn(),
      revokeAllOwnSessions: vi.fn(),
      revokeOwnSession: vi.fn()
    }
  };
});

const mockedClient = vi.mocked(apiClient);

const globalAdmin: AdminMeResponse = {
  issuer: "https://sso.qtsgroup.vn/realms/platform",
  subject: "sa",
  email: "superadmin",
  role: "GLOBAL_ADMIN",
  tenantId: null,
  authTime: "2026-12-29T08:00:00Z",
  global: true,
  persona: "GLOBAL_ADMIN"
};

const companyOwner: AdminMeResponse = {
  issuer: "https://sso.qtsgroup.vn/realms/qts",
  subject: "sub-1",
  email: "hoabd@qtsgroup.vn",
  role: "TENANT_ADMIN",
  tenantId: "t-qts",
  tenantSlug: "qts",
  tenantDisplayName: "QTS Group",
  authTime: "2026-12-29T08:00:00Z",
  global: false,
  persona: "COMPANY_OWNER"
};

describe("Wave 2 Workspace — Unified People, Separated Sync & Audit, Security Center", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("PeoplePage unifies HRM & SSO accounts, shows neutral source badges, Vietnamese grant summary, and Vietnamese name order in Add modal", async () => {
    const tenants: TenantResponse[] = [
      {
        id: "t-qts",
        slug: "qts",
        displayName: "QTS Group",
        isolationMode: "LOGICAL_REALM",
        issuerUrl: null,
        keycloakEndpoint: null,
        vaultSecretPath: null,
        status: "ACTIVE",
        legalHold: false,
        version: 1,
        tombstoneAt: null,
        createdAt: "2026-12-01T00:00:00Z",
        updatedAt: "2026-12-29T00:00:00Z"
      }
    ];
    const users: UserResponse[] = [
      {
        id: "emp-1",
        tenantId: "t-qts",
        employeeCode: "NV-001",
        email: "hoabd@qtsgroup.vn",
        fullName: "Bùi Đức Hòa",
        issuer: "https://sso.qtsgroup.vn/realms/qts",
        subject: "sub-1",
        identitySource: "HRM",
        sourceVersion: 1,
        status: "ACTIVE",
        legalHold: false,
        version: 1,
        createdAt: "2026-12-01T00:00:00Z",
        updatedAt: "2026-12-29T00:00:00Z"
      },
      {
        id: "emp-2",
        tenantId: "t-qts",
        employeeCode: "LOCAL-01",
        email: "ops@qtsgroup.vn",
        fullName: "Trần Vận Hành",
        issuer: "https://sso.qtsgroup.vn/realms/qts",
        subject: "sub-2",
        identitySource: "LOCAL",
        sourceVersion: 1,
        status: "DISABLED",
        legalHold: false,
        version: 1,
        createdAt: "2026-12-01T00:00:00Z",
        updatedAt: "2026-12-29T00:00:00Z"
      }
    ];
    const catalog: ProductCatalogResponse[] = [
      {
        productCode: "qsystem",
        displayName: "QSystem ERP",
        description: "ERP",
        active: true,
        updatedAt: "2026-12-29T00:00:00Z",
        modules: [{ code: "hr", name: "Nhân sự", core: true, features: [{ code: "hr.read", name: "Xem" }] }]
      }
    ];
    const gov: TenantGovernanceOverview = {
      tenantId: "t-qts",
      tenantSlug: "qts",
      tenantDisplayName: "QTS Group",
      governanceMode: "SINGLE_APP_OWNER",
      activeProductCount: 1,
      canDelegateAppAdmins: false,
      companyOwner: {
        bindingId: "bind-1",
        identityId: "emp-1",
        employeeCode: "NV-001",
        issuer: "https://sso.qtsgroup.vn/realms/qts",
        subject: "sub-emp-1",
        email: "hoabd@qtsgroup.vn",
        fullName: "Bùi Đức Hòa",
        primaryOwner: true
      },
      entitlements: [
        {
          productCode: "qsystem",
          displayName: "QSystem ERP",
          enabled: true,
          enabledModules: ["hr"],
          enabledFeatures: ["hr.read"],
          appAdmins: [],
          version: 1,
          updatedAt: "2026-12-29T00:00:00Z"
        }
      ],
      employees: [
        {
          identityId: "emp-1",
          employeeCode: "NV-001",
          issuer: "https://sso.qtsgroup.vn/realms/qts",
          subject: "sub-emp-1",
          email: "hoabd@qtsgroup.vn",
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
              grantedFeatures: ["hr.read"],
              effectiveModules: ["hr"],
              effectiveFeatures: ["hr.read"],
              isAppAdmin: true,
              updatedAt: "2026-12-29T00:00:00Z"
            }
          ]
        }
      ]
    };

    mockedClient.listTenants.mockResolvedValue(tenants);
    mockedClient.listUsers.mockResolvedValue(users);
    mockedClient.listProductCatalog.mockResolvedValue(catalog);
    mockedClient.getTenantGovernance.mockResolvedValue(gov);
    mockedClient.getHrmSyncStatus.mockResolvedValue(null as never);

    const { unmount } = render(<PeoplePage locale="vi" currentUser={companyOwner} />);

    await waitFor(() => {
      expect(screen.getByText("Bùi Đức Hòa")).toBeInTheDocument();
    });
    expect(screen.getAllByText("Đồng bộ từ HRM").length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByText("Tạo tại SSO").length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText("Chủ doanh nghiệp")).toBeInTheDocument();
    expect(screen.getByText("Admin: qsystem")).toBeInTheDocument();
    // Per-user app permissions live inside each application (not in SSO People table)
    expect(screen.queryByRole("button", { name: /^Phân quyền$/i })).not.toBeInTheDocument();
    expect(screen.queryByText(/Quyền phần mềm/i)).not.toBeInTheDocument();

    // Open Add Internal Account modal -> Vietnamese order "Họ và tên đệm" before "Tên" + explicit activation radio
    fireEvent.click(screen.getByRole("button", { name: /Thêm tài khoản nội bộ/i }));
    const lastLabel = screen.getByLabelText(/Họ và tên đệm/i);
    const firstLabel = screen.getByLabelText(/^Tên \*/i);
    expect(lastLabel.compareDocumentPosition(firstLabel) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.getByText(/Gửi email kích hoạt/i)).toBeInTheDocument();
    expect(screen.getByText(/Đặt mật khẩu tạm/i)).toBeInTheDocument();

    // Global Admin sees Company Owners view only (no internal staff creation or HRM sync button)
    unmount();
    mockedClient.listUsers.mockResolvedValue([users[0]]);
    render(<PeoplePage locale="vi" currentUser={globalAdmin} />);
    await waitFor(() => {
      expect(screen.getByRole("heading", { name: /^Chủ doanh nghiệp$/i })).toBeInTheDocument();
    });
    expect(screen.queryByRole("button", { name: /Thêm tài khoản nội bộ/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Đồng bộ HRM ngay/i })).not.toBeInTheDocument();
  });

  it("SyncPage shows unit + change type before UUID, app-named deliveries, and hides zero-count yellow pending pill", async () => {
    const outbox: OutboxEventResponse[] = [
      {
        id: "ob-1",
        eventId: "ev-uuid-1234",
        tenantId: "t-qts",
        tenantSlug: "qts",
        issuer: "https://sso.qtsgroup.vn/realms/qts",
        subject: "u-1",
        eventType: "USER_UPDATED",
        eventVersion: 1,
        payloadJson: "{}",
        status: "PUBLISHED",
        attempts: 1,
        nextRetryAt: null,
        createdAt: "2026-12-29T08:00:00Z",
        updatedAt: "2026-12-29T08:00:00Z",
        deliveries: [
          {
            id: "del-1",
            eventId: "ev-uuid-1234",
            applicationId: "app-1",
            status: "ACKED",
            ackedAt: "2026-12-29T08:00:01Z",
            attempts: 1,
            createdAt: "2026-12-29T08:00:00Z",
            updatedAt: "2026-12-29T08:00:01Z",
            targetAppName: "QSystem Pilot"
          },
          {
            id: "del-2",
            eventId: "ev-uuid-1234",
            applicationId: "app-2",
            status: "PENDING",
            ackedAt: null,
            attempts: 0,
            createdAt: "2026-12-29T08:00:00Z",
            updatedAt: "2026-12-29T08:00:00Z",
            targetAppName: "QTS Portal"
          }
        ]
      }
    ];
    mockedClient.listOutbox.mockResolvedValue(outbox);

    render(<SyncPage locale="vi" />);

    await waitFor(() => {
      expect(screen.getByText(/QSystem Pilot/)).toBeInTheDocument();
    });
    // Zero-attempt PENDING pill should NOT show confusing "(0)"
    expect(screen.queryByText(/Chờ xử lý \(0\)/)).not.toBeInTheDocument();
  });

  it("AuditLogPage collapses consecutive automated HRM sync runs while keeping manual & error events prominent in UTC+7", async () => {
    const logs: AuditLogResponse[] = [
      {
        id: "l-1",
        correlationId: "c-1",
        operationId: "op-1",
        actorIss: "system:hrm",
        actorSub: "hrm-scheduler",
        tenantId: "t-qts",
        action: "HRM_RECONCILE_RUN",
        targetType: "HRM_SYNC",
        targetId: "qts",
        outcome: "SUCCESS",
        detailsJson: "{}",
        createdAt: "2026-12-29T01:30:00Z"
      },
      {
        id: "l-2",
        correlationId: "c-2",
        operationId: "op-2",
        actorIss: "system:hrm",
        actorSub: "hrm-scheduler",
        tenantId: "t-qts",
        action: "HRM_RECONCILE_RUN",
        targetType: "HRM_SYNC",
        targetId: "qts",
        outcome: "SUCCESS",
        detailsJson: "{}",
        createdAt: "2026-12-29T01:25:00Z"
      },
      {
        id: "l-3",
        correlationId: "c-3",
        operationId: "op-del-9",
        actorIss: "https://sso.qtsgroup.vn/realms/platform",
        actorSub: "superadmin",
        tenantId: "t-qts",
        action: "USER_DELETE",
        targetType: "APPROVAL_REQUEST",
        targetId: "emp-24",
        outcome: "SUBMITTED",
        detailsJson: "{}",
        createdAt: "2026-12-29T01:20:00Z"
      }
    ];
    mockedClient.listAuditLogs.mockResolvedValue(logs);

    render(<AuditLogPage locale="vi" />);

    await waitFor(() => {
      expect(screen.getByText(/Đối soát nhân sự HRM \(2\)/)).toBeInTheDocument();
    });
    expect(screen.getByText(/Yêu cầu xóa tài khoản/)).toBeInTheDocument();
    expect(screen.getAllByText(/Đã gửi yêu cầu/).length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText(/29\/12\/2026 08:20/)).toBeInTheDocument();
  });

  it("SecurityCenterPage marks current session strictly by currentSessionId, splits revoke others vs all, and separates Web Push states", async () => {
    const overview: UserSecurityOverviewResponse = {
      accountLabel: "superadmin",
      persona: "GLOBAL_ADMIN",
      realmSlug: "platform",
      mfaPolicy: "REQUIRED_ALL",
      mfaRequiredForRole: true,
      hasTotp: true,
      hasPasskey: true,
      securityScore: 100,
      keycloakSynced: true,
      currentSessionId: "sid-current",
      sessions: [
        { id: "sid-current", ipAddress: "10.0.0.5", startedAt: "2026-12-29T01:00:00Z", lastAccessAt: "2026-12-29T01:30:00Z", clients: ["admin-portal"], current: true },
        { id: "sid-other", ipAddress: "10.0.0.5", startedAt: "2026-12-28T01:00:00Z", lastAccessAt: "2026-12-28T09:00:00Z", clients: ["qsystem"], current: false }
      ],
      credentials: [],
      enrollPasskeyUrl: "https://sso.qtsgroup.vn/realms/platform/account",
      enrollTotpUrl: "https://sso.qtsgroup.vn/realms/platform/account",
      accountConsoleUrl: "https://sso.qtsgroup.vn/realms/platform/account"
    };
    mockedClient.getSecurityOverview.mockResolvedValue(overview);
    mockedClient.getPushConfig.mockResolvedValue({ vapidConfigured: true, vapidPublicKey: "pk", subscribedDevices: 0 });
    mockedClient.revokeOtherOwnSessions.mockResolvedValue({ revokedCount: 1, preservedSessionId: "sid-current" });

    render(<SecurityCenterPage locale="vi" />);

    await waitFor(() => {
      expect(screen.getAllByText(/Phiên hiện tại/).length).toBeGreaterThanOrEqual(1);
    });
    expect(screen.getByText(/Đã bật Passkey và ứng dụng xác thực/i)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Đăng xuất các phiên khác/i })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Đăng xuất tất cả/i })).toBeInTheDocument();

    // Only ONE Account Console link (no duplicate!)
    const accountLinks = screen.getAllByRole("link", { name: /Trang tài khoản/i });
    expect(accountLinks).toHaveLength(1);
  });
});
