import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient, StepUpRequiredError } from "../api/client";
import type {
  AdminMeResponse,
  ApprovalRequestResponse,
  AppResponse,
  AuditLogResponse,
  DashboardSummaryResponse,
  OutboxEventResponse,
  SecretHandoffResult,
  TenantResponse,
  UserResponse
} from "../api/types";
import { App, REMEMBERED_COMPANY_ID_KEY } from "../App";
import { ApprovalsPage } from "../pages/ApprovalsPage";
import { AppsPage } from "../pages/AppsPage";
import { AuditDlqPage } from "../pages/AuditDlqPage";
import { GovernancePage } from "../pages/GovernancePage";
import { TenantsPage } from "../pages/TenantsPage";
import { UsersPage } from "../pages/UsersPage";

const CURRENT_USER: AdminMeResponse = {
  issuer: "https://sso.company.vn/realms/platform",
  subject: "admin-maker-01",
  email: "maker@company.vn",
  role: "GLOBAL_ADMIN",
  tenantId: null,
  authTime: "2026-12-22T06:00:00Z",
  global: true
};

const TENANT_ID = "11111111-1111-1111-1111-111111111111";

const SAMPLE_SUMMARY: DashboardSummaryResponse = {
  totalTenants: 4,
  activeTenants: 3,
  totalApps: 12,
  activeApps: 9,
  pendingApprovals: 2,
  pendingOutboxEvents: 5,
  failedOutboxEvents: 1,
  pendingDeliveries: 4,
  dlqDeliveries: 2
};

const SAMPLE_TENANT: TenantResponse = {
  id: TENANT_ID,
  slug: "acme-vn",
  displayName: "ACME Vietnam",
  isolationMode: "LOGICAL_REALM",
  issuerUrl: "https://sso.company.vn/realms/acme-vn",
  keycloakEndpoint: "https://sso.company.vn",
  vaultSecretPath: "secret/data/sso/tenants/acme-vn",
  status: "ACTIVE",
  legalHold: false,
  version: 2,
  tombstoneAt: null,
  createdAt: "2026-12-01T00:00:00Z",
  updatedAt: "2026-12-20T00:00:00Z"
};

const SAMPLE_USERS: UserResponse[] = [
  {
    id: "22222222-2222-2222-2222-222222222201",
    tenantId: TENANT_ID,
    employeeCode: "NV0001",
    issuer: "https://sso.company.vn/realms/acme-vn",
    subject: "sub-hrm-01",
    email: "nguyen.van.a@acme.vn",
    fullName: "Nguyen Van A",
    identitySource: "HRM",
    sourceVersion: 5,
    status: "ACTIVE",
    legalHold: false,
    version: 3,
    createdAt: "2026-12-01T00:00:00Z",
    updatedAt: "2026-12-20T00:00:00Z"
  },
  {
    id: "22222222-2222-2222-2222-222222222202",
    tenantId: TENANT_ID,
    employeeCode: "EXT-009",
    issuer: "https://sso.company.vn/realms/acme-vn",
    subject: "sub-local-01",
    email: "contractor@partner.vn",
    fullName: "Tran Thi B",
    identitySource: "LOCAL",
    sourceVersion: 1,
    status: "ACTIVE",
    legalHold: false,
    version: 1,
    createdAt: "2026-12-10T00:00:00Z",
    updatedAt: "2026-12-20T00:00:00Z"
  }
];

const SAMPLE_APPROVALS: ApprovalRequestResponse[] = [
  {
    id: "33333333-3333-3333-3333-333333333301",
    operationId: "op-self-01",
    actionType: "APP_REGISTER",
    tenantId: TENANT_ID,
    targetId: "44444444-4444-4444-4444-444444444401",
    payloadJson: JSON.stringify({ appCode: "crm", fqdn: "crm.acme.vn" }),
    status: "PENDING",
    requesterIss: CURRENT_USER.issuer,
    requesterSub: CURRENT_USER.subject,
    approverIss: null,
    approverSub: null,
    decisionReason: null,
    expiresAt: "2026-12-23T06:00:00Z",
    version: 0,
    createdAt: "2026-12-22T05:00:00Z",
    updatedAt: "2026-12-22T05:00:00Z"
  },
  {
    id: "33333333-3333-3333-3333-333333333302",
    operationId: "op-other-02",
    actionType: "APP_IP_CHANGE",
    tenantId: TENANT_ID,
    targetId: "44444444-4444-4444-4444-444444444401",
    payloadJson: JSON.stringify({ serviceCidrs: ["10.20.0.0/24"], port: 443 }),
    status: "PENDING",
    requesterIss: CURRENT_USER.issuer,
    requesterSub: "another-admin-99",
    approverIss: null,
    approverSub: null,
    decisionReason: null,
    expiresAt: "2026-12-23T06:00:00Z",
    version: 1,
    createdAt: "2026-12-22T05:30:00Z",
    updatedAt: "2026-12-22T05:30:00Z"
  }
];

const SAMPLE_APPS: AppResponse[] = [
  {
    id: "44444444-4444-4444-4444-444444444401",
    tenantId: TENANT_ID,
    appCode: "erp",
    environment: "prod",
    clientId: "acme-vn-erp-prod",
    displayName: "ERP Core",
    ownerEmail: "erp-owner@acme.vn",
    fqdn: "erp.acme.vn",
    redirectUris: ["https://erp.acme.vn/callback"],
    logoutUri: "https://erp.acme.vn/logout",
    backchannelLogoutUri: "https://erp.acme.vn/backchannel-logout",
    probeExemptNa: false,
    secretHandedOff: false,
    status: "ACTIVE",
    vaultSecretPath: "secret/data/sso/apps/erp",
    version: 4,
    tombstoneAt: null,
    createdAt: "2026-12-01T00:00:00Z",
    updatedAt: "2026-12-21T00:00:00Z",
    activeIpConfig: {
      id: "55555555-5555-5555-5555-555555555501",
      applicationId: "44444444-4444-4444-4444-444444444401",
      configVersion: 1,
      status: "ACTIVE",
      serviceCidrs: ["10.10.1.0/24"],
      egressCidrs: ["10.10.2.0/24"],
      port: 443,
      healthPath: "/healthz",
      sharedVipApproved: false,
      probeStatus: "PASSED",
      probeAttempts: 1,
      probeLastError: null,
      createdAt: "2026-12-01T00:00:00Z",
      updatedAt: "2026-12-01T00:01:00Z"
    },
    stagedIpConfig: {
      id: "55555555-5555-5555-5555-555555555502",
      applicationId: "44444444-4444-4444-4444-444444444401",
      configVersion: 2,
      status: "STAGED",
      serviceCidrs: ["10.20.1.0/24"],
      egressCidrs: ["10.20.2.0/24"],
      port: 8443,
      healthPath: "/healthz",
      sharedVipApproved: false,
      probeStatus: "PASSED",
      probeAttempts: 1,
      probeLastError: null,
      createdAt: "2026-12-22T01:00:00Z",
      updatedAt: "2026-12-22T01:02:00Z"
    },
    ipConfigs: []
  }
];

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" }
  });
}

