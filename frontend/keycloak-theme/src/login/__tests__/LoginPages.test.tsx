import { describe, it, expect } from "vitest";
import { render, screen } from "@testing-library/react";
import { KcPage } from "../KcPage";

const baseRealm = {
  name: "cty-b",
  displayName: "Công ty B",
  displayNameHtml: "Công ty B",
  internationalizationEnabled: true,
  registrationEmailAsUsername: false,
  resetPasswordAllowed: true,
  rememberMe: false,
  loginWithEmailAllowed: true,
  duplicateEmailsAllowed: false,
  registrationAllowed: false
};

const baseLocale = {
  currentLanguageTag: "vi",
  supported: [
    { languageTag: "vi", label: "Tiếng Việt", url: "?kc_locale=vi" },
    { languageTag: "en", label: "English", url: "?kc_locale=en" }
  ]
};

describe("Enterprise SSO Keycloakify Login Pages (Proposal v2.3 H02, H11, H12)", () => {
  it("Login page posts directly to Keycloak loginAction, renders VI/EN switcher, and shows generic error without leaking account existence", () => {
    const kcContext: any = {
      pageId: "login.ftl",
      themeType: "login",
      realm: baseRealm,
      locale: baseLocale,
      url: {
        loginAction: "https://login.sso.local/realms/cty-b/login-actions/authenticate?session_code=abc",
        loginResetCredentialsUrl: "https://login.sso.local/realms/cty-b/login-actions/reset-credentials",
        registrationUrl: ""
      },
      login: { username: "" },
      auth: { showUsername: false, showResetCredentials: false },
      usernameHidden: false,
      message: {
        type: "error",
        summary: "Invalid username or password."
      },
      messagesPerField: {
        existsError: () => false,
        get: () => ""
      }
    };

    const { container } = render(<KcPage kcContext={kcContext} />);
    const form = container.querySelector("form#kc-form-login");
    expect(form).not.toBeNull();
    expect(form?.getAttribute("action")).toBe(kcContext.url.loginAction);
    expect(form?.getAttribute("method")?.toLowerCase()).toBe("post");

    // Language switcher VI / EN present
    expect(screen.getByText("Tiếng Việt")).toBeInTheDocument();
    expect(screen.getByText("English")).toBeInTheDocument();

    // Generic auth error displayed (never leaking account existence)
    expect(screen.getByRole("alert")).toHaveTextContent(
      /Thông tin đăng nhập không hợp lệ hoặc tài khoản đã bị khóa/i
    );
  });

  it("Forgot password page renders neutral anti-enumeration notice and AD read-only helpdesk guidance (H12)", () => {
    const kcContext: any = {
      pageId: "login-reset-password.ftl",
      themeType: "login",
      realm: baseRealm,
      locale: baseLocale,
      url: {
        loginAction: "https://login.sso.local/realms/cty-b/login-actions/reset-credentials?session_code=xyz",
        loginUrl: "https://login.sso.local/realms/cty-b/login-actions/authenticate"
      },
      auth: { attemptedUsername: "" },
      messagesPerField: {
        existsError: () => false,
        get: () => ""
      }
    };

    const { container } = render(<KcPage kcContext={kcContext} />);
    const form = container.querySelector("form#kc-reset-password-form");
    expect(form?.getAttribute("action")).toBe(kcContext.url.loginAction);

    expect(
      screen.getByText(/Nếu tài khoản hợp lệ, hướng dẫn đặt lại mật khẩu sẽ được gửi qua email đã xác minh/i)
    ).toBeInTheDocument();
    expect(screen.getByText(/Active Directory|AD|IT Helpdesk/i)).toBeInTheDocument();
  });

  it("TOTP config and OTP verify pages bind forms strictly to Keycloak loginAction (H11 Mandatory MFA)", () => {
    const configCtx: any = {
      pageId: "login-config-totp.ftl",
      themeType: "login",
      realm: baseRealm,
      locale: baseLocale,
      url: {
        loginAction: "https://login.sso.local/realms/cty-b/login-actions/required-action?code=totp"
      },
      totp: {
        totpSecretQrCode: "AAAA",
        totpSecretEncoded: "JBSWY3DPEHPK3PXP",
        policy: { digits: 6, period: 30, algorithm: "HmacSHA1" }
      },
      isAppInitiatedAction: false,
      messagesPerField: {
        existsError: () => false,
        get: () => ""
      }
    };

    const { container: cfgContainer, unmount } = render(<KcPage kcContext={configCtx} />);
    const cfgForm = cfgContainer.querySelector("form#kc-totp-settings-form");
    expect(cfgForm?.getAttribute("action")).toBe(configCtx.url.loginAction);
    expect(screen.getByText("JBSWY3DPEHPK3PXP")).toBeInTheDocument();
    unmount();

    const otpCtx: any = {
      pageId: "login-otp.ftl",
      themeType: "login",
      realm: baseRealm,
      locale: baseLocale,
      url: {
        loginAction: "https://login.sso.local/realms/cty-b/login-actions/authenticate?step=otp"
      },
      otpLogin: {
        userOtpCredentials: [{ id: "cred-1", userLabel: "Authenticator" }],
        selectedCredentialId: "cred-1"
      },
      messagesPerField: {
        existsError: () => false,
        get: () => ""
      }
    };

    const { container: otpContainer } = render(<KcPage kcContext={otpCtx} />);
    const otpForm = otpContainer.querySelector("form#kc-otp-login-form");
    expect(otpForm?.getAttribute("action")).toBe(otpCtx.url.loginAction);
    expect(screen.getByLabelText(/Mã xác thực OTP/i)).toBeInTheDocument();
  });

  it("Error page renders friendly message and hides raw technical stack traces", () => {
    const errorCtx: any = {
      pageId: "error.ftl",
      themeType: "login",
      realm: baseRealm,
      locale: baseLocale,
      url: { loginUrl: "https://login.sso.local/realms/cty-b/login-actions/authenticate" },
      message: {
        type: "error",
        summary: "Unexpected error when handling authentication request to identity provider."
      },
      skipLink: false
    };

    render(<KcPage kcContext={errorCtx} />);
    expect(screen.getByRole("alert")).toBeInTheDocument();
    expect(screen.getByText(/Không thể hoàn tất yêu cầu xác thực/i)).toBeInTheDocument();
  });
});
