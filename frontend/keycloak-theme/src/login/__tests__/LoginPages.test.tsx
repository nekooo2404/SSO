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
      },
      social: {
        providers: [
          {
            alias: "platform-sso",
            displayName: "Platform Superadmin SSO",
            loginUrl: "https://login.sso.local/realms/cty-b/broker/platform-sso/login"
          }
        ]
      }
    };

    const { container } = render(<KcPage kcContext={kcContext} />);
    const form = container.querySelector("form#kc-form-login");
    expect(form).not.toBeNull();
    expect(form?.getAttribute("action")).toBe(kcContext.url.loginAction);
    expect(form?.getAttribute("method")?.toLowerCase()).toBe("post");

    expect(screen.getByText("Tiếng Việt")).toBeInTheDocument();
    expect(screen.getByText("English")).toBeInTheDocument();

    expect(screen.getByRole("alert")).toHaveTextContent(
      /Thông tin đăng nhập không hợp lệ hoặc tài khoản đã bị khóa/i
    );
    const idpLink = container.querySelector("a#social-platform-sso");
    expect(idpLink).not.toBeNull();
    expect(idpLink?.getAttribute("href")).toBe(
      "https://login.sso.local/realms/cty-b/broker/platform-sso/login"
    );
  });

  it("Forgot password page renders neutral anti-enumeration notice, AD guidance, and suppresses raw backend error details (H12)", () => {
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
      message: {
        type: "error",
        summary: "SMTP connection refused for user lan@company.vn"
      },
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
    // Raw backend SMTP/account error MUST NOT be leaked verbatim
    expect(screen.queryByText(/SMTP connection refused/i)).not.toBeInTheDocument();
  });

  it("TOTP config and OTP verify pages bind forms to Keycloak loginAction and expose tryAnotherWay switcher when available (H11)", () => {
    const configCtx: any = {
      pageId: "login-config-totp.ftl",
      themeType: "login",
      realm: baseRealm,
      locale: baseLocale,
      url: {
        loginAction: "https://login.sso.local/realms/cty-b/login-actions/required-action?code=totp"
      },
      message: {
        type: "warning",
        summary: "You need to set up Mobile Authenticator to activate your account."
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
    expect(screen.getByRole("alert")).toHaveTextContent(
      /Bạn cần thiết lập ứng dụng xác thực \(Mobile Authenticator\) để kích hoạt tài khoản/i
    );
    unmount();

    const otpCtx: any = {
      pageId: "login-otp.ftl",
      themeType: "login",
      realm: baseRealm,
      locale: baseLocale,
      url: {
        loginAction: "https://login.sso.local/realms/cty-b/login-actions/authenticate?step=otp"
      },
      auth: { showTryAnotherWayLink: true },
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
    const tryAnotherForm = otpContainer.querySelector("form#kc-select-try-another-way-form");
    expect(tryAnotherForm).not.toBeNull();
    expect(tryAnotherForm?.querySelector('input[name="tryAnotherWay"]')?.getAttribute("value")).toBe("on");
  });

  it("WebAuthn Authenticate renders tryAnotherWay switcher and WebAuthn Register builds options with excludeCredentials and signatureAlgorithms", async () => {
    const authCtx: any = {
      pageId: "webauthn-authenticate.ftl",
      themeType: "login",
      realm: baseRealm,
      locale: baseLocale,
      url: { loginAction: "https://login.sso.local/realms/cty-b/login-actions/authenticate?step=webauthn" },
      auth: { showTryAnotherWayLink: true },
      challenge: "AAAA",
      rpId: "login.sso.local",
      authenticators: { authenticators: [] }
    };

    const { container, unmount } = render(<KcPage kcContext={authCtx} />);
    expect(container.querySelector("form#kc-select-try-another-way-form")).not.toBeNull();
    unmount();

    const { base64UrlToBytes } = await import("../pages/WebauthnAuthenticate");
    // Unpadded base64url string (length % 4 !== 0) must decode without throwing
    expect(Array.from(base64UrlToBytes("SGVsbG8"))).toEqual([72, 101, 108, 108, 111]);

    const { buildWebauthnCreationOptions } = await import("../pages/WebauthnRegister");
    const opts = buildWebauthnCreationOptions({
      challenge: "AAAA",
      userid: "BBBB",
      username: "lan",
      rpEntityName: "QTS SSO",
      rpId: "sso.qtsgroup.vn",
      signatureAlgorithms: ["-7", "-257"],
      excludeCredentialIds: "CCCC,DDDD",
      authenticatorAttachment: "not specified",
      requireResidentKey: "Yes",
      userVerificationRequirement: "not specified",
      attestationConveyancePreference: "not specified",
      createTimeout: 120
    });
    expect(opts.pubKeyCredParams.map((p) => p.alg)).toEqual([-7, -257]);
    expect(opts.excludeCredentials?.length).toBe(2);
    // "not specified" MUST NEVER leak into W3C WebAuthn enums (crashes Windows Chrome/Edge & macOS Safari)
    expect(opts.authenticatorSelection?.authenticatorAttachment).toBeUndefined();
    expect(opts.authenticatorSelection?.userVerification).toBe("required");
    expect(opts.authenticatorSelection?.residentKey).toBe("required");
    expect(opts.authenticatorSelection?.requireResidentKey).toBe(true);
    expect(opts.attestation).toBe("none");
    expect(opts.timeout).toBe(120000);

    const { buildWebauthnRequestOptions } = await import("../pages/WebauthnAuthenticate");
    const reqOpts = buildWebauthnRequestOptions({
      challenge: "AAAA",
      rpId: "sso.qtsgroup.vn",
      userVerification: "not specified",
      authenticators: {
        authenticators: [
          {
            credentialId: "CCCC",
            transports: { displayNameProperties: ["internal", "hybrid", "invalid"] }
          }
        ]
      }
    });
    expect(reqOpts.userVerification).toBe("required");
    expect(reqOpts.allowCredentials?.[0]?.transports).toEqual(["internal", "hybrid"]);
  });

  it("Error page renders friendly message, hides raw traces, and restarts a fresh OIDC login instead of stale loginUrl", () => {
    const errorCtx: any = {
      pageId: "error.ftl",
      themeType: "login",
      realm: baseRealm,
      client: { clientId: "admin-portal", baseUrl: "https://sso.qtsgroup.vn/" },
      locale: baseLocale,
      url: { loginUrl: "https://login.sso.local/realms/cty-b/login-actions/authenticate" },
      message: {
        type: "error",
        summary: "Unexpected error when handling authentication request to identity provider."
      },
      skipLink: false
    };

    const { container } = render(<KcPage kcContext={errorCtx} />);
    expect(screen.getByRole("alert")).toBeInTheDocument();
    expect(screen.getByText(/Không thể hoàn tất yêu cầu xác thực/i)).toBeInTheDocument();
    const backLink = container.querySelector("a#backToApplication");
    expect(backLink).not.toBeNull();
    expect(backLink?.getAttribute("href")).toBe("/oauth2/authorization/cty-b");
    expect(backLink?.getAttribute("href")).not.toContain("login-actions/authenticate");
  });
});
