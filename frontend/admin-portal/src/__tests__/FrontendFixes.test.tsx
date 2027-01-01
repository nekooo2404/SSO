import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "../api/client";
import type { AdminMeResponse, TenantGovernanceOverview } from "../api/types";
import { App } from "../App";
import { AppsPage } from "../pages/AppsPage";
import { GovernancePage } from "../pages/GovernancePage";
import { SecurityCenterPage } from "../pages/SecurityCenterPage";
import { TrustStatusPage } from "../pages/TrustStatusPage";
import { WorkspaceLauncherPage } from "../pages/WorkspaceLauncherPage";
import { isSafeHttpUrl, isSafeLogoUrl } from "../utils/wcag";

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" }
  });
}

describe("Frontend security & bug fixes", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    window.history.replaceState(null, "", "/");
    document.cookie = "XSRF-TOKEN=csrf-ok; path=/";
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    document.cookie = "XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/";
  });

  it("validates safe HTTP and logo URLs strictly", () => {
    expect(isSafeHttpUrl("https://app.qts.vn")).toBe(true);
    expect(isSafeHttpUrl("http://localhost:8080/app")).toBe(true);
    expect(isSafeHttpUrl("/workspace")).toBe(true);
    expect(isSafeHttpUrl("javascript:alert(1)")).toBe(false);
    expect(isSafeHttpUrl("data:text/html,<script>")).toBe(false);
    expect(isSafeHttpUrl("//evil.example.com")).toBe(false);
    expect(isSafeHttpUrl("/\\evil.example.com")).toBe(false);

    expect(isSafeLogoUrl("https://cdn.qts.vn/logo.png")).toBe(true);
    expect(isSafeLogoUrl("/qts-logo.png")).toBe(true);
    expect(isSafeLogoUrl("javascript:alert(1)")).toBe(false);
    expect(isSafeLogoUrl("//evil.example.com/x.png")).toBe(false);
  });

  it("does not throw URIError when XSRF-TOKEN cookie contains malformed encoding", async () => {
    document.cookie = "XSRF-TOKEN=%E0%A4%A; path=/";
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse({ ok: true }));
    vi.stubGlobal("fetch", fetchMock);

    await expect(apiClient.request("/api/v1/auth/logout", { method: "POST" })).resolves.toEqual({
      ok: true
    });
    const headers = new Headers(fetchMock.mock.calls[0][1]?.headers);
    expect(headers.get("X-XSRF-TOKEN")).toBe("%E0%A4%A");
  });

  it("WorkspaceLauncherPage drops unsafe logoUrl and launchUrl", () => {
    const user: AdminMeResponse = {
      issuer: "https://sso.qts.vn/realms/acme",
      subject: "emp-1",
      email: "emp@acme.vn",
      role: null,
      tenantId: "t-1",
      authTime: null,
      global: false,
      persona: "EMPLOYEE",
      tenantDisplayName: "ACME",
      logoUrl: "javascript:alert(1)",
      entitledApps: [
        {
          productCode: "safeapp",
          displayName: "Safe App",
          launchUrl: "https://app.acme.vn",
          appRole: "EMPLOYEE",
          appAdmin: false,
          effectiveModules: [],
          effectiveFeatures: []
        },
        {
          productCode: "badapp",
          displayName: "Bad App",
          launchUrl: "javascript:alert(1)",
          appRole: "EMPLOYEE",
          appAdmin: false,
          effectiveModules: [],
          effectiveFeatures: []
        }
      ]
    };

    render(<WorkspaceLauncherPage locale="en" currentUser={user} />);
    expect(screen.queryByAltText("ACME")).not.toBeInTheDocument();
    expect(screen.getByTestId("launch-app-safeapp")).toHaveAttribute("href", "https://app.acme.vn");
    expect(screen.queryByTestId("launch-app-badapp")).not.toBeInTheDocument();
  });

  it("SecurityCenterPage shows honest 0 push count, filters unsafe MFA URLs, and guards invalid dates", async () => {
    vi.stubGlobal("Notification", { permission: "granted", requestPermission: vi.fn() });
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/api/v1/auth/security/overview")) {
        return Promise.resolve(
          jsonResponse({
            accountLabel: "user@acme.vn",
            persona: "EMPLOYEE",
            realmSlug: "acme",
            mfaPolicy: "RISK_BASED",
            mfaRequiredForRole: false,
            hasTotp: false,
            hasPasskey: false,
            securityScore: 50,
            keycloakSynced: true,
            sessions: [
              {
                id: "sess-1",
                ipAddress: "10.0.0.1",
                startedAt: "not-a-date",
                lastAccessAt: "not-a-date",
                clients: []
              }
            ],
            credentials: [],
            enrollPasskeyUrl: "javascript:alert(1)",
            enrollTotpUrl: "https://sso.qts.vn/totp",
            accountConsoleUrl: "https://sso.qts.vn/account"
          })
        );
      }
      if (url.includes("/api/v1/auth/security/push/config")) {
        return Promise.resolve(
          jsonResponse({ vapidConfigured: true, vapidPublicKey: "abc", subscribedDevices: 0 })
        );
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<SecurityCenterPage locale="en" />);

    await waitFor(() => {
      expect(screen.getByText(/Browser permission: Granted/i)).toBeInTheDocument();
      expect(screen.getByText(/Subscribed: 0 devices/i)).toBeInTheDocument();
    });
    expect(screen.queryByText(/Active \(1 device\)/i)).not.toBeInTheDocument();
    const directLinks = screen.getAllByRole("link", { name: /Open directly/i });
    expect(directLinks).toHaveLength(1);
    expect(directLinks[0]).toHaveAttribute("href", "https://sso.qts.vn/totp");
    expect(screen.getByTestId("active-session-sess-1")).toHaveTextContent("—");
    expect(screen.getByTestId("active-session-sess-1")).not.toHaveTextContent("Invalid Date");
  });

  it("TrustStatusPage renders neutral dot while loading and guards invalid checkedAt", async () => {
    let resolveProbe!: (value: Response) => void;
    const pending = new Promise<Response>((resolve) => {
      resolveProbe = resolve;
    });
    vi.stubGlobal("fetch", vi.fn().mockReturnValue(pending));

    render(
      <TrustStatusPage
        locale="en"
        theme="light"
        onToggleTheme={() => undefined}
        onToggleLocale={() => undefined}
        onBackToPortal={() => undefined}
      />
    );

    const statusText = screen.getByText("Checking live status...");
    const card = statusText.closest("section")!;
    expect(card.className).toContain("border-[var(--border-subtle)]");
    expect(card.className).not.toContain("border-[var(--sem-amber-border)]");

    await act(async () => {
      resolveProbe(
        jsonResponse({
          overallStatus: "OPERATIONAL",
          checkedAt: "invalid-timestamp",
          uptimeTarget: "99.9%",
          platformVersion: "1.0.0",
          activeTenants: 2,
          activeApps: 3,
          services: [],
          controls: []
        })
      );
    });

    await waitFor(() => {
      expect(screen.getByText(/All systems operational/i)).toBeInTheDocument();
    });
    expect(screen.queryByText("Invalid Date")).not.toBeInTheDocument();
  });

  it("GovernancePage omits mfaPolicy for non-Global Admin when unknown & untouched, and fetches overview once", async () => {
    const overview: TenantGovernanceOverview = {
      tenantId: "t-1",
      tenantSlug: "acme",
      tenantDisplayName: "ACME",
      governanceMode: "SINGLE_APP_OWNER",
      activeProductCount: 1,
      canDelegateAppAdmins: false,
      commercial: {
        commercialStatus: "ACTIVE",
        seatLimit: 50,
        activeSeats: 10,
        seatWarning: false,
        expiresAt: null,
        gracePeriodDays: 7,
        graceEndsAt: null,
        allowedEmailDomains: ["acme.vn"],
        logoUrl: null,
        primaryColor: "#1d4ed8"
      },
      companyOwner: null,
      entitlements: [],
      employees: []
    };

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/entitlements/catalog")) {
        return Promise.resolve(jsonResponse([]));
      }
      if (url.includes("/api/v1/admin/entitlements/tenants/t-1") && (!init?.method || init.method === "GET")) {
        return Promise.resolve(jsonResponse(overview));
      }
      if (url.includes("/api/v1/admin/entitlements/access-requests")) {
        return Promise.resolve(jsonResponse([]));
      }
      if (url.includes("/branding") && init?.method === "PATCH") {
        return Promise.resolve(jsonResponse({ id: "t-1", slug: "acme", displayName: "ACME" }));
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    const tenantAdmin: AdminMeResponse = {
      issuer: "https://sso.qts.vn/realms/acme",
      subject: "owner-1",
      email: "owner@acme.vn",
      role: "TENANT_ADMIN",
      tenantId: "t-1",
      authTime: null,
      global: false
    };

    const user = userEvent.setup();
    render(<GovernancePage locale="en" currentUser={tenantAdmin} />);

    await waitFor(() => {
      expect(screen.getByTestId("configure-brand-mfa-btn")).toBeInTheDocument();
    });

    const initialOverviewCalls = fetchMock.mock.calls.filter(
      ([u, i]) => String(u).endsWith("/api/v1/admin/entitlements/tenants/t-1") && (!i?.method || i.method === "GET")
    );
    expect(initialOverviewCalls).toHaveLength(1);

    await user.click(screen.getByTestId("configure-brand-mfa-btn"));
    await user.click(screen.getByTestId("save-brand-mfa-btn"));

    await waitFor(() => {
      const patchCall = fetchMock.mock.calls.find(([u, i]) => String(u).includes("/branding") && i?.method === "PATCH");
      expect(patchCall).toBeDefined();
      const body = JSON.parse(String(patchCall?.[1]?.body));
      expect(body).not.toHaveProperty("mfaPolicy");
    });
  });

  it("App clamps EMPLOYEE hash routes on initial load and hashchange", async () => {
    window.history.replaceState(null, "", "/#/tenants");
    const employee: AdminMeResponse = {
      issuer: "https://sso.qts.vn/realms/acme",
      subject: "emp-1",
      email: "emp@acme.vn",
      role: null,
      tenantId: "t-1",
      authTime: null,
      global: false,
      persona: "EMPLOYEE",
      tenantDisplayName: "ACME",
      entitledApps: []
    };
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/api/v1/auth/me")) {
        return Promise.resolve(jsonResponse(employee));
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<App />);

    await waitFor(() => {
      expect(screen.getByTestId("workspace-launcher-page")).toBeInTheDocument();
    });

    act(() => {
      window.location.hash = "#/audit";
      window.dispatchEvent(new HashChangeEvent("hashchange"));
    });

    await waitFor(() => {
      expect(screen.getByTestId("workspace-launcher-page")).toBeInTheDocument();
    });
  });

  it("App renders dedicated session-expired notice on ?auth_error=expired", async () => {
    window.history.replaceState(null, "", "/?auth_error=expired");
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(null, { status: 401 }))
    );

    render(<App />);

    await waitFor(() => {
      expect(screen.getByTestId("login-auth-error")).toHaveTextContent(/hết thời gian chờ/i);
    });
  });

  it("renders role and app-admin pills for Superadmin in GovernancePage and sidebar session-badge", async () => {
    const overview: TenantGovernanceOverview = {
      tenantId: "t-1",
      tenantSlug: "qts",
      tenantDisplayName: "QTS",
      governanceMode: "SINGLE_APP_OWNER",
      activeProductCount: 1,
      canDelegateAppAdmins: false,
      companyOwner: null,
      entitlements: [],
      employees: [
        {
          identityId: "id-super",
          employeeCode: "NV-DIR-001",
          issuer: "https://sso.qtsgroup.vn/realms/qts",
          subject: "sub-super",
          email: "superadmin@qtsgroup.vn",
          fullName: "Super Admin",
          status: "ACTIVE",
          companyOwner: false,
          globalAdmin: true,
          adminOfProducts: ["qsystem"],
          grants: []
        }
      ]
    };
    const superUser: AdminMeResponse = {
      issuer: "https://sso.qtsgroup.vn/realms/platform",
      subject: "sub-platform-super",
      email: "superadmin",
      role: "GLOBAL_ADMIN",
      persona: "GLOBAL_ADMIN",
      tenantId: null,
      authTime: null,
      global: true
    };
    vi.stubGlobal(
      "fetch",
      vi.fn().mockImplementation((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes("/api/v1/admin/tenants")) {
          return Promise.resolve(jsonResponse([{ id: "t-1", slug: "qts", displayName: "QTS", status: "ACTIVE" }]));
        }
        if (url.includes("/api/v1/admin/entitlements/catalog")) {
          return Promise.resolve(jsonResponse([]));
        }
        if (url.includes("/api/v1/admin/entitlements/tenants/t-1")) {
          return Promise.resolve(jsonResponse(overview));
        }
        if (url.includes("/api/v1/admin/entitlements/access-requests")) {
          return Promise.resolve(jsonResponse([]));
        }
        if (url.includes("/api/v1/auth/me")) {
          return Promise.resolve(jsonResponse(superUser));
        }
        return Promise.resolve(jsonResponse([]));
      })
    );

    const { unmount } = render(<GovernancePage locale="vi" currentUser={superUser} />);
    await waitFor(() => {
      const row = screen.getByTestId("core-hrm-row-NV-DIR-001");
      expect(row).toHaveTextContent("Quản trị toàn hệ thống");
      expect(row).toHaveTextContent("Admin: qsystem");
    });
    unmount();

    render(<App />);
    await waitFor(() => {
      const badge = screen.getByTestId("session-badge");
      expect(badge).toHaveTextContent("superadmin");
      expect(badge).toHaveTextContent("Quản trị toàn hệ thống");
      expect(badge).toHaveTextContent("Admin: Toàn hệ thống");
    });
  });

  it("GovernancePage allows setting temporary password on an existing employee and validates password complexity", async () => {
    const overview: TenantGovernanceOverview = {
      tenantId: "t-1",
      tenantSlug: "qts",
      tenantDisplayName: "QTS",
      governanceMode: "SINGLE_APP_OWNER",
      activeProductCount: 1,
      canDelegateAppAdmins: false,
      companyOwner: {
        bindingId: "b-1",
        identityId: "id-nv1",
        employeeCode: "NV-001",
        issuer: "https://sso.qtsgroup.vn/realms/qts",
        subject: "sub-nv1",
        email: "hoabd@qtsgroup.vn",
        fullName: "Bùi Đức Hòa",
        primaryOwner: true,
        tempPasswordPending: false
      },
      entitlements: [],
      employees: [
        {
          identityId: "id-nv1",
          employeeCode: "NV-001",
          issuer: "https://sso.qtsgroup.vn/realms/qts",
          subject: "sub-nv1",
          email: "hoabd@qtsgroup.vn",
          fullName: "Bùi Đức Hòa",
          status: "ACTIVE",
          companyOwner: true,
          globalAdmin: false,
          adminOfProducts: ["qsystem"],
          grants: [],
          tempPasswordPending: false
        }
      ]
    };
    const superUser: AdminMeResponse = {
      issuer: "https://sso.qtsgroup.vn/realms/platform",
      subject: "sub-super",
      email: "superadmin",
      role: "GLOBAL_ADMIN",
      persona: "GLOBAL_ADMIN",
      tenantId: null,
      authTime: null,
      global: true
    };
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([{ id: "t-1", slug: "qts", displayName: "QTS", status: "ACTIVE" }]));
      }
      if (url.includes("/api/v1/admin/entitlements/catalog")) {
        return Promise.resolve(jsonResponse([]));
      }
      if (url.includes("/temporary-password") && init?.method === "POST") {
        return Promise.resolve(
          jsonResponse({
            ...overview,
            companyOwner: { ...overview.companyOwner!, tempPasswordPending: true },
            employees: [{ ...overview.employees[0], tempPasswordPending: true }]
          })
        );
      }
      if (url.includes("/api/v1/admin/entitlements/tenants/t-1")) {
        return Promise.resolve(jsonResponse(overview));
      }
      if (url.includes("/api/v1/admin/entitlements/access-requests")) {
        return Promise.resolve(jsonResponse([]));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<GovernancePage locale="vi" currentUser={superUser} />);

    await waitFor(() => {
      expect(screen.getByTestId("set-temp-pwd-NV-001")).toBeInTheDocument();
    });

    await user.click(screen.getByTestId("set-temp-pwd-NV-001"));
    const pwdInput = screen.getByTestId("reset-temp-password-input") as HTMLInputElement;
    expect(pwdInput.value.length).toBeGreaterThanOrEqual(12);

    // Weak password rejected client-side without hitting API
    await user.clear(pwdInput);
    await user.type(pwdInput, "short123");
    await user.click(screen.getByTestId("submit-reset-temp-password-btn"));
    expect(screen.getByRole("alert")).toHaveTextContent(/tối thiểu 12 ký tự/i);

    // Valid strong password submits to /temporary-password and renders pending badge
    await user.clear(pwdInput);
    await user.type(pwdInput, "StrongTemp@2026!");
    await user.click(screen.getByTestId("submit-reset-temp-password-btn"));

    await waitFor(() => {
      expect(screen.getByTestId("temp-password-line-NV-001")).toHaveTextContent("StrongTemp@2026!");
    });
  });

  it("AppsPage lets GLOBAL_ADMIN delete DRAFT apps via confirm dialog and hides the button for non-superadmins or ACTIVE apps", async () => {
    const superUser: AdminMeResponse = {
      issuer: "https://sso.qtsgroup.vn/realms/platform",
      subject: "sa-1",
      email: "superadmin",
      role: "GLOBAL_ADMIN",
      tenantId: null,
      authTime: "2026-12-27T00:00:00Z",
      global: true
    };
    const ownerUser: AdminMeResponse = {
      issuer: "https://sso.qtsgroup.vn/realms/qts",
      subject: "owner-1",
      email: "owner@qtsgroup.vn",
      role: "TENANT_ADMIN",
      tenantId: "t-1",
      authTime: "2026-12-27T00:00:00Z",
      global: false
    };

    const draftApp = {
      id: "app-draft-1",
      tenantId: "t-1",
      appCode: "draftcrm",
      environment: "PROD",
      clientId: "qts-draftcrm-prod",
      displayName: "CRM Draft",
      ownerEmail: "it@qtsgroup.vn",
      fqdn: "crm.qtsgroup.vn",
      redirectUris: ["https://crm.qtsgroup.vn/cb"],
      logoutUri: null,
      backchannelLogoutUri: null,
      probeExemptNa: true,
      secretHandedOff: false,
      status: "DRAFT",
      vaultSecretPath: null,
      version: 0,
      tombstoneAt: null,
      createdAt: "2026-12-27T00:00:00Z",
      updatedAt: "2026-12-27T00:00:00Z",
      activeIpConfig: null,
      stagedIpConfig: null,
      ipConfigs: []
    };
    const activeApp = {
      ...draftApp,
      id: "app-active-1",
      appCode: "qsystem",
      clientId: "qsystem",
      displayName: "QSystem",
      status: "ACTIVE"
    };

    let deleted = false;
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/apps/app-draft-1") && init?.method === "DELETE") {
        deleted = true;
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      if (url.includes("/api/v1/admin/apps")) {
        return Promise.resolve(jsonResponse(deleted ? [activeApp] : [draftApp, activeApp]));
      }
      if (url.includes("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([]));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    // 1. Non-superadmin (TENANT_ADMIN) MUST NOT see delete-draft button
    const ownerView = render(<AppsPage locale="vi" currentUser={ownerUser} />);
    await waitFor(() => expect(screen.getByText("CRM Draft")).toBeInTheDocument());
    expect(screen.queryByTestId("delete-draft-app-btn-app-draft-1")).not.toBeInTheDocument();
    ownerView.unmount();

    // 2. Superadmin sees delete-draft button ONLY on DRAFT app (NOT on ACTIVE app) and can delete via ConfirmDialog
    const user = userEvent.setup();
    render(<AppsPage locale="vi" currentUser={superUser} />);
    await waitFor(() => expect(screen.getByTestId("delete-draft-app-btn-app-draft-1")).toBeInTheDocument());
    expect(screen.queryByTestId("delete-draft-app-btn-app-active-1")).not.toBeInTheDocument();

    await user.click(screen.getByTestId("delete-draft-app-btn-app-draft-1"));
    await waitFor(() => expect(screen.getByText(/Xóa ứng dụng nháp/i)).toBeInTheDocument());

    const confirmButtons = screen.getAllByRole("button", { name: /^Xóa bản nháp$/i });
    await user.click(confirmButtons[confirmButtons.length - 1]);

    await waitFor(() => {
      expect(deleted).toBe(true);
      expect(screen.queryByText("CRM Draft")).not.toBeInTheDocument();
    });
  });

  it("AppsPage hides cutover/rollback on PENDING_NETWORK, shows probeLastError with TLS hint, disables finalize until ready, and supports retry + exempt", async () => {
    const superUser: AdminMeResponse = {
      issuer: "https://sso.qtsgroup.vn/realms/platform",
      subject: "sa-1",
      email: "superadmin",
      role: "GLOBAL_ADMIN",
      tenantId: null,
      authTime: "2026-12-27T00:00:00Z",
      global: true
    };

    let currentProbeStatus: "FAILED" | "PENDING" | "EXEMPT_NA" = "FAILED";
    let currentProbeError: string | null =
      "Probe connection failed for 103.75.185.136:443 - (internal_error) Received fatal alert: internal_error";

    const buildApp = () => ({
      id: "app-pnet-1",
      tenantId: "t-1",
      appCode: "qhrm",
      environment: "PROD",
      clientId: "qts-hrm-prod",
      displayName: "Phần mềm Quản lý nhân sự QHRM",
      ownerEmail: "it@qtsgroup.vn",
      fqdn: "hrm.qtsgroup.vn",
      redirectUris: ["https://hrm.qtsgroup.vn/cb"],
      logoutUri: null,
      backchannelLogoutUri: null,
      probeExemptNa: currentProbeStatus === "EXEMPT_NA",
      secretHandedOff: false,
      status: "PENDING_NETWORK",
      vaultSecretPath: null,
      version: 1,
      tombstoneAt: null,
      createdAt: "2026-12-27T00:00:00Z",
      updatedAt: "2026-12-27T00:00:00Z",
      activeIpConfig: null,
      stagedIpConfig: {
        id: "cfg-pnet-1",
        applicationId: "app-pnet-1",
        configVersion: 1,
        status: "STAGED",
        serviceCidrs: ["103.75.185.136/32"],
        egressCidrs: [],
        port: 443,
        healthPath: "/healthz",
        sharedVipApproved: false,
        probeStatus: currentProbeStatus,
        probeAttempts: currentProbeStatus === "FAILED" ? 3 : 0,
        probeLastError: currentProbeError,
        createdAt: "2026-12-27T00:00:00Z",
        updatedAt: "2026-12-27T00:00:00Z"
      },
      ipConfigs: []
    });

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/ip-configs/cfg-pnet-1/retry-probe") && init?.method === "POST") {
        const body = JSON.parse(String(init.body ?? "{}"));
        if (body.markExemptNa) {
          currentProbeStatus = "EXEMPT_NA";
          currentProbeError = null;
        } else {
          currentProbeStatus = "PENDING";
          currentProbeError = null;
        }
        return Promise.resolve(jsonResponse(buildApp()));
      }
      if (url.includes("/api/v1/admin/apps")) {
        return Promise.resolve(jsonResponse([buildApp()]));
      }
      if (url.includes("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([]));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<AppsPage locale="vi" currentUser={superUser} />);

    await waitFor(() => expect(screen.getByText("Phần mềm Quản lý nhân sự QHRM")).toBeInTheDocument());

    // Must NOT show IP cutover/rollback buttons on PENDING_NETWORK
    expect(screen.queryByTestId("ip-cutover-btn-cfg-pnet-1")).not.toBeInTheDocument();
    expect(screen.queryByTestId("ip-rollback-btn-cfg-pnet-1")).not.toBeInTheDocument();

    // Must disable finalize-registration while probe is FAILED
    expect(screen.getByTestId("finalize-registration-btn-app-pnet-1")).toBeDisabled();

    // Must show human-readable TLS hint + raw technical error
    const errBox = screen.getByTestId("staged-ip-error-cfg-pnet-1");
    expect(errBox).toHaveTextContent(/chứng chỉ SSL\/HTTPS/i);
    expect(errBox).toHaveTextContent(/internal_error/i);

    // Clicking "Bỏ qua kiểm tra mạng (N/A)" -> confirm -> marks EXEMPT_NA -> enables finalize button
    await user.click(screen.getByTestId("ip-exempt-probe-btn-cfg-pnet-1"));
    await waitFor(() => expect(screen.getByTestId("confirm-action-dialog")).toBeInTheDocument());
    await user.click(screen.getByTestId("confirm-dialog-confirm"));

    await waitFor(() => {
      expect(screen.getByTestId("finalize-registration-btn-app-pnet-1")).toBeEnabled();
    });
  });
});