describe("Custom Admin Portal", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    window.localStorage.clear();
    apiClient.onStepUpRequired(null);
    document.cookie = "XSRF-TOKEN=csrf-test-token-123; path=/";
    window.history.replaceState(null, "", "/");
  });

  afterEach(() => {
    apiClient.onStepUpRequired(null);
    vi.unstubAllGlobals();
  });

  it("UsersPage renders read-only HRM badge and disables/omits profile edit for HRM while allowing edit for LOCAL", async () => {
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/users")) {
        return Promise.resolve(jsonResponse(SAMPLE_USERS));
      }
      if (url.includes("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<UsersPage locale="vi" currentUser={CURRENT_USER} />);

    await waitFor(() => {
      expect(screen.getByTestId("user-row-NV0001")).toHaveTextContent("Nguyen Van A");
      expect(screen.getByTestId("user-row-EXT-009")).toHaveTextContent("Tran Thi B");
      expect(screen.getByTestId("mobile-user-card-NV0001")).toHaveTextContent("Nguyen Van A");
    });

    const hrmRow = screen.getByTestId("user-row-NV0001");
    expect(within(hrmRow).getByTestId("badge-hrm-readonly")).toBeInTheDocument();
    expect(within(hrmRow).queryByTestId("edit-profile-btn-NV0001")).not.toBeInTheDocument();
    expect(within(hrmRow).getByTestId("revoke-sessions-btn-NV0001")).toBeEnabled();
    expect(within(hrmRow).getByTestId("reset-mfa-btn-NV0001")).toBeEnabled();

    const localRow = screen.getByTestId("user-row-EXT-009");
    expect(within(localRow).getByTestId("badge-local-editable")).toBeInTheDocument();
    const editBtn = within(localRow).getByTestId("edit-profile-btn-EXT-009");
    expect(editBtn).toBeEnabled();
  });

  it("ApprovalsPage disables Approve button when requesterSub === currentUser.subject (SoD guard) and enables for other requesters", async () => {
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/approvals") && (!init?.method || init.method === "GET")) {
        return Promise.resolve(jsonResponse(SAMPLE_APPROVALS));
      }
      if (url.includes("/approve") && init?.method === "POST") {
        return Promise.resolve(
          jsonResponse({
            ...SAMPLE_APPROVALS[1],
            status: "EXECUTED",
            approverSub: CURRENT_USER.subject,
            version: 2
          })
        );
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<ApprovalsPage locale="vi" currentUser={CURRENT_USER} />);

    // Default tab ("Cần tôi duyệt") shows only peer requests (NOT requester's own self-request)
    await waitFor(() => {
      expect(screen.getByTestId("approval-card-op-other-02")).toBeInTheDocument();
    });
    expect(screen.queryByTestId("approval-card-op-self-01")).not.toBeInTheDocument();

    const otherCard = screen.getByTestId("approval-card-op-other-02");
    const otherApproveBtn = within(otherCard).getByTestId("approve-btn-op-other-02");
    expect(otherApproveBtn).toBeEnabled();

    // Approve now opens explicit impact confirmation dialog before firing POST /approve
    await user.click(otherApproveBtn);
    await user.click(await screen.findByTestId("confirm-dialog-confirm"));
    await waitFor(() => {
      const approveCall = fetchMock.mock.calls.find(([url]) =>
        String(url).includes("/api/v1/admin/approvals/33333333-3333-3333-3333-333333333302/approve")
      );
      expect(approveCall).toBeDefined();
      const body = JSON.parse(String(approveCall?.[1]?.body));
      expect(body.expectedVersion).toBe(1);
    });

    // Switching to "Tôi đã gửi" shows self-request as read-only tracking + Withdraw (zero Approve/Reject)
    await user.click(screen.getByRole("tab", { name: /Tôi đã gửi/i }));
    const selfCard = await screen.findByTestId("approval-card-op-self-01");
    expect(within(selfCard).queryByTestId("approve-btn-op-self-01")).not.toBeInTheDocument();
    expect(within(selfCard).getByTestId("withdraw-btn-op-self-01")).toBeInTheDocument();
  });

  it("apiClient intercepts 403 STEP_UP_REQUIRED, triggers onStepUpRequired(900), throws StepUpRequiredError, sends BFF credentials+CSRF, and never touches localStorage/sessionStorage", async () => {
    const localStorageGetSpy = vi.spyOn(Storage.prototype, "getItem");
    const localStorageSetSpy = vi.spyOn(Storage.prototype, "setItem");

    const stepUpHandler = vi.fn();
    apiClient.onStepUpRequired(stepUpHandler);

    const fetchMock = vi.fn().mockResolvedValue(
      jsonResponse({ error: "STEP_UP_REQUIRED", maxAge: 900 }, 403)
    );
    vi.stubGlobal("fetch", fetchMock);

    await expect(
      apiClient.approveRequest("33333333-3333-3333-3333-333333333302", {
        expectedVersion: 1,
        reason: "Verified"
      })
    ).rejects.toThrow(StepUpRequiredError);

    expect(stepUpHandler).toHaveBeenCalledTimes(1);
    expect(stepUpHandler).toHaveBeenCalledWith(900);

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [, init] = fetchMock.mock.calls[0];
    expect(init?.credentials).toBe("include");
    const headers = new Headers(init?.headers);
    expect(headers.get("X-XSRF-TOKEN")).toBe("csrf-test-token-123");
    expect(headers.get("X-Correlation-Id")).toBeTruthy();

    expect(localStorageGetSpy).not.toHaveBeenCalled();
    expect(localStorageSetSpy).not.toHaveBeenCalled();
  });

  it("AppsPage renders STAGED IP/CIDR cutover & rollback buttons and displays one-time secret handoff modal once", async () => {
    const secretPayload: SecretHandoffResult = {
      clientId: "acme-vn-erp-prod",
      clientSecret: "super-secret-once-xyz-987",
      issuer: "https://sso.company.vn/realms/acme-vn",
      redirectUris: ["https://erp.acme.vn/callback"]
    };

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith("/api/v1/admin/apps") && (!init?.method || init.method === "GET")) {
        return Promise.resolve(jsonResponse(SAMPLE_APPS));
      }
      if (url.endsWith("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      if (url.includes("/secret-handoff") && init?.method === "POST") {
        return Promise.resolve(jsonResponse(secretPayload));
      }
      if (url.includes("/cutover") && init?.method === "POST") {
        return Promise.resolve(
          jsonResponse({
            ...SAMPLE_APPS[0],
            activeIpConfig: { ...SAMPLE_APPS[0].stagedIpConfig!, status: "ACTIVE" },
            stagedIpConfig: null
          })
        );
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<AppsPage locale="vi" currentUser={CURRENT_USER} />);

    await waitFor(() => {
      expect(screen.getByText("ERP Core")).toBeInTheDocument();
    });

    const cutoverBtn = screen.getByTestId("ip-cutover-btn-55555555-5555-5555-5555-555555555502");
    const rollbackBtn = screen.getByTestId("ip-rollback-btn-55555555-5555-5555-5555-555555555502");
    expect(cutoverBtn).toBeEnabled();
    expect(rollbackBtn).toBeEnabled();

    const handoffBtn = screen.getByTestId("secret-handoff-btn-44444444-4444-4444-4444-444444444401");
    await user.click(handoffBtn);

    await waitFor(() => {
      expect(screen.getByTestId("secret-handoff-modal")).toBeInTheDocument();
      expect(screen.getByText("super-secret-once-xyz-987")).toBeInTheDocument();
    });

    await user.click(screen.getByTestId("close-secret-modal-btn"));
    expect(screen.queryByTestId("secret-handoff-modal")).not.toBeInTheDocument();

    await user.click(cutoverBtn);
    await waitFor(() => {
      expect(screen.getByTestId("confirm-action-dialog")).toBeInTheDocument();
    });
    // Cancel must not fire cutover
    await user.click(screen.getByTestId("confirm-dialog-cancel"));
    expect(screen.queryByTestId("confirm-action-dialog")).not.toBeInTheDocument();
    expect(
      fetchMock.mock.calls.some(([url]) => String(url).includes("/cutover"))
    ).toBe(false);

    // Re-open and confirm cutover
    await user.click(cutoverBtn);
    await waitFor(() => {
      expect(screen.getByTestId("confirm-dialog-confirm")).toBeInTheDocument();
    });
    await user.click(screen.getByTestId("confirm-dialog-confirm"));
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(([url]) =>
          String(url).includes(
            "/api/v1/admin/apps/44444444-4444-4444-4444-444444444401/ip-changes/55555555-5555-5555-5555-555555555502/cutover"
          )
        )
      ).toBe(true);
    });
  });

  it("App shell defaults to VI, switches to EN, and renders Step-Up MFA banner when STEP_UP_REQUIRED occurs", async () => {
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/auth/me")) {
        return Promise.resolve(jsonResponse(CURRENT_USER));
      }
      if (url.includes("/api/v1/admin/dashboard/summary")) {
        return Promise.resolve(jsonResponse(SAMPLE_SUMMARY));
      }
      if (url.includes("/api/v1/admin/approvals") && (!init?.method || init.method === "GET")) {
        return Promise.resolve(jsonResponse(SAMPLE_APPROVALS));
      }
      if (url.includes("/approve") && init?.method === "POST") {
        return Promise.resolve(jsonResponse({ error: "STEP_UP_REQUIRED", maxAge: 900 }, 403));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => {
      expect(screen.getByTestId("nav-dashboard")).toHaveTextContent("Tổng quan");
    });

    // Switch VI -> EN
    const langSwitcher = screen.getByTestId("locale-switcher");
    await user.click(langSwitcher);
    await waitFor(() => {
      expect(screen.getByTestId("nav-dashboard")).toHaveTextContent("Overview");
    });

    // Navigate to Approvals and trigger 403 STEP_UP_REQUIRED
    const approvalsNav = screen.getByTestId("nav-approvals");
    await user.click(approvalsNav);
    expect(window.location.hash).toBe("#/approvals");
    expect(approvalsNav).toHaveAttribute("aria-current", "page");
    await waitFor(() => {
      expect(screen.getByTestId("approve-btn-op-other-02")).toBeEnabled();
    });

    await user.click(screen.getByTestId("approve-btn-op-other-02"));
    await user.click(await screen.findByTestId("confirm-dialog-confirm"));

    await waitFor(() => {
      const banner = screen.getByTestId("step-up-banner");
      expect(banner).toBeInTheDocument();
      expect(banner).toHaveTextContent("900");
    });
  });

  it("AuditDlqPage allows retrying FAILED outbox events", async () => {
    const sampleLogs: AuditLogResponse[] = [
      {
        id: "66666666-6666-6666-6666-666666666601",
        correlationId: "corr-123",
        operationId: "op-abc",
        actorIss: CURRENT_USER.issuer,
        actorSub: CURRENT_USER.subject,
        tenantId: TENANT_ID,
        action: "OUTBOX_RETRY",
        targetType: "OUTBOX_EVENT",
        targetId: "evt-fail-01",
        outcome: "RETRIED",
        detailsJson: "{}",
        createdAt: "2026-12-22T05:00:00Z"
      }
    ];

    const sampleOutbox: OutboxEventResponse[] = [
      {
        id: "77777777-7777-7777-7777-777777777701",
        eventId: "evt-fail-01",
        tenantId: TENANT_ID,
        tenantSlug: "acme-vn",
        issuer: "https://sso.company.vn/realms/acme-vn",
        subject: "sub-hrm-01",
        eventType: "USER_DISABLED",
        eventVersion: 2,
        payloadJson: "{}",
        status: "FAILED",
        attempts: 5,
        nextRetryAt: null,
        createdAt: "2026-12-22T04:00:00Z",
        updatedAt: "2026-12-22T04:15:00Z",
        deliveries: [
          {
            id: "88888888-8888-8888-8888-888888888801",
            eventId: "evt-fail-01",
            applicationId: "44444444-4444-4444-4444-444444444401",
            status: "DLQ",
            ackedAt: null,
            attempts: 5,
            createdAt: "2026-12-22T04:00:00Z",
            updatedAt: "2026-12-22T04:15:00Z"
          }
        ]
      }
    ];

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/audit-logs")) {
        return Promise.resolve(jsonResponse(sampleLogs));
      }
      if (url.includes("/api/v1/admin/outbox/evt-fail-01/retry") && init?.method === "POST") {
        return Promise.resolve(jsonResponse({ ...sampleOutbox[0], status: "PENDING", attempts: 0 }));
      }
      if (url.includes("/api/v1/admin/outbox")) {
        return Promise.resolve(jsonResponse(sampleOutbox));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<AuditDlqPage locale="en" />);

    await waitFor(() => {
      expect(screen.getByText("evt-fail-01")).toBeInTheDocument();
    });

    await user.click(screen.getByTestId("retry-outbox-btn-evt-fail-01"));
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(([url]) => String(url).includes("/api/v1/admin/outbox/evt-fail-01/retry"))
      ).toBe(true);
    });
  });

  it("AuditDlqPage offers PUBLISHED status filter option and renders PUBLISHED outbox event with emerald badge styling", async () => {
    const publishedOutbox: OutboxEventResponse[] = [
      {
        id: "77777777-7777-7777-7777-777777777702",
        eventId: "evt-pub-01",
        tenantId: TENANT_ID,
        tenantSlug: "acme-vn",
        issuer: "https://sso.company.vn/realms/acme-vn",
        subject: "sub-hrm-01",
        eventType: "USER_UPDATED",
        eventVersion: 3,
        payloadJson: "{}",
        status: "PUBLISHED",
        attempts: 1,
        nextRetryAt: null,
        createdAt: "2026-12-22T05:00:00Z",
        updatedAt: "2026-12-22T05:00:05Z",
        deliveries: []
      }
    ];

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/outbox")) {
        return Promise.resolve(jsonResponse(publishedOutbox));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<AuditDlqPage locale="en" />);

    await waitFor(() => {
      expect(screen.getByText("evt-pub-01")).toBeInTheDocument();
    });

    const statusSelect = screen.getByRole("combobox");
    const optionValues = Array.from(statusSelect.querySelectorAll("option")).map((opt) => opt.value);
    expect(optionValues).toContain("PUBLISHED");
    expect(optionValues).not.toContain("DELIVERED");

    const row = screen.getByText("evt-pub-01").closest("tr")!;
    const badge = within(row).getByText("Synced");
    expect(badge.className).toContain("wm-pill-green");
    expect(screen.getByLabelText(/Request ID/i)).toBeInTheDocument();
    expect(screen.getByLabelText(/Trace ID/i)).toBeInTheDocument();
  });

  it("UsersPage initializes lastName as empty string when editing a LOCAL user with single-word fullName", async () => {
    const singleWordLocalUser: UserResponse = {
      ...SAMPLE_USERS[1],
      employeeCode: "EXT-SINGLE",
      fullName: "Contractor"
    };

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/users") && (!init?.method || init.method === "GET")) {
        return Promise.resolve(jsonResponse([singleWordLocalUser]));
      }
      if (url.includes("/api/v1/admin/users/") && init?.method === "PATCH") {
        return Promise.resolve(jsonResponse(singleWordLocalUser));
      }
      if (url.includes("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<UsersPage locale="en" currentUser={CURRENT_USER} />);

    await waitFor(() => {
      expect(screen.getByTestId("edit-profile-btn-EXT-SINGLE")).toBeEnabled();
    });

    await user.click(screen.getByTestId("edit-profile-btn-EXT-SINGLE"));

    const firstNameInput = screen.getByLabelText(/First Name/i) as HTMLInputElement;
    const lastNameInput = screen.getByLabelText(/Last Name/i) as HTMLInputElement;
    expect(firstNameInput.value).toBe("Contractor");
    expect(lastNameInput.value).toBe("");
    expect(lastNameInput.required).toBe(false);

    await user.click(screen.getByRole("button", { name: /Save Changes/i }));
    await waitFor(() => {
      const patchCall = fetchMock.mock.calls.find(
        ([url, init]) => String(url).includes("/api/v1/admin/users/") && init?.method === "PATCH"
      );
      expect(patchCall).toBeDefined();
      const body = JSON.parse(String(patchCall?.[1]?.body));
      expect(body.firstName).toBe("Contractor");
      expect(body.lastName).toBeUndefined();
    });
  });

  it("ApprovalsPage fails closed by disabling Approve button when currentUser is null", async () => {
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/approvals")) {
        return Promise.resolve(jsonResponse(SAMPLE_APPROVALS));
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<ApprovalsPage locale="en" currentUser={null} />);

    await waitFor(() => {
      expect(screen.getByTestId("approval-card-op-other-02")).toBeInTheDocument();
    });

    const otherApproveBtn = screen.getByTestId("approve-btn-op-other-02");
    expect(otherApproveBtn).toBeDisabled();
    expect(screen.queryByText(/Disabled by Separation of Duties/i)).not.toBeInTheDocument();
  });

  it("App renders unified QTS SSO Sign-In card on 401 with Company ID input, remembers it in cache, and appends ?prompt=login on ?logged_out=1", async () => {
    const assignSpy = vi.fn();
    const originalLocation = window.location;
    Object.defineProperty(window, "location", {
      configurable: true,
      value: { ...originalLocation, search: "?logged_out=1", assign: assignSpy }
    });

    try {
      const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes("/api/v1/auth/me")) {
          return Promise.resolve(jsonResponse({ error: "UNAUTHORIZED" }, 401));
        }
        return Promise.resolve(jsonResponse({}));
      });
      vi.stubGlobal("fetch", fetchMock);

      const user = userEvent.setup();
      const firstMount = render(<App />);

      await waitFor(() => {
        expect(screen.getByTestId("login-view")).toBeInTheDocument();
      });
      expect(screen.getByTestId("login-logged-out-notice")).toBeInTheDocument();
      expect(screen.queryByTestId("login-workspace-select")).not.toBeInTheDocument();

      // Single unified 3-row login screen (no separate Platform Admin screen/link)
      expect(screen.queryByTestId("platform-admin-login-link")).not.toBeInTheDocument();
      expect(screen.getByTestId("login-email-input")).toBeInTheDocument();
      expect(screen.getByTestId("login-password-input")).toBeInTheDocument();

      // Enter Company ID without email/password -> caches unit & prompts inline (NEVER redirects to second Keycloak login page!)
      const companyInput = screen.getByTestId("login-company-id-input") as HTMLInputElement;
      await user.type(companyInput, "dv-1001");
      await user.click(screen.getByTestId("login-platform-btn"));
      await waitFor(() => {
        expect(screen.getByTestId("email-discovery-notice")).toHaveTextContent(
          /Vui lòng nhập email hoặc tên đăng nhập/i
        );
      });
      expect(assignSpy).not.toHaveBeenCalled();
      expect(window.localStorage.getItem(REMEMBERED_COMPANY_ID_KEY)).toBe("dv-1001");
      firstMount.unmount();

      // Re-mount App -> Company ID is automatically pre-filled from cache
      render(<App />);
      await waitFor(() => {
        expect(screen.getByTestId("login-company-id-input")).toHaveValue("dv-1001");
      });

      // Clicking inline clear button clears input AND removes cached Company ID (no "Đang dùng đơn vị đã nhớ" clutter)
      expect(screen.queryByText(/Đang dùng đơn vị đã nhớ/i)).not.toBeInTheDocument();
      await user.click(screen.getByTestId("clear-company-id-btn"));
      expect(screen.getByTestId("login-company-id-input")).toHaveValue("");
      expect(window.localStorage.getItem(REMEMBERED_COMPANY_ID_KEY)).toBeNull();
    } finally {
      Object.defineProperty(window, "location", {
        configurable: true,
        value: originalLocation
      });
    }
  });

  it("App Step-Up MFA banner redirects to dynamic realm slug, theme toggle works, and Logout redirects to Keycloak RP-Initiated end_session_endpoint", async () => {
    const assignSpy = vi.fn();
    const originalLocation = window.location;
    Object.defineProperty(window, "location", {
      configurable: true,
      value: { ...originalLocation, search: "", assign: assignSpy }
    });

    try {
      const tenantUser: AdminMeResponse = {
        ...CURRENT_USER,
        issuer: "https://login.sso.local/realms/cty-b",
        role: "TENANT_ADMIN",
        tenantId: TENANT_ID,
        global: false
      };
      const expectedSsoLogoutUrl =
        "https://sso.qtsgroup.vn/realms/cty-b/protocol/openid-connect/logout?client_id=admin-portal&post_logout_redirect_uri=https%3A%2F%2Fsso.qtsgroup.vn%2F%3Flogged_out%3D1";
      const stepUpActionUrl = `${window.location.origin}/realms/cty-b/login-actions/authenticate?session_code=su1&execution=e1&client_id=admin-portal`;

      const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes("/api/v1/auth/me")) {
          return Promise.resolve(jsonResponse(tenantUser));
        }
        if (url.includes("/api/v1/auth/logout") && init?.method === "POST") {
          return Promise.resolve(
            jsonResponse({ status: "logged_out", ssoLogoutUrl: expectedSsoLogoutUrl })
          );
        }
        if (url.includes("/oauth2/authorization/cty-b?max_age=900")) {
          return Promise.resolve({
            ok: true,
            status: 200,
            url: `${window.location.origin}/realms/cty-b/protocol/openid-connect/auth?max_age=900`,
            text: async () =>
              `const kcContext = { "loginAction": "${stepUpActionUrl}", "usernameHidden": true, "login": { "username": "maker@company.vn" } }; kcContext.pageId = "login.ftl";`
          } as unknown as Response);
        }
        if (url === stepUpActionUrl && init?.method === "POST") {
          return Promise.resolve({
            ok: true,
            status: 200,
            url: `${window.location.origin}/`,
            text: async () => "<!doctype html>"
          } as unknown as Response);
        }
        if (url.includes("/api/v1/admin/dashboard/summary")) {
          return Promise.resolve(jsonResponse(SAMPLE_SUMMARY));
        }
        if (url.includes("/api/v1/admin/approvals") && (!init?.method || init.method === "GET")) {
          return Promise.resolve(jsonResponse(SAMPLE_APPROVALS));
        }
        if (url.includes("/approve") && init?.method === "POST") {
          return Promise.resolve(jsonResponse({ error: "STEP_UP_REQUIRED", maxAge: 900, requiredAcr: "urn:qts:loa:2" }, 403));
        }
        return Promise.resolve(jsonResponse([]));
      });
      vi.stubGlobal("fetch", fetchMock);

      const user = userEvent.setup();
      render(<App />);

      await waitFor(() => {
        expect(screen.getByTestId("session-badge")).toBeInTheDocument();
      });

      // Toggle Light -> Dark mode
      await user.click(screen.getByTestId("theme-switcher"));
      expect(document.documentElement.dataset.theme).toBe("dark");

      await user.click(screen.getByTestId("nav-approvals"));
      await waitFor(() => {
        expect(screen.getByTestId("approve-btn-op-other-02")).toBeEnabled();
      });
      await user.click(screen.getByTestId("approve-btn-op-other-02"));
      await user.click(await screen.findByTestId("confirm-dialog-confirm"));

      await waitFor(() => {
        expect(screen.getByTestId("step-up-reauth-btn")).toBeInTheDocument();
      });
      // Clicking Step-Up opens inline modal — NEVER redirects to Keycloak login.ftl!
      await user.click(screen.getByTestId("step-up-reauth-btn"));
      expect(assignSpy).not.toHaveBeenCalled();
      expect(await screen.findByTestId("step-up-modal")).toBeInTheDocument();

      await user.type(screen.getByTestId("step-up-password-input"), "FreshSecret!2026");
      await user.click(screen.getByTestId("step-up-submit-btn"));

      await waitFor(() => {
        expect(screen.getByTestId("step-up-success-notice")).toBeInTheDocument();
      });
      expect(assignSpy).not.toHaveBeenCalled();
      expect(
        fetchMock.mock.calls.some(([u]) =>
          String(u).includes("/oauth2/authorization/cty-b?max_age=900&acr_values=urn%3Aqts%3Aloa%3A2")
        )
      ).toBe(true);

      await user.click(screen.getByTestId("logout-btn"));
      await waitFor(() => {
        expect(assignSpy).toHaveBeenCalledWith(expectedSsoLogoutUrl);
      });
      expect(
        fetchMock.mock.calls.some(
          ([url, init]) => String(url).includes("/api/v1/auth/logout") && init?.method === "POST"
        )
      ).toBe(true);
    } finally {
      Object.defineProperty(window, "location", {
        configurable: true,
        value: originalLocation
      });
    }
  });

  it("TenantsPage allows editing tenant slug with confirmation dialog and sends slug in PATCH", async () => {
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith("/api/v1/admin/tenants") && (!init?.method || init.method === "GET")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      if (url.includes(`/api/v1/admin/tenants/${TENANT_ID}`) && init?.method === "PATCH") {
        const body = JSON.parse(String(init.body));
        return Promise.resolve(
          jsonResponse({
            ...SAMPLE_TENANT,
            slug: body.slug ?? SAMPLE_TENANT.slug,
            displayName: body.displayName ?? SAMPLE_TENANT.displayName,
            version: SAMPLE_TENANT.version + 1
          })
        );
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<TenantsPage locale="vi" />);

    await waitFor(() => {
      expect(screen.getByTestId("edit-tenant-btn-acme-vn")).toBeEnabled();
    });

    await user.click(screen.getByTestId("edit-tenant-btn-acme-vn"));
    const slugInput = screen.getByTestId("edit-tenant-slug-input") as HTMLInputElement;
    expect(slugInput.value).toBe("acme-vn");
    expect(screen.queryByTestId("edit-tenant-slug-warning")).not.toBeInTheDocument();

    await user.clear(slugInput);
    await user.type(slugInput, "acme-new");
    expect(screen.getByTestId("edit-tenant-slug-warning")).toBeInTheDocument();

    await user.click(screen.getByTestId("save-tenant-edit-btn"));
    await waitFor(() => {
      expect(screen.getByTestId("confirm-action-dialog")).toBeInTheDocument();
    });

    // Canceling must NOT send PATCH
    await user.click(screen.getByTestId("confirm-dialog-cancel"));
    expect(screen.queryByTestId("confirm-action-dialog")).not.toBeInTheDocument();
    expect(
      fetchMock.mock.calls.some(([, init]) => init?.method === "PATCH")
    ).toBe(false);

    // Confirming sends PATCH with new slug
    await user.click(screen.getByTestId("save-tenant-edit-btn"));
    await waitFor(() => {
      expect(screen.getByTestId("confirm-dialog-confirm")).toBeInTheDocument();
    });
    await user.click(screen.getByTestId("confirm-dialog-confirm"));

    await waitFor(() => {
      const patchCall = fetchMock.mock.calls.find(
        ([url, init]) => String(url).includes(`/api/v1/admin/tenants/${TENANT_ID}`) && init?.method === "PATCH"
      );
      expect(patchCall).toBeDefined();
      const body = JSON.parse(String(patchCall?.[1]?.body));
      expect(body).toEqual({
        slug: "acme-new",
        displayName: "ACME Vietnam",
        legalHold: false,
        expectedVersion: 2
      });
    });
  });

  it("Create/register buttons on TenantsPage, AppsPage, and UsersPage open centered <dialog> modals and close cleanly", async () => {
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      if (url.includes("/api/v1/admin/apps")) {
        return Promise.resolve(jsonResponse(SAMPLE_APPS));
      }
      if (url.includes("/api/v1/admin/users")) {
        return Promise.resolve(jsonResponse(SAMPLE_USERS));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();

    // 1. TenantsPage -> create-tenant-modal
    const tView = render(<TenantsPage locale="vi" />);
    await waitFor(() => expect(screen.getByTestId("open-create-tenant-btn")).toBeEnabled());
    await user.click(screen.getByTestId("open-create-tenant-btn"));
    const tenantDialog = screen.getByTestId("create-tenant-modal");
    expect(tenantDialog.tagName).toBe("DIALOG");
    expect(tenantDialog).toHaveAttribute("open");
    await user.click(screen.getByTestId("create-tenant-modal-close"));
    expect(screen.queryByTestId("create-tenant-modal")).not.toBeInTheDocument();
    tView.unmount();

    // 2. AppsPage -> register-app-modal
    const aView = render(<AppsPage locale="vi" currentUser={CURRENT_USER} />);
    await waitFor(() => expect(screen.getByTestId("open-register-app-btn")).toBeEnabled());
    await user.click(screen.getByTestId("open-register-app-btn"));
    const appDialog = screen.getByTestId("register-app-modal");
    expect(appDialog.tagName).toBe("DIALOG");
    expect(appDialog).toHaveAttribute("open");
    await user.click(screen.getByTestId("register-app-modal-close"));
    expect(screen.queryByTestId("register-app-modal")).not.toBeInTheDocument();
    aView.unmount();

    // 3. UsersPage -> create-local-user-modal
    const uView = render(<UsersPage locale="vi" currentUser={CURRENT_USER} />);
    await waitFor(() => expect(screen.getByTestId("open-create-local-user-btn")).toBeEnabled());
    await user.click(screen.getByTestId("open-create-local-user-btn"));
    const userDialog = screen.getByTestId("create-local-user-modal");
    expect(userDialog.tagName).toBe("DIALOG");
    expect(userDialog).toHaveAttribute("open");
    await user.click(screen.getByTestId("create-local-user-modal-close"));
    expect(screen.queryByTestId("create-local-user-modal")).not.toBeInTheDocument();
    uView.unmount();
  });

  it("TenantsPage creates a unit with only Display Name (auto-generating Unit ID on server)", async () => {
    const createdTenant: TenantResponse = {
      ...SAMPLE_TENANT,
      id: "99999999-9999-9999-9999-999999999999",
      slug: "dv-1001",
      displayName: "Chi nhánh Đà Nẵng"
    };

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith("/api/v1/admin/tenants") && init?.method === "POST") {
        return Promise.resolve(jsonResponse(createdTenant, 201));
      }
      if (url.endsWith("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<TenantsPage locale="vi" />);

    await waitFor(() => expect(screen.getByTestId("open-create-tenant-btn")).toBeEnabled());
    await user.click(screen.getByTestId("open-create-tenant-btn"));

    const modal = screen.getByTestId("create-tenant-modal");
    await user.type(within(modal).getByLabelText(/Tên đơn vị/i), "Chi nhánh Đà Nẵng");
    await user.type(within(modal).getByLabelText(/Tên đăng nhập quản trị/i), "admin.dn");
    await user.type(within(modal).getByLabelText(/Email quản trị/i), "admin.dn@qtsgroup.vn");
    await user.click(within(modal).getByRole("button", { name: /Gửi yêu cầu/i }));

    await waitFor(() => {
      const postCall = fetchMock.mock.calls.find(
        ([url, init]) => String(url).endsWith("/api/v1/admin/tenants") && init?.method === "POST"
      );
      expect(postCall).toBeDefined();
      const body = JSON.parse(String(postCall?.[1]?.body));
      expect(body.displayName).toBe("Chi nhánh Đà Nẵng");
      expect(body.initialAdminUsername).toBe("admin.dn");
      expect(body.initialAdminEmail).toBe("admin.dn@qtsgroup.vn");
      expect(body.slug).toBeUndefined();
    });
  });

  it("UsersPage enforces QSystem HRM authoritative mode (hides local create/edit) and triggers manual HRM sync", async () => {
    const hrmStatus = {
      authoritativeOnly: true,
      qsystemEnabled: true,
      tenantSlug: "cty-b",
      reconcileIntervalMs: 300000,
      running: false,
      lastSyncAt: "2026-12-27T00:00:00Z",
      lastSyncTrigger: "SCHEDULED",
      lastSyncOutcome: "SUCCESS",
      lastStats: {
        totalHrmUsers: 2,
        created: 0,
        updated: 0,
        disabled: 0,
        enabled: 0,
        unchanged: 2,
        linked: 0,
        failed: 0
      },
      lastError: null
    };

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/hrm/status")) {
        return Promise.resolve(jsonResponse(hrmStatus));
      }
      if (url.includes("/api/v1/admin/hrm/sync") && init?.method === "POST") {
        return Promise.resolve(
          jsonResponse({
            ...hrmStatus,
            lastSyncTrigger: "MANUAL",
            lastStats: { ...hrmStatus.lastStats, created: 1, updated: 1 }
          })
        );
      }
      if (url.includes("/api/v1/admin/users")) {
        return Promise.resolve(jsonResponse(SAMPLE_USERS));
      }
      if (url.includes("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<UsersPage locale="vi" currentUser={CURRENT_USER} />);

    await waitFor(() => {
      expect(screen.getByTestId("hrm-authoritative-banner")).toBeInTheDocument();
    });

    expect(screen.queryByTestId("open-create-local-user-btn")).not.toBeInTheDocument();
    expect(screen.queryByTestId("edit-profile-btn-EXT-009")).not.toBeInTheDocument();

    const syncBtn = screen.getByTestId("sync-hrm-now-btn");
    expect(syncBtn).toBeEnabled();
    await user.click(syncBtn);

    await waitFor(() => {
      const postSync = fetchMock.mock.calls.find(
        ([url, init]) => String(url).includes("/api/v1/admin/hrm/sync") && init?.method === "POST"
      );
      expect(postSync).toBeDefined();
      expect(screen.getByText(/tạo mới: 1, cập nhật: 1/i)).toBeInTheDocument();
    });
  });

  it("TenantsPage configures dedicated QSystem Silo HRM URL and displays one-time HMAC secret", async () => {
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      if (url.endsWith("/api/v1/admin/hrm/configs")) {
        return Promise.resolve(jsonResponse([]));
      }
      if (url.includes(`/api/v1/admin/hrm/configs/${TENANT_ID}`) && init?.method === "PUT") {
        return Promise.resolve(
          jsonResponse({
            config: {
              id: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
              tenantId: TENANT_ID,
              tenantSlug: SAMPLE_TENANT.slug,
              tenantDisplayName: SAMPLE_TENANT.displayName,
              provider: "QSYSTEM",
              baseUrl: "http://qsystem-acme-vn-api:3001",
              externalTenantSlug: SAMPLE_TENANT.slug,
              hmacSecretPath: `sso/tenants/${SAMPLE_TENANT.slug}/hrm-hmac`,
              enabled: true,
              reconcileIntervalSeconds: 300,
              running: false,
              lastSyncAt: null,
              lastSyncTrigger: null,
              lastSyncOutcome: "NEVER",
              lastStats: null,
              lastError: null
            },
            oneTimeHmacSecret: "silo-hmac-secret-once-abcdef123456"
          })
        );
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<TenantsPage locale="vi" />);

    await waitFor(() => {
      expect(screen.getByTestId("config-hrm-btn-acme-vn")).toBeEnabled();
    });
    await user.click(screen.getByTestId("config-hrm-btn-acme-vn"));

    const modal = screen.getByTestId("tenant-hrm-config-modal");
    const urlInput = within(modal).getByTestId("hrm-base-url-input") as HTMLInputElement;
    expect(urlInput.value).toBe("http://qsystem-acme-vn-api:3001");

    await user.click(within(modal).getByTestId("save-hrm-config-btn"));

    await waitFor(() => {
      expect(screen.getByTestId("hrm-one-time-secret-panel")).toBeInTheDocument();
      expect(screen.getByTestId("hrm-one-time-secret-value")).toHaveTextContent(
        "silo-hmac-secret-once-abcdef123456"
      );
    });
  });

  it("GovernancePage visualizes SINGLE_APP_OWNER and switches to MULTI_APP_DELEGATED when 2nd product enabled", async () => {
    const sampleCatalog = [
      {
        productCode: "qsystem",
        displayName: "QSystem ERP",
        description: "ERP",
        active: true,
        updatedAt: "2026-12-27T00:00:00Z",
        modules: [
          {
            code: "qhrm",
            name: "QHRM",
            core: true,
            features: [{ code: "qhrm.directory", name: "Core Directory" }]
          }
        ]
      },
      {
        productCode: "qpos",
        displayName: "QPOS",
        description: "POS",
        active: true,
        updatedAt: "2026-12-27T00:00:00Z",
        modules: [
          {
            code: "pos_sales",
            name: "POS Sales",
            core: true,
            features: [{ code: "pos_sales.checkout", name: "Checkout" }]
          }
        ]
      }
    ];

    const singleAppOverview = {
      tenantId: TENANT_ID,
      tenantSlug: SAMPLE_TENANT.slug,
      tenantDisplayName: SAMPLE_TENANT.displayName,
      governanceMode: "SINGLE_APP_OWNER",
      activeProductCount: 1,
      canDelegateAppAdmins: false,
      companyOwner: {
        bindingId: "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
        identityId: "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
        employeeCode: "OWNER-001",
        issuer: "https://sso.company.vn/realms/acme-vn",
        subject: "owner-sub-1",
        email: "owner@acme.vn",
        fullName: "Nguyen Chu DN",
        primaryOwner: true
      },
      entitlements: [
        {
          productCode: "qsystem",
          displayName: "QSystem ERP",
          enabled: true,
          enabledModules: ["qhrm"],
          enabledFeatures: ["qhrm.directory"],
          appAdmins: [
            {
              identityId: "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
              employeeCode: "OWNER-001",
              issuer: "https://sso.company.vn/realms/acme-vn",
              subject: "owner-sub-1",
              email: "owner@acme.vn",
              fullName: "Nguyen Chu DN",
              autoInherited: false,
              implicitSingleAppOwner: true
            }
          ],
          version: 1,
          updatedAt: "2026-12-27T00:00:00Z"
        }
      ],
      employees: [
        {
          identityId: "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
          employeeCode: "OWNER-001",
          issuer: "https://sso.company.vn/realms/acme-vn",
          subject: "owner-sub-1",
          email: "owner@acme.vn",
          fullName: "Nguyen Chu DN",
          status: "ACTIVE",
          companyOwner: true,
          adminOfProducts: ["qsystem"],
          grants: []
        }
      ]
    };

    const multiAppOverview = {
      ...singleAppOverview,
      governanceMode: "MULTI_APP_DELEGATED",
      activeProductCount: 2,
      canDelegateAppAdmins: true,
      entitlements: [
        {
          ...singleAppOverview.entitlements[0],
          appAdmins: [
            {
              ...singleAppOverview.entitlements[0].appAdmins[0],
              autoInherited: true,
              implicitSingleAppOwner: false
            }
          ]
        },
        {
          productCode: "qpos",
          displayName: "QPOS",
          enabled: true,
          enabledModules: ["pos_sales"],
          enabledFeatures: ["pos_sales.checkout"],
          appAdmins: [],
          version: 1,
          updatedAt: "2026-12-27T00:00:00Z"
        }
      ]
    };

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith("/api/v1/admin/entitlements/catalog")) {
        return Promise.resolve(jsonResponse(sampleCatalog));
      }
      if (url.endsWith("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      if (url.endsWith(`/api/v1/admin/entitlements/tenants/${TENANT_ID}`)) {
        return Promise.resolve(jsonResponse(singleAppOverview));
      }
      if (url.endsWith(`/api/v1/admin/entitlements/tenants/${TENANT_ID}/products/qpos`) && init?.method === "PUT") {
        return Promise.resolve(jsonResponse(multiAppOverview));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<GovernancePage locale="vi" currentUser={CURRENT_USER} />);

    await waitFor(() => {
      expect(screen.getByTestId("governance-mode-badge")).toHaveTextContent(/Chế độ 1 phần mềm/i);
    });
    expect(screen.queryByTestId("delegate-admins-qsystem")).not.toBeInTheDocument();

    // Global Admin enables 2nd software (qpos)
    await user.click(screen.getByTestId("configure-entitlement-qpos"));
    const modal = screen.getByTestId("configure-entitlement-modal");
    await user.click(within(modal).getByTestId("save-entitlement-btn"));

    await waitFor(() => {
      expect(screen.getByTestId("governance-mode-badge")).toHaveTextContent(/Chế độ Đa phần mềm/i);
      expect(screen.getByTestId("delegate-admins-qsystem")).toBeEnabled();
      expect(screen.getByTestId("delegate-admins-qpos")).toBeEnabled();
    });
  });

  it("App routes corporate email via Email Domain Discovery and renders WorkspaceLauncherPage for EMPLOYEE persona without Global Admin tabs", async () => {
    const originalLocation = window.location;
    const assignSpy = vi.fn();
    Object.defineProperty(window, "location", {
      configurable: true,
      value: {
        ...originalLocation,
        assign: assignSpy,
        search: "",
        hash: ""
      }
    });

    try {
      // 1. Unauthenticated login with corporate email triggers POST /api/v1/auth/discover -> redirects to tenant realm
      const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.endsWith("/api/v1/auth/me")) {
          return Promise.resolve(jsonResponse({ error: "UNAUTHORIZED" }, 401));
        }
        if (url.endsWith("/api/v1/auth/discover") && init?.method === "POST") {
          const body = JSON.parse(String(init.body));
          if (body.email === "alice@corp-x.vn") {
            return Promise.resolve(
              jsonResponse({
                matched: true,
                tenantSlug: "corp-x",
                displayName: "Corp X",
                logoUrl: null,
                primaryColor: null
              })
            );
          }
          return Promise.resolve(jsonResponse({ matched: false, tenantSlug: null, displayName: null, logoUrl: null, primaryColor: null }));
        }
        return Promise.resolve(jsonResponse([]));
      });
      vi.stubGlobal("fetch", fetchMock);

      const user = userEvent.setup();
      const unauthView = render(<App />);
      await waitFor(() => expect(screen.getByTestId("login-company-id-input")).toBeInTheDocument());

      // Public email shows helpful prompt without redirecting
      await user.type(screen.getByTestId("login-company-id-input"), "alice@gmail.com");
      await user.click(screen.getByTestId("login-platform-btn"));
      await waitFor(() => expect(screen.getByTestId("email-discovery-notice")).toBeInTheDocument());
      expect(assignSpy).not.toHaveBeenCalled();

      // Corporate email in Row 1 auto-discovers corp-x, moves email to Row 2, and prompts inline for password (NEVER redirects to Keycloak login.ftl!)
      await user.clear(screen.getByTestId("login-company-id-input"));
      await user.type(screen.getByTestId("login-company-id-input"), "alice@corp-x.vn");
      await user.click(screen.getByTestId("login-platform-btn"));
      await waitFor(() => {
        expect(screen.getByTestId("login-company-id-input")).toHaveValue("corp-x");
        expect(screen.getByTestId("login-email-input")).toHaveValue("alice@corp-x.vn");
        expect(screen.getByTestId("email-discovery-notice")).toHaveTextContent(/Vui lòng nhập mật khẩu/i);
      });
      expect(assignSpy).not.toHaveBeenCalled();
      unauthView.unmount();

      // 2. Authenticated EMPLOYEE lands on WorkspaceLauncherPage with 1-click app card and ZERO Global Admin tabs
      const empFetch = vi.fn().mockImplementation((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.endsWith("/api/v1/auth/me")) {
          return Promise.resolve(
            jsonResponse({
              issuer: "https://sso.qtsgroup.vn/realms/corp-x",
              subject: "emp-sub-1",
              email: "alice@corp-x.vn",
              role: null,
              tenantId: TENANT_ID,
              authTime: "2026-12-27T00:00:00Z",
              global: false,
              persona: "EMPLOYEE",
              companyOwner: false,
              tenantSlug: "corp-x",
              tenantDisplayName: "Corp X",
              logoUrl: null,
              primaryColor: null,
              appAdminProducts: [],
              entitledApps: [
                {
                  productCode: "qsystem",
                  displayName: "QSystem ERP",
                  launchUrl: "https://qsystem.is-local.org",
                  appRole: "EMPLOYEE",
                  appAdmin: false,
                  effectiveModules: ["qtask", "qhrm"],
                  effectiveFeatures: ["qtask.tasks"]
                }
              ],
              accountConsoleUrl: "https://sso.qtsgroup.vn/realms/corp-x/account"
            })
          );
        }
        return Promise.resolve(jsonResponse([]));
      });
      vi.stubGlobal("fetch", empFetch);

      render(<App />);
      await waitFor(() => expect(screen.getByTestId("workspace-launcher-page")).toBeInTheDocument());
      expect(screen.getByTestId("launcher-card-qsystem")).toBeInTheDocument();
      expect(screen.getByTestId("self-service-security-link")).toHaveAttribute(
        "href",
        "https://sso.qtsgroup.vn/realms/corp-x/account"
      );
      expect(screen.queryByTestId("nav-tenants")).not.toBeInTheDocument();
      expect(screen.queryByTestId("nav-audit")).not.toBeInTheDocument();
    } finally {
      Object.defineProperty(window, "location", {
        configurable: true,
        value: originalLocation
      });
    }
  });

  it("AuditDlqPage allows retrying PUBLISHED events with DLQ deliveries and sends pagination params", async () => {
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/admin/outbox/evt-dlq-1/retry") && init?.method === "POST") {
        return Promise.resolve(jsonResponse({ id: "o1", eventId: "evt-dlq-1", status: "PENDING" }));
      }
      if (url.includes("/api/v1/admin/outbox")) {
        return Promise.resolve(
          jsonResponse([
            {
              id: "o1",
              eventId: "evt-dlq-1",
              tenantId: TENANT_ID,
              tenantSlug: "acme-vn",
              issuer: "https://sso.qtsgroup.vn/realms/acme-vn",
              subject: "sub-1",
              eventType: "USER_UPDATED",
              eventVersion: 3,
              payloadJson: "{}",
              status: "PUBLISHED",
              attempts: 1,
              nextRetryAt: null,
              createdAt: "2026-12-27T04:00:00Z",
              updatedAt: "2026-12-27T04:00:00Z",
              deliveries: [
                {
                  id: "d1",
                  eventId: "evt-dlq-1",
                  applicationId: "app-1",
                  status: "DLQ",
                  ackedAt: null,
                  attempts: 5,
                  createdAt: "2026-12-27T04:00:00Z",
                  updatedAt: "2026-12-27T04:01:00Z"
                }
              ]
            }
          ])
        );
      }
      if (url.includes("/api/v1/admin/audit-logs")) {
        return Promise.resolve(jsonResponse([]));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<AuditDlqPage locale="vi" />);

    const retryBtn = await screen.findByTestId("retry-outbox-btn-evt-dlq-1");
    expect(retryBtn).toBeEnabled();
    expect(
      fetchMock.mock.calls.some(([u]) => String(u).includes("/api/v1/admin/outbox") && String(u).includes("limit=50"))
    ).toBe(true);

    await user.click(retryBtn);
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(
          ([u, init]) => String(u).includes("/api/v1/admin/outbox/evt-dlq-1/retry") && init?.method === "POST"
        )
      ).toBe(true);
    });
  });

  it("TenantsPage opens Silo Control Plane dialog (closedby=any), bootstraps blueprint, probes health & pushes entitlements", async () => {
    const siloView = {
      id: "silo-1",
      tenantId: TENANT_ID,
      tenantSlug: SAMPLE_TENANT.slug,
      productCode: "qsystem",
      publicDomain: "acme-vn.qsystem.vn",
      apiBaseUrl: "http://qsystem-acme-vn-api:3001",
      oidcClientId: "acme-vn-qsystem-prod",
      oidcAppId: null,
      status: "ACTIVE",
      healthStatus: "HEALTHY",
      lastProbeAt: "2026-12-27T04:00:00Z",
      lastProbeLatencyMs: 22,
      lastProbeSummary: "OK (22ms) · mode=SINGLE_APP_OWNER",
      lastPushAt: null,
      lastPushStatus: null,
      updatedAt: "2026-12-27T04:00:00Z"
    };

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      if (url.endsWith("/api/v1/admin/hrm/configs")) {
        return Promise.resolve(jsonResponse([]));
      }
      if (url.endsWith("/api/v1/admin/silos")) {
        return Promise.resolve(jsonResponse([siloView]));
      }
      if (url.includes(`/api/v1/admin/tenants/${TENANT_ID}/silo/bootstrap`) && init?.method === "POST") {
        return Promise.resolve(
          jsonResponse({
            deployment: siloView,
            provisionCommand: "./infra/silo/provision-silo.sh acme-vn acme-vn.qsystem.vn --register-caddy",
            oneTimeHmacSecret: "silo-wave2-hmac-secret-999",
            hmacSecretPath: "sso/tenants/acme-vn/hrm-hmac"
          })
        );
      }
      if (url.includes(`/api/v1/admin/tenants/${TENANT_ID}/silo/probe`) && init?.method === "POST") {
        return Promise.resolve(jsonResponse({ ...siloView, lastProbeLatencyMs: 14 }));
      }
      if (url.includes(`/api/v1/admin/tenants/${TENANT_ID}/silo/push-entitlements`) && init?.method === "POST") {
        return Promise.resolve(
          jsonResponse({ pushed: true, tenantSlug: "acme-vn", pushedAt: "2026-12-27T04:05:00Z", detail: "OK" })
        );
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<TenantsPage locale="vi" />);

    const siloBtn = await screen.findByTestId("silo-control-btn-acme-vn");
    await user.click(siloBtn);

    const modal = screen.getByTestId("silo-control-modal");
    expect(modal).toHaveAttribute("closedby", "any");

    await user.click(within(modal).getByTestId("silo-bootstrap-submit-btn"));
    await waitFor(() => {
      expect(screen.getByTestId("silo-bootstrap-blueprint")).toHaveTextContent("provision-silo.sh acme-vn");
      expect(screen.getByTestId("silo-bootstrap-blueprint")).toHaveTextContent("silo-wave2-hmac-secret-999");
    });

    await user.click(within(modal).getByTestId("silo-push-now-btn"));
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(
          ([u, init]) => String(u).includes("/silo/push-entitlements") && init?.method === "POST"
        )
      ).toBe(true);
    });
  });

  it("App renders thumb-zone mobile bottom tab bar and opens native bottom sheet menu (closedby=any) from Menu trigger", async () => {
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/api/v1/auth/me")) {
        return Promise.resolve(jsonResponse(CURRENT_USER));
      }
      if (url.includes("/api/v1/admin/dashboard/summary")) {
        return Promise.resolve(jsonResponse(SAMPLE_SUMMARY));
      }
      if (url.includes("/api/v1/admin/tenants")) {
        return Promise.resolve(jsonResponse([SAMPLE_TENANT]));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<App />);

    const bottomNav = await screen.findByTestId("mobile-bottom-nav");
    expect(within(bottomNav).getByTestId("mobile-tab-dashboard")).toHaveAttribute("aria-current", "page");
    expect(within(bottomNav).getByTestId("mobile-tab-tenants")).toBeInTheDocument();
    expect(within(bottomNav).getByTestId("mobile-tab-users")).toBeInTheDocument();
    expect(within(bottomNav).getByTestId("mobile-tab-approvals")).toBeInTheDocument();
    expect(within(bottomNav).queryByTestId("mobile-tab-governance")).not.toBeInTheDocument();

    // Navigate via thumb-zone tab
    await user.click(within(bottomNav).getByTestId("mobile-tab-tenants"));
    expect(window.location.hash).toBe("#/tenants");
    expect(within(bottomNav).getByTestId("mobile-tab-tenants")).toHaveAttribute("aria-current", "page");

    // Open mobile bottom sheet via labeled Menu tab
    await user.click(within(bottomNav).getByTestId("mobile-tab-more"));
    const sheet = await screen.findByTestId("mobile-menu-sheet");
    expect(sheet).toHaveAttribute("closedby", "any");
    expect(within(sheet).getByRole("button", { name: /Tối|Dark/i })).toBeInTheDocument();
    expect(within(sheet).getByRole("button", { name: /Đăng xuất|Sign out/i })).toBeInTheDocument();

    // Close via explicit Close button and reopen reliably
    await user.click(within(sheet).getByTestId("mobile-menu-sheet-close"));
    await waitFor(() => {
      expect(screen.queryByTestId("mobile-menu-sheet")).not.toBeInTheDocument();
    });

    await user.click(within(bottomNav).getByTestId("mobile-tab-more"));
    const reopenedSheet = await screen.findByTestId("mobile-menu-sheet");
    expect(reopenedSheet).toBeInTheDocument();

    // Clicking a destination inside the sheet navigates and closes the sheet
    await user.click(within(reopenedSheet).getByRole("link", { name: /Nhật ký|Audit/i }));
    expect(window.location.hash).toBe("#/audit");
    await waitFor(() => {
      expect(screen.queryByTestId("mobile-menu-sheet")).not.toBeInTheDocument();
    });
  });

  it("App renders public Trust Center at /trust anonymously and native SecurityCenterPage at #/security", async () => {
    window.history.replaceState(null, "", "/trust");
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes("/api/v1/public/trust-status")) {
        return Promise.resolve(
          jsonResponse({
            overallStatus: "OPERATIONAL",
            checkedAt: "2026-12-27T10:00:00Z",
            uptimeTarget: "99.9%",
            platformVersion: "QTS Identity Enterprise v2.4",
            activeTenants: 4,
            activeApps: 8,
            services: [
              { code: "postgres", name: "Primary Identity Database", status: "OPERATIONAL", latencyMs: 3, detail: "OK" },
              { code: "keycloak", name: "OIDC Identity Engine", status: "OPERATIONAL", latencyMs: 12, detail: "OK" }
            ],
            controls: [
              { code: "OIDC_PKCE", title: "OIDC + PKCE (S256)", status: "ACTIVE", description: "PKCE enforced" }
            ]
          })
        );
      }
      if (url.includes("/api/v1/auth/me")) {
        return Promise.resolve(jsonResponse(CURRENT_USER));
      }
      if (url.includes("/api/v1/auth/security/overview")) {
        return Promise.resolve(
          jsonResponse({
            accountLabel: "maker@company.vn",
            persona: "GLOBAL_ADMIN",
            realmSlug: "platform",
            mfaPolicy: "RISK_BASED",
            mfaRequiredForRole: true,
            hasTotp: false,
            hasPasskey: true,
            securityScore: 100,
            keycloakSynced: true,
            sessions: [
              {
                id: "sess-1",
                ipAddress: "10.0.0.5",
                startedAt: "2026-12-27T09:00:00Z",
                lastAccessAt: "2026-12-27T10:00:00Z",
                clients: ["admin-portal"]
              }
            ],
            credentials: [{ id: "c1", type: "webauthn-passwordless", label: "iPhone FaceID", createdAt: "2026-12-27T08:00:00Z" }],
            enrollPasskeyUrl: "https://sso.company.vn/realms/platform/account/#/security/signingin",
            enrollTotpUrl: "https://sso.company.vn/realms/platform/account/#/security/signingin",
            accountConsoleUrl: "https://sso.company.vn/realms/platform/account/#/security/signingin"
          })
        );
      }
      if (url.includes("/api/v1/auth/security/sessions/sess-1") && init?.method === "DELETE") {
        return Promise.resolve(jsonResponse({ revoked: true, sessionId: "sess-1" }));
      }
      if (url.includes("/api/v1/admin/dashboard/summary")) {
        return Promise.resolve(jsonResponse({ ...SAMPLE_SUMMARY, securityHealthScore: 95, mfaEnforcedTenants: 4, brandedTenants: 2 }));
      }
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<App />);

    const trustPage = await screen.findByTestId("public-trust-page");
    expect(within(trustPage).getByTestId("trust-service-postgres")).toBeInTheDocument();
    expect(within(trustPage).getByText("99.9%")).toBeInTheDocument();

    // Return to portal and open native Security Center
    await user.click(within(trustPage).getByTestId("trust-back-portal-btn"));
    const secNav = await screen.findByTestId("nav-security");
    await user.click(secNav);

    const secPage = await screen.findByTestId("security-center-page");
    expect(within(secPage).getByTestId("personal-security-score")).toHaveTextContent("100/100");
    await user.click(within(secPage).getByTestId("revoke-session-sess-1"));
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(
          ([u, init]) => String(u).includes("/api/v1/auth/security/sessions/sess-1") && init?.method === "DELETE"
        )
      ).toBe(true);
    });
  });
});
