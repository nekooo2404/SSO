import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, REMEMBERED_COMPANY_ID_KEY } from "../App";
import { ApiError, apiClient } from "../api/client";
import { extractKeycloakLoginAction, isSafeRealmSlug } from "../domain/directLogin";

describe("Unified 1-Page 3-Row SSO Login (Đơn vị · Email · Mật khẩu)", () => {
  beforeEach(() => {
    window.localStorage.clear();
    window.history.replaceState(null, "", "/");
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it("extractKeycloakLoginAction parses Keycloakify JSON and rejects cross-origin / non-realm URLs", () => {
    const html = `
      <script>
      const kcContext = {
        "loginAction": "https://sso.qtsgroup.vn/realms/qts/login-actions/authenticate?session_code=abc&execution=xyz&client_id=admin-portal"
      };
      </script>
    `;
    expect(extractKeycloakLoginAction(html, "https://sso.qtsgroup.vn")).toBe(
      "https://sso.qtsgroup.vn/realms/qts/login-actions/authenticate?session_code=abc&execution=xyz&client_id=admin-portal"
    );

    // Rejects cross-origin open redirect attempts
    const evilHtml = `const kcContext = { "loginAction": "https://evil.example/realms/qts/login-actions/authenticate" };`;
    expect(extractKeycloakLoginAction(evilHtml, "https://sso.qtsgroup.vn")).toBeNull();

    // Rejects non-/realms/ same-origin paths
    const wrongPathHtml = `const kcContext = { "loginAction": "https://sso.qtsgroup.vn/api/v1/admin/tenants" };`;
    expect(extractKeycloakLoginAction(wrongPathHtml, "https://sso.qtsgroup.vn")).toBeNull();

    expect(isSafeRealmSlug("qts")).toBe(true);
    expect(isSafeRealmSlug("cty-abc-01")).toBe(true);
    expect(isSafeRealmSlug("../evil")).toBe(false);
  });

  it("renders all 3 rows (Đơn vị, Email, Mật khẩu), toggles password visibility, and posts credentials directly to Keycloak loginAction", async () => {
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    vi.spyOn(apiClient, "listPublicTenants").mockResolvedValue([
      { id: "t-qts", unitCode: "qts", displayName: "QTS" }
    ]);

    const origin = window.location.origin;
    const expectedAction = `${origin}/realms/qts/login-actions/authenticate?session_code=s1&execution=e1&client_id=admin-portal`;

    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      url: `${origin}/realms/qts/protocol/openid-connect/auth?client_id=admin-portal`,
      text: async () => `const kcContext = { "loginAction": "${expectedAction}" };`
    });
    vi.stubGlobal("fetch", fetchMock);

    const submitSpy = vi.spyOn(HTMLFormElement.prototype, "submit").mockImplementation(() => {});

    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => {
      expect(screen.getByTestId("login-view")).toBeInTheDocument();
    });

    // All 3 rows are visible on the single login page
    const unitInput = screen.getByTestId("login-company-id-input");
    const emailInput = screen.getByTestId("login-email-input");
    const passwordInput = screen.getByTestId("login-password-input");

    expect(unitInput).toBeInTheDocument();
    expect(emailInput).toBeInTheDocument();
    expect(passwordInput).toBeInTheDocument();
    expect(passwordInput).toHaveAttribute("type", "password");

    // Toggle password visibility
    await user.click(screen.getByTestId("toggle-password-visibility-btn"));
    expect(passwordInput).toHaveAttribute("type", "text");
    await user.click(screen.getByTestId("toggle-password-visibility-btn"));
    expect(passwordInput).toHaveAttribute("type", "password");

    // Fill all 3 rows and click Đăng nhập
    await user.type(unitInput, "qts");
    await user.type(emailInput, "hoabd@qtsgroup.vn");
    await user.type(passwordInput, "SecretPass!2026");

    expect(screen.getByTestId("login-platform-btn")).toHaveTextContent("Đăng nhập vào QTS");
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      expect(submitSpy).toHaveBeenCalledTimes(1);
    });

    expect(fetchMock).toHaveBeenCalledWith(
      "/oauth2/authorization/qts",
      expect.objectContaining({ method: "GET", credentials: "include", redirect: "follow" })
    );
    expect(window.localStorage.getItem(REMEMBERED_COMPANY_ID_KEY)).toBe("qts");
    // Ensure password is NEVER persisted to localStorage
    expect(JSON.stringify(window.localStorage)).not.toContain("SecretPass!2026");

    const postedForm = document.body.querySelector(`form[action="${expectedAction}"]`) as HTMLFormElement | null;
    expect(postedForm).not.toBeNull();
    expect((postedForm?.querySelector('input[name="username"]') as HTMLInputElement)?.value).toBe("hoabd@qtsgroup.vn");
    expect((postedForm?.querySelector('input[name="password"]') as HTMLInputElement)?.value).toBe("SecretPass!2026");
  });

  it("shows clear inline error when unit does not exist (auth_error redirect)", async () => {
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    vi.spyOn(apiClient, "listPublicTenants").mockResolvedValue([]);

    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      url: `${window.location.origin}/?auth_error=1`,
      text: async () => "<html></html>"
    });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<App />);
    await waitFor(() => expect(screen.getByTestId("login-view")).toBeInTheDocument());

    await user.type(screen.getByTestId("login-company-id-input"), "unknown-unit");
    await user.type(screen.getByTestId("login-email-input"), "user@unknown.vn");
    await user.type(screen.getByTestId("login-password-input"), "Pass!123456");
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      expect(screen.getByTestId("email-discovery-notice")).toHaveTextContent(
        /Không tìm thấy đơn vị "unknown-unit"/i
      );
    });
  });

  it("auto-discovers tenant from Row 2 corporate email when Row 1 Unit is left blank", async () => {
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    vi.spyOn(apiClient, "listPublicTenants").mockResolvedValue([]);
    const discoverSpy = vi.spyOn(apiClient, "discoverByEmail").mockResolvedValue({
      matched: true,
      tenantSlug: "qts",
      displayName: "QTS",
      logoUrl: null,
      primaryColor: null
    });

    const origin = window.location.origin;
    const expectedAction = `${origin}/realms/qts/login-actions/authenticate?session_code=s2&execution=e2`;
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue({
        ok: true,
        status: 200,
        url: `${origin}/realms/qts/protocol/openid-connect/auth`,
        text: async () => `const kcContext = { "loginAction": "${expectedAction}" };`
      })
    );
    const submitSpy = vi.spyOn(HTMLFormElement.prototype, "submit").mockImplementation(() => {});

    const user = userEvent.setup();
    render(<App />);
    await waitFor(() => expect(screen.getByTestId("login-view")).toBeInTheDocument());

    await user.type(screen.getByTestId("login-email-input"), "hoabd@qtsgroup.vn");
    await user.type(screen.getByTestId("login-password-input"), "Pass!123456");
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      expect(discoverSpy).toHaveBeenCalledWith("hoabd@qtsgroup.vn");
      expect(submitSpy).toHaveBeenCalledTimes(1);
    });
  });

  it("routes Superadmin directly on the exact same 3-row form even when another unit is cached in Row 1", async () => {
    window.localStorage.setItem(REMEMBERED_COMPANY_ID_KEY, "qts");
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    vi.spyOn(apiClient, "listPublicTenants").mockResolvedValue([
      { id: "t-qts", unitCode: "qts", displayName: "QTS" }
    ]);

    const origin = window.location.origin;
    const expectedAction = `${origin}/realms/platform/login-actions/authenticate?session_code=sup1&execution=e1`;
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      url: `${origin}/realms/platform/protocol/openid-connect/auth`,
      text: async () => `const kcContext = { "loginAction": "${expectedAction}" };`
    });
    vi.stubGlobal("fetch", fetchMock);
    const submitSpy = vi.spyOn(HTMLFormElement.prototype, "submit").mockImplementation(() => {});

    const user = userEvent.setup();
    render(<App />);
    await waitFor(() => expect(screen.getByTestId("login-view")).toBeInTheDocument());

    // No separate Platform Admin link exists
    expect(screen.queryByTestId("platform-admin-login-link")).not.toBeInTheDocument();
    // Row 1 has cached "qts", Superadmin simply types "superadmin" + password in Rows 2 & 3
    expect(screen.getByTestId("login-company-id-input")).toHaveValue("qts");
    await user.type(screen.getByTestId("login-email-input"), "superadmin");
    await user.type(screen.getByTestId("login-password-input"), "SuperSecret!2026");

    expect(screen.getByTestId("login-platform-btn")).toHaveTextContent(/^Đăng nhập$/);
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      expect(submitSpy).toHaveBeenCalledTimes(1);
    });
    expect(fetchMock).toHaveBeenCalledWith(
      "/oauth2/authorization/platform",
      expect.objectContaining({ method: "GET", credentials: "include", redirect: "follow" })
    );
    const postedForm = document.body.querySelector(`form[action="${expectedAction}"]`) as HTMLFormElement | null;
    expect(postedForm).not.toBeNull();
    expect((postedForm?.querySelector('input[name="username"]') as HTMLInputElement)?.value).toBe("superadmin");
  });
});
