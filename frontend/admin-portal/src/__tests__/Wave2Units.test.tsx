import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "../api/client";
import type {
  AdminMeResponse,
  ProductCatalogResponse,
  SiloDeploymentView,
  TenantGovernanceOverview,
  TenantHrmConfigView,
  TenantResponse
} from "../api/types";
import { UnitsListPage } from "../features/units/UnitsListPage";
import { UnitDetailPage } from "../features/units/UnitDetailPage";

vi.mock("../api/client", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/client")>();
  return {
    ...actual,
    apiClient: {
      ...actual.apiClient,
      listTenants: vi.fn(),
      listProductCatalog: vi.fn(),
      getTenantGovernance: vi.fn(),
      listHrmConfigs: vi.fn(),
      listSilos: vi.fn(),
      updateTenantBranding: vi.fn(),
      updateTenantMfaPolicy: vi.fn(),
      updateCommercialProfile: vi.fn(),
      upsertTenantHrmConfig: vi.fn(),
      rotateTenantHrmSecret: vi.fn(),
      bootstrapSilo: vi.fn(),
      rotateSiloSecret: vi.fn(),
      pushSiloEntitlements: vi.fn(),
      probeSilo: vi.fn(),
      provisionCompanyOwner: vi.fn()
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
  subject: "owner-1",
  email: "hoabd@qtsgroup.vn",
  role: "TENANT_ADMIN",
  tenantId: "t-qts",
  authTime: "2026-12-29T08:00:00Z",
  global: false,
  persona: "COMPANY_OWNER",
  companyOwner: true,
  tenantSlug: "qts",
  tenantDisplayName: "QTS Group"
};

const tenantQts: TenantResponse = {
  id: "t-qts",
  slug: "qts",
  displayName: "QTS Group",
  isolationMode: "LOGICAL_REALM",
  issuerUrl: "https://sso.qtsgroup.vn/realms/qts",
  keycloakEndpoint: "https://sso.qtsgroup.vn",
  vaultSecretPath: "sso/tenants/qts",
  status: "ACTIVE",
  legalHold: false,
  version: 2,
  tombstoneAt: null,
  createdAt: "2026-12-01T00:00:00Z",
  updatedAt: "2026-12-29T00:00:00Z",
  logoUrl: null,
  primaryColor: "#1d4ed8",
  mfaPolicy: "RISK_BASED"
};

const catalog: ProductCatalogResponse[] = [
  {
    productCode: "crm",
    displayName: "QTS CRM",
    description: "CRM",
    active: true,
    updatedAt: "2026-12-29T00:00:00Z",
    modules: [{ code: "leads", name: "Khách hàng", core: false, features: [{ code: "leads.read", name: "Xem" }] }]
  },
  {
    productCode: "qsystem",
    displayName: "QSystem ERP",
    description: "ERP",
    active: true,
    updatedAt: "2026-12-29T00:00:00Z",
    modules: [{ code: "hr", name: "Nhân sự", core: true, features: [{ code: "hr.read", name: "Xem hồ sơ" }] }]
  }
];

const overview: TenantGovernanceOverview = {
  tenantId: "t-qts",
  tenantSlug: "qts",
  tenantDisplayName: "QTS Group",
  governanceMode: "SINGLE_APP_OWNER",
  activeProductCount: 1,
  canDelegateAppAdmins: false,
  commercial: {
    commercialStatus: "ACTIVE",
    seatLimit: null,
    activeSeats: 2,
    seatWarning: false,
    expiresAt: null,
    gracePeriodDays: 7,
    graceEndsAt: null,
    allowedEmailDomains: ["qtsgroup.vn"],
    logoUrl: null,
    primaryColor: "#1d4ed8",
    mfaPolicy: "RISK_BASED"
  },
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
      grants: []
    },
    {
      identityId: "emp-2",
      employeeCode: "NV-002",
      issuer: "https://sso.qtsgroup.vn/realms/qts",
      subject: "sub-emp-2",
      email: "a@qtsgroup.vn",
      fullName: "Trần An",
      status: "ACTIVE",
      companyOwner: false,
      adminOfProducts: [],
      grants: []
    },
    {
      identityId: "emp-3",
      employeeCode: "NV-003",
      issuer: "https://sso.qtsgroup.vn/realms/qts",
      subject: "sub-emp-3",
      email: "c@qtsgroup.vn",
      fullName: "Lê Cựu",
      status: "DISABLED",
      companyOwner: false,
      adminOfProducts: [],
      grants: []
    }
  ]
};

const hrmConfig: TenantHrmConfigView = {
  id: "hrm-1",
  tenantId: "t-qts",
  tenantSlug: "qts",
  tenantDisplayName: "QTS Group",
  provider: "QSYSTEM",
  baseUrl: "http://qsystem-api:3001",
  externalTenantSlug: "qts",
  hmacSecretPath: "sso/tenants/qts/hrm",
  enabled: true,
  reconcileIntervalSeconds: 300,
  running: false,
  lastSyncAt: "2026-12-29T08:00:00Z",
  lastSyncTrigger: "SCHEDULED",
  lastSyncOutcome: "SUCCESS",
  lastStats: null,
  lastError: null
};

