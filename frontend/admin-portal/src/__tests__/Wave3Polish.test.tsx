import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient, ApiError } from "../api/client";
import { App, REMEMBERED_COMPANY_ID_KEY } from "../App";
import { ActionMenu, computePopoverCoords } from "../components/ui/ActionMenu";
import { InspectorSheet } from "../components/ui/InspectorSheet";
import { QuickHelpDialog } from "../components/ui/QuickHelpDialog";
import { SelectMenu } from "../components/ui/SelectMenu";
import { UnitBrandingMfaTab } from "../features/units/UnitBrandingMfaTab";
import { SecurityCenterPage } from "../pages/SecurityCenterPage";

vi.mock("../api/client", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/client")>();
  return {
    ...actual,
    apiClient: {
      ...actual.apiClient,
      getMe: vi.fn(),
      listPublicTenants: vi.fn(),
      discoverByEmail: vi.fn(),
      updateTenantMfaPolicy: vi.fn(),
      getSecurityOverview: vi.fn(),
      getPushConfig: vi.fn(),
      disableOwnTotp: vi.fn(),
      removeOwnMfaCredential: vi.fn(),
      onStepUpRequired: vi.fn(() => () => {})
    }
  };
});

const mockedClient = vi.mocked(apiClient);

describe("Wave 3 Polish — A01 Sign-in Discovery & A09 Task-Based Help", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    window.localStorage.clear();
    window.history.replaceState(null, "", "/");
  });

  it("A01 hides remembered-unit clutter, clears unit cleanly in one click, and supports custom unit picker dropdown", async () => {
    window.localStorage.setItem(REMEMBERED_COMPANY_ID_KEY, "qts");
    mockedClient.getMe.mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    mockedClient.listPublicTenants.mockResolvedValue([
      { id: "t-qts", unitCode: "qts", displayName: "QTS Group" },
      { id: "t-cty", unitCode: "cty-b", displayName: "Công ty B" }
    ]);

    render(<App />);

    await waitFor(() => {
      expect(screen.getByTestId("login-view")).toBeInTheDocument();
    });

    // Verified unit -> inline pill & CTA says "Đăng nhập vào QTS Group", with NO "Đang dùng đơn vị đã nhớ" text
    await waitFor(() => {
      expect(screen.getByTestId("login-platform-btn")).toHaveTextContent("Đăng nhập vào QTS Group");
    });
    expect(screen.getByTestId("verified-unit-pill")).toHaveTextContent("QTS Group");
    expect(screen.queryByText(/Đang dùng đơn vị đã nhớ/i)).not.toBeInTheDocument();
    expect(screen.queryByTestId("forget-company-id-btn")).not.toBeInTheDocument();

    // All personas including Superadmin share the same 3-row login screen (no separate admin link)
    expect(screen.queryByTestId("platform-admin-login-link")).not.toBeInTheDocument();
    expect(screen.getByTestId("login-email-input")).toBeInTheDocument();
    expect(screen.getByTestId("login-password-input")).toBeInTheDocument();

    // One-click inline clear button wipes both input and remembered localStorage, and opens unit picker
    fireEvent.click(screen.getByTestId("clear-company-id-btn"));
    expect((screen.getByTestId("login-company-id-input") as HTMLInputElement).value).toBe("");
    expect(window.localStorage.getItem(REMEMBERED_COMPANY_ID_KEY)).toBeNull();
    expect(screen.getByTestId("login-platform-btn")).toHaveTextContent(/^Đăng nhập$/);
    expect(screen.getByTestId("unit-picker-popover")).toBeInTheDocument();

    // Picking a unit from the custom dropdown fills Row 1 and focuses Email
    fireEvent.click(screen.getByTestId("unit-option-cty-b"));
    expect((screen.getByTestId("login-company-id-input") as HTMLInputElement).value).toBe("cty-b");
    expect(screen.getByTestId("login-platform-btn")).toHaveTextContent("Đăng nhập vào Công ty B");
    expect(document.activeElement).toBe(screen.getByTestId("login-email-input"));
  });

  it("A09 QuickHelpDialog presents task-based guidance without meta copy", () => {
    render(
      <QuickHelpDialog
        open
        section="approvals"
        sectionLabel="Phê duyệt"
        locale="vi"
        onClose={() => {}}
        onOpenTrust={() => {}}
      />
    );
    expect(screen.getByText(/Duyệt hoặc từ chối yêu cầu/i)).toBeInTheDocument();
    expect(screen.getByText(/Hủy yêu cầu bạn lỡ gửi nhầm/i)).toBeInTheDocument();
    expect(screen.queryByText(/Giải thích ngắn gọn bằng ngôn ngữ dễ hiểu/i)).not.toBeInTheDocument();
  });

  it("ActionMenu renders menu via document.body portal and flips upward near bottom viewport edge", () => {
    const onSelect = vi.fn();
    const { container } = render(
      <div className="wm-table-region">
        <ActionMenu
          ariaLabel="Thao tác cho QTS"
          items={[
            { id: "edit", label: "Sửa tên", onSelect },
            { id: "delete", label: "Xóa đơn vị", danger: true, onSelect: vi.fn() }
          ]}
        />
      </div>
    );

    fireEvent.click(screen.getByRole("button", { name: "Thao tác cho QTS" }));
    const menu = screen.getByRole("menu", { name: "Thao tác cho QTS" });
    // Portaled to document.body so table overflow NEVER clips or forces scrolling
    expect(menu.parentElement).toBe(document.body);
    expect(container.contains(menu)).toBe(false);

    fireEvent.click(screen.getByRole("menuitem", { name: "Sửa tên" }));
    expect(onSelect).toHaveBeenCalledTimes(1);

    // Pure geometry check: flips upward when near bottom of viewport
    const bottomCoords = computePopoverCoords(
      { top: 760, bottom: 792, left: 1100, right: 1140 },
      { width: 220, height: 180 },
      { width: 1440, height: 820 }
    );
    expect(bottomCoords.placement).toBe("top");
    expect(bottomCoords.top).toBeLessThan(760);

    const topCoords = computePopoverCoords(
      { top: 120, bottom: 152, left: 1100, right: 1140 },
      { width: 220, height: 180 },
      { width: 1440, height: 820 }
    );
    expect(topCoords.placement).toBe("bottom");
    expect(topCoords.top).toBe(158);
  });

  it("InspectorSheet portals to document.body and locks body scroll so .wm-enter transforms NEVER trap its backdrop", () => {
    const { container, unmount } = render(
      <div className="wm-enter">
        <InspectorSheet open title="Phân quyền ứng dụng" onClose={() => {}}>
          <div>Content</div>
        </InspectorSheet>
      </div>
    );

    const dialog = screen.getByRole("dialog", { name: "Phân quyền ứng dụng" });
    expect(dialog.parentElement).toBe(document.body);
    expect(container.contains(dialog)).toBe(false);
    expect(document.body.style.overflow).toBe("hidden");

    unmount();
    expect(document.body.style.overflow).toBe("");
  });

  it("SelectMenu renders custom floating listbox via portal, supports click & keyboard selection, and portals inside <dialog> when hosted in a modal", () => {
    const onChange = vi.fn();
    render(
      <SelectMenu
        ariaLabel="Vai trò trong phần mềm"
        value="EMPLOYEE"
        onChange={onChange}
        options={[
          { value: "EMPLOYEE", label: "Nhân viên" },
          { value: "MANAGER", label: "Quản lý" },
          { value: "DIRECTOR", label: "Giám đốc" }
        ]}
      />
    );

    const trigger = screen.getByRole("combobox", { name: "Vai trò trong phần mềm" });
    expect(trigger).toHaveTextContent("Nhân viên");

    fireEvent.click(trigger);
    const listbox = screen.getByRole("listbox", { name: "Vai trò trong phần mềm" });
    expect(listbox.parentElement).toBe(document.body);

    const directorOption = screen.getByRole("option", { name: "Giám đốc" });
    fireEvent.click(directorOption);
    expect(onChange).toHaveBeenCalledWith("DIRECTOR");
    expect(screen.queryByRole("listbox")).not.toBeInTheDocument();

    // Inside a native <dialog>, SelectMenu portals into the <dialog> Top Layer
    const { container } = render(
      <dialog open>
        <SelectMenu
          ariaLabel="Đơn vị modal"
          value="qts"
          onChange={vi.fn()}
          options={[{ value: "qts", label: "QTS (qts)" }]}
        />
      </dialog>
    );
    fireEvent.click(screen.getByRole("combobox", { name: "Đơn vị modal" }));
    const dialogEl = container.querySelector("dialog");
    expect(screen.getByRole("listbox", { name: "Đơn vị modal" }).parentElement).toBe(dialogEl);
  });

  it("UnitBrandingMfaTab allows toggling MFA ON/OFF (DISABLED) and SecurityCenterPage allows turning off OTP", async () => {
    mockedClient.updateTenantMfaPolicy.mockResolvedValue({
      id: "t-qts",
      slug: "qts",
      displayName: "QTS",
      isolationMode: "LOGICAL_REALM",
      issuerUrl: null,
      keycloakEndpoint: null,
      vaultSecretPath: null,
      status: "ACTIVE",
      legalHold: false,
      version: 2,
      tombstoneAt: null,
      createdAt: "2026-12-01T00:00:00Z",
      updatedAt: "2026-12-31T00:00:00Z",
      mfaPolicy: "DISABLED"
    });

    const onRefresh = vi.fn().mockResolvedValue(undefined);
    const { unmount } = render(
      <UnitBrandingMfaTab
        locale="vi"
        overview={{
          tenantId: "t-qts",
          tenantSlug: "qts",
          tenantDisplayName: "QTS",
          governanceMode: "SINGLE_APP_OWNER",
          activeProductCount: 1,
          canDelegateAppAdmins: false,
          companyOwner: null,
          entitlements: [],
          employees: []
        }}
        tenantMeta={{
          id: "t-qts",
          slug: "qts",
          displayName: "QTS",
          isolationMode: "LOGICAL_REALM",
          issuerUrl: null,
          keycloakEndpoint: null,
          vaultSecretPath: null,
          status: "ACTIVE",
          legalHold: false,
          version: 1,
          tombstoneAt: null,
          createdAt: "2026-12-01T00:00:00Z",
          updatedAt: "2026-12-31T00:00:00Z",
          mfaPolicy: "RISK_BASED"
        }}
        onRefresh={onRefresh}
        onNotice={vi.fn()}
        onError={vi.fn()}
      />
    );

    const masterSwitch = screen.getByTestId("unit-mfa-master-toggle");
    expect(masterSwitch).toHaveAttribute("aria-checked", "true");
    fireEvent.click(masterSwitch);
    expect(masterSwitch).toHaveAttribute("aria-checked", "false");
    expect(screen.getByTestId("unit-mfa-disabled-banner")).toBeInTheDocument();

    fireEvent.click(screen.getByTestId("save-unit-mfa-btn"));
    await waitFor(() => {
      expect(mockedClient.updateTenantMfaPolicy).toHaveBeenCalledWith("t-qts", "DISABLED");
    });
    unmount();

    // Personal Security Center: toggle OTP OFF when allowed
    mockedClient.getSecurityOverview.mockResolvedValue({
      accountLabel: "hoabd@qtsgroup.vn",
      persona: "COMPANY_OWNER",
      realmSlug: "qts",
      mfaPolicy: "DISABLED",
      mfaRequiredForRole: false,
      hasTotp: true,
      hasPasskey: false,
      securityScore: 80,
      keycloakSynced: true,
      sessions: [],
      credentials: [{ id: "otp-1", type: "otp", label: "Google Authenticator", createdAt: "2026-12-30T00:00:00Z" }],
      enrollPasskeyUrl: "https://sso.qtsgroup.vn/realms/qts/account",
      enrollTotpUrl: "https://sso.qtsgroup.vn/realms/qts/account",
      accountConsoleUrl: "https://sso.qtsgroup.vn/realms/qts/account"
    });
    mockedClient.getPushConfig.mockResolvedValue({ vapidConfigured: false, vapidPublicKey: null, subscribedDevices: 0 });
    mockedClient.disableOwnTotp.mockResolvedValue({ disabled: true, removedCount: 1 });

    render(<SecurityCenterPage locale="vi" />);
    const otpSwitch = await screen.findByTestId("toggle-totp-switch");
    expect(otpSwitch).toHaveAttribute("aria-checked", "true");
    fireEvent.click(otpSwitch);

    fireEvent.click(await screen.findByRole("button", { name: "Tắt OTP" }));
    await waitFor(() => {
      expect(mockedClient.disableOwnTotp).toHaveBeenCalledTimes(1);
    });
  });
});
