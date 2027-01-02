import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, REMEMBERED_COMPANY_ID_KEY } from "../App";
import { ApiError, apiClient } from "../api/client";
import {
  extractKeycloakErrorSummary,
  extractKeycloakLoginAction,
  extractKeycloakPageId,
  isSafeRealmSlug
} from "../domain/directLogin";

describe("Unified 1-Page 3-Row SSO Login (Đơn vị · Email · Mật khẩu)", () => {
  let assignSpy: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    window.localStorage.clear();
    window.history.replaceState(null, "", "/");
    assignSpy = vi.fn();
    Object.defineProperty(window, "location", {
      configurable: true,
      value: {
        ...window.location,
        origin: "http://localhost:3000",
        pathname: "/",
        search: "",
        hash: "",
        assign: assignSpy
      }
    });
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it("parses Keycloakify loginAction, pageId, and error summary while rejecting cross-origin URLs", () => {
    const html = `
      <script>
      const kcContext = {
        "loginAction": "https://sso.qtsgroup.vn/realms/qts/login-actions/authenticate?session_code=abc&execution=xyz&client_id=admin-portal",
        "message": {
          "summary": "Invalid username or password.",
          "type": "error",
          "error": true
        }
      };
      kcContext.pageId = "login.ftl";
      </script>
    `;
    expect(extractKeycloakLoginAction(html, "https://sso.qtsgroup.vn")).toBe(
      "https://sso.qtsgroup.vn/realms/qts/login-actions/authenticate?session_code=abc&execution=xyz&client_id=admin-portal"
    );
    expect(extractKeycloakPageId(html)).toBe("login.ftl");
    expect(extractKeycloakErrorSummary(html)).toBe("Invalid username or password.");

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

  it("renders all 3 rows, toggles password visibility, submits via fetch POST to Keycloak loginAction, and lands directly on /", async () => {
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));

    const origin = window.location.origin;
    const expectedAction = `${origin}/realms/qts/login-actions/authenticate?session_code=s1&execution=e1&client_id=admin-portal`;

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: `${origin}/realms/qts/protocol/openid-connect/auth?client_id=admin-portal`,
        text: async () => `const kcContext = { "loginAction": "${expectedAction}" }; kcContext.pageId = "login.ftl";`
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: `${origin}/`,
        text: async () => "<!doctype html><div id='root'></div>"
      });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<App />);

    await waitFor(() => {
      expect(screen.getByTestId("login-view")).toBeInTheDocument();
    });

    const unitInput = screen.getByTestId("login-company-id-input");
    const emailInput = screen.getByTestId("login-email-input");
    const passwordInput = screen.getByTestId("login-password-input");

    expect(unitInput).toBeInTheDocument();
    expect(emailInput).toBeInTheDocument();
    expect(passwordInput).toBeInTheDocument();
    expect(passwordInput).toHaveAttribute("type", "password");

    await user.click(screen.getByTestId("toggle-password-visibility-btn"));
    expect(passwordInput).toHaveAttribute("type", "text");
    await user.click(screen.getByTestId("toggle-password-visibility-btn"));
    expect(passwordInput).toHaveAttribute("type", "password");

    await user.type(unitInput, "qts");
    await user.type(emailInput, "hoabd@qtsgroup.vn");
    await user.type(passwordInput, "SecretPass!2026");

    expect(screen.getByTestId("login-platform-btn")).toHaveTextContent(/^Đăng nhập$/);
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      expect(assignSpy).toHaveBeenCalledWith("/");
    });

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      "/oauth2/authorization/qts",
      expect.objectContaining({ method: "GET", credentials: "include", redirect: "follow" })
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      expectedAction,
      expect.objectContaining({
        method: "POST",
        credentials: "include",
        redirect: "follow",
        headers: { "Content-Type": "application/x-www-form-urlencoded" }
      })
    );
    const postedBody = new URLSearchParams(fetchMock.mock.calls[1][1].body as string);
    expect(postedBody.get("username")).toBe("hoabd@qtsgroup.vn");
    expect(postedBody.get("password")).toBe("SecretPass!2026");
    expect(window.localStorage.getItem(REMEMBERED_COMPANY_ID_KEY)).toBe("qts");
    expect(JSON.stringify(window.localStorage)).not.toContain("SecretPass!2026");
  });

  it("NEVER redirects to Keycloak login page when Superadmin enters wrong password — shows inline error on the single 3-row screen", async () => {
    window.localStorage.setItem(REMEMBERED_COMPANY_ID_KEY, "qts");
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    vi.spyOn(apiClient, "discoverByEmail").mockResolvedValue({
      matched: true,
      tenantSlug: "platform",
      displayName: null,
      logoUrl: null,
      primaryColor: null
    });

    const origin = window.location.origin;
    const action1 = `${origin}/realms/platform/login-actions/authenticate?session_code=s1&execution=e1&client_id=admin-portal`;
    const action2 = `${origin}/realms/platform/login-actions/authenticate?session_code=s2&execution=e1&client_id=admin-portal`;

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: `${origin}/realms/platform/protocol/openid-connect/auth`,
        text: async () => `const kcContext = { "loginAction": "${action1}" }; kcContext.pageId = "login.ftl";`
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: action1,
        text: async () =>
          `const kcContext = { "loginAction": "${action2}", "message": { "summary": "Invalid username or password.", "type": "error", "error": true } }; kcContext.pageId = "login.ftl";`
      });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<App />);
    await waitFor(() => expect(screen.getByTestId("login-view")).toBeInTheDocument());

    await user.type(screen.getByTestId("login-email-input"), "superadmin");
    await user.type(screen.getByTestId("login-password-input"), "WrongPass!999");
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      const notice = screen.getByTestId("email-discovery-notice");
      expect(notice).toHaveTextContent(/Sai tài khoản, mật khẩu hoặc tài khoản đang bị khóa/i);
      expect(notice).toHaveAttribute("role", "alert");
    });

    // Strictly stayed on the single 3-row login screen (ZERO redirect to Keycloak!)
    expect(assignSpy).not.toHaveBeenCalled();
    expect(screen.getByTestId("login-view")).toBeInTheDocument();
    expect(screen.getByTestId("login-email-input")).toHaveValue("superadmin");
    expect(screen.getByTestId("login-password-input")).toHaveValue("");
  });

  it("advances cleanly to 2FA/OTP challenge only after password succeeds", async () => {
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    vi.spyOn(apiClient, "discoverByEmail").mockResolvedValue({
      matched: true,
      tenantSlug: "platform",
      displayName: null,
      logoUrl: null,
      primaryColor: null
    });

    const origin = window.location.origin;
    const action1 = `${origin}/realms/platform/login-actions/authenticate?session_code=s1&execution=pwd&client_id=admin-portal`;
    const otpAction = `${origin}/realms/platform/login-actions/authenticate?session_code=s2&execution=otp&client_id=admin-portal`;

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: `${origin}/realms/platform/protocol/openid-connect/auth`,
        text: async () => `const kcContext = { "loginAction": "${action1}" }; kcContext.pageId = "login.ftl";`
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: action1,
        text: async () => `const kcContext = { "loginAction": "${otpAction}" }; kcContext.pageId = "login-otp.ftl";`
      });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<App />);
    await waitFor(() => expect(screen.getByTestId("login-view")).toBeInTheDocument());

    await user.type(screen.getByTestId("login-email-input"), "superadmin");
    await user.type(screen.getByTestId("login-password-input"), "CorrectSuper!2026");
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      expect(assignSpy).toHaveBeenCalledWith(otpAction);
    });
  });

  it("prompts inline when username is entered without password instead of redirecting", async () => {
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    vi.spyOn(apiClient, "discoverByEmail").mockResolvedValue({
      matched: true,
      tenantSlug: "platform",
      displayName: null,
      logoUrl: null,
      primaryColor: null
    });

    const user = userEvent.setup();
    render(<App />);
    await waitFor(() => expect(screen.getByTestId("login-view")).toBeInTheDocument());

    await user.type(screen.getByTestId("login-email-input"), "superadmin");
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      expect(screen.getByTestId("email-discovery-notice")).toHaveTextContent(/Vui lòng nhập mật khẩu/i);
    });
    expect(assignSpy).not.toHaveBeenCalled();
  });

  it("shows clear inline error when unit does not exist (auth_error redirect)", async () => {
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));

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
    expect(assignSpy).not.toHaveBeenCalled();
  });

  it("auto-discovers tenant from Row 2 corporate email when Row 1 Unit is left blank", async () => {
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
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
      vi
        .fn()
        .mockResolvedValueOnce({
          ok: true,
          status: 200,
          url: `${origin}/realms/qts/protocol/openid-connect/auth`,
          text: async () => `const kcContext = { "loginAction": "${expectedAction}" }; kcContext.pageId = "login.ftl";`
        })
        .mockResolvedValueOnce({
          ok: true,
          status: 200,
          url: `${origin}/`,
          text: async () => "<!doctype html>"
        })
    );

    const user = userEvent.setup();
    render(<App />);
    await waitFor(() => expect(screen.getByTestId("login-view")).toBeInTheDocument());

    await user.type(screen.getByTestId("login-email-input"), "hoabd@qtsgroup.vn");
    await user.type(screen.getByTestId("login-password-input"), "Pass!123456");
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      expect(discoverSpy).toHaveBeenCalledWith("hoabd@qtsgroup.vn");
      expect(assignSpy).toHaveBeenCalledWith("/");
    });
  });

  it("routes Superadmin directly on the exact same 3-row form even when another unit is cached in Row 1", async () => {
    window.localStorage.setItem(REMEMBERED_COMPANY_ID_KEY, "qts");
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    vi.spyOn(apiClient, "discoverByEmail").mockResolvedValue({
      matched: true,
      tenantSlug: "platform",
      displayName: null,
      logoUrl: null,
      primaryColor: null
    });

    const origin = window.location.origin;
    const expectedAction = `${origin}/realms/platform/login-actions/authenticate?session_code=sup1&execution=e1`;
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: `${origin}/realms/platform/protocol/openid-connect/auth`,
        text: async () => `const kcContext = { "loginAction": "${expectedAction}" }; kcContext.pageId = "login.ftl";`
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: `${origin}/`,
        text: async () => "<!doctype html>"
      });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<App />);
    await waitFor(() => expect(screen.getByTestId("login-view")).toBeInTheDocument());

    expect(screen.queryByTestId("platform-admin-login-link")).not.toBeInTheDocument();
    expect(screen.getByTestId("login-company-id-input")).toHaveValue("qts");
    await user.type(screen.getByTestId("login-email-input"), "superadmin");
    await user.type(screen.getByTestId("login-password-input"), "SuperSecret!2026");

    expect(screen.getByTestId("login-platform-btn")).toHaveTextContent(/^Đăng nhập$/);
    await user.click(screen.getByTestId("login-platform-btn"));

    await waitFor(() => {
      expect(assignSpy).toHaveBeenCalledWith("/");
    });
    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      "/oauth2/authorization/platform",
      expect.objectContaining({ method: "GET", credentials: "include", redirect: "follow" })
    );
    const postedBody = new URLSearchParams(fetchMock.mock.calls[1][1].body as string);
    expect(postedBody.get("username")).toBe("superadmin");
  });

  it("jumps directly to WebAuthn challenge via tryAnotherWay=on for Passkey without exposing login.ftl", async () => {
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));

    const origin = window.location.origin;
    const action1 = `${origin}/realms/platform/login-actions/authenticate?session_code=p1&execution=pwd`;
    const webauthnAction = `${origin}/realms/platform/login-actions/authenticate?session_code=p2&execution=webauthn`;

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: `${origin}/realms/platform/protocol/openid-connect/auth`,
        text: async () =>
          `const kcContext = { "loginAction": "${action1}", "showTryAnotherWayLink": true }; kcContext.pageId = "login.ftl";`
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        url: action1,
        text: async () =>
          `const kcContext = { "loginAction": "${webauthnAction}" }; kcContext.pageId = "webauthn-authenticate.ftl";`
      });
    vi.stubGlobal("fetch", fetchMock);

    const user = userEvent.setup();
    render(<App />);
    await waitFor(() => expect(screen.getByTestId("login-view")).toBeInTheDocument());

    await user.type(screen.getByTestId("login-company-id-input"), "platform");
    await user.click(screen.getByTestId("login-passkey-btn"));

    await waitFor(() => {
      expect(assignSpy).toHaveBeenCalledWith(webauthnAction);
    });
    const postedBody = new URLSearchParams(fetchMock.mock.calls[1][1].body as string);
    expect(postedBody.get("tryAnotherWay")).toBe("on");
  });
});