const siloView: SiloDeploymentView = {
  id: "silo-1",
  tenantId: "t-qts",
  tenantSlug: "qts",
  productCode: "qsystem",
  publicDomain: "qsystem.is-local.org",
  apiBaseUrl: "http://qsystem-api:3001",
  oidcClientId: "qsystem-pilot",
  oidcAppId: "app-1",
  status: "ACTIVE",
  healthStatus: "HEALTHY",
  lastProbeAt: "2026-12-29T08:00:00Z",
  lastProbeLatencyMs: 12,
  lastProbeSummary: "OK",
  lastPushAt: null,
  lastPushStatus: null,
  updatedAt: "2026-12-29T08:00:00Z"
};

describe("Wave 2 Units — UnitsListPage & 4-tab UnitDetailPage", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockedClient.listTenants.mockResolvedValue([tenantQts]);
    mockedClient.listProductCatalog.mockResolvedValue(catalog);
    mockedClient.getTenantGovernance.mockResolvedValue(overview);
    mockedClient.listHrmConfigs.mockResolvedValue([hrmConfig]);
    mockedClient.listSilos.mockResolvedValue([siloView]);
  });

  it("UnitsListPage renders clean 'Quản lý' + '•••' actions, 'Chưa bật' legal hold, and honest 4-eyes create notice", async () => {
    const onOpenUnit = vi.fn();
    render(<UnitsListPage locale="vi" onOpenUnit={onOpenUnit} />);

    await waitFor(() => {
      expect(screen.getByText("QTS Group")).toBeInTheDocument();
    });
    expect(screen.getByText("Chưa bật")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: /^Quản lý$/i }));
    expect(onOpenUnit).toHaveBeenCalledWith("t-qts", "overview");

    fireEvent.click(screen.getByRole("button", { name: /Tạo đơn vị/i }));
    expect(screen.getByText(/chỉ được tạo sau khi/i)).toBeInTheDocument();

    // Auto-generates clean unit slug from Vietnamese company name
    fireEvent.change(screen.getByTestId("create-unit-name-input"), {
      target: { value: "Công ty TNHH Minh Anh" }
    });
    expect(screen.getByTestId("create-unit-slug-input")).toHaveValue("minh-anh");
  });

  it("UnitDetailPage renders 4 tabs for Global Admin, active apps first, split Branding vs MFA, and isolated HMAC rotation", async () => {
    const onChangeTab = vi.fn();
    const { rerender } = render(
      <UnitDetailPage
        locale="vi"
        currentUser={globalAdmin}
        tenantId="t-qts"
        activeTab="overview"
        onChangeTab={onChangeTab}
        onBackToList={() => {}}
      />
    );

    await waitFor(() => {
      expect(screen.getByText(/2 nhân sự đang hoạt động/i)).toBeInTheDocument();
    });
    // Existing owner -> explicit replace/update wording
    expect(screen.getByRole("button", { name: /Thay đổi \/ Cập nhật chủ doanh nghiệp/i })).toBeInTheDocument();

    // Packages tab: QSystem ERP (enabled) rendered BEFORE QTS CRM (not enabled), and NO duplicate logo/color in commercial
    rerender(
      <UnitDetailPage
        locale="vi"
        currentUser={globalAdmin}
        tenantId="t-qts"
        activeTab="packages"
        onChangeTab={onChangeTab}
        onBackToList={() => {}}
      />
    );
    await waitFor(() => {
      expect(screen.getByText("QSystem ERP")).toBeInTheDocument();
    });
    const productHeadings = screen.getAllByTestId("unit-product-card");
    expect(productHeadings[0].textContent).toContain("QSystem ERP");
    expect(screen.queryByLabelText(/URL Logo doanh nghiệp/i)).not.toBeInTheDocument();

    // Branding & MFA tab: 2 independent forms, zero raw "LoA 2"
    rerender(
      <UnitDetailPage
        locale="vi"
        currentUser={globalAdmin}
        tenantId="t-qts"
        activeTab="branding"
        onChangeTab={onChangeTab}
        onBackToList={() => {}}
      />
    );
    await waitFor(() => {
      expect(screen.getByRole("button", { name: /Lưu thương hiệu/i })).toBeInTheDocument();
    });
    expect(screen.getByRole("button", { name: /Lưu chính sách MFA/i })).toBeInTheDocument();
    expect(screen.queryByText(/LoA 2/i)).not.toBeInTheDocument();

    // Integrations tab: localized "Hoạt động tốt" (not raw HEALTHY), minutes/seconds readout, isolated HMAC rotate button
    rerender(
      <UnitDetailPage
        locale="vi"
        currentUser={globalAdmin}
        tenantId="t-qts"
        activeTab="integrations"
        onChangeTab={onChangeTab}
        onBackToList={() => {}}
      />
    );
    await waitFor(() => {
      expect(screen.getByText(/Hoạt động tốt/)).toBeInTheDocument();
    });
    expect(screen.getByText(/5 phút/i)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Xoay khóa HMAC/i })).toBeInTheDocument();
  });

  it("UnitDetailPage hides global-only tabs for non-global Company Owner and never calls global-only listTenants/listSilos", async () => {
    render(
      <UnitDetailPage
        locale="vi"
        currentUser={companyOwner}
        tenantId="t-qts"
        activeTab="overview"
        onChangeTab={() => {}}
      />
    );

    await waitFor(() => {
      expect(screen.getByText("QTS Group")).toBeInTheDocument();
    });
    expect(mockedClient.listTenants).not.toHaveBeenCalled();
    expect(mockedClient.listSilos).not.toHaveBeenCalled();
    expect(screen.queryByRole("tab", { name: /Đồng bộ HRM & Silo/i })).not.toBeInTheDocument();
  });
});
