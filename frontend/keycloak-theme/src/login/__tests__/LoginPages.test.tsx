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

  it("Login page shows honest session-refreshed warning instead of false invalid-credentials when Keycloak restarts after timeout", () => {
    const kcContext: any = {
      pageId: "login.ftl",
      themeType: "login",
      realm: baseRealm,
      locale: baseLocale,
      url: {
        loginAction: "https://login.sso.local/realms/cty-b/login-actions/authenticate?session_code=fresh",
        loginResetCredentialsUrl: "https://login.sso.local/realms/cty-b/login-actions/reset-credentials",
        registrationUrl: ""
      },
      login: { username: "hoabd@qtsgroup.vn" },
      auth: { showUsername: false, showResetCredentials: false },
      usernameHidden: false,
      message: {
        type: "error",
        summary: "Your login attempt timed out. Login will start from the beginning."
      },
      messagesPerField: {
        existsError: () => false,
        get: () => ""
      }
    };

    render(<KcPage kcContext={kcContext} />);
    expect(screen.getByRole("status")).toHaveTextContent(/hết thời gian chờ/i);
    expect(
      screen.queryByText(/Thông tin đăng nhập không hợp lệ hoặc tài khoản đã bị khóa/i)
    ).not.toBeInTheDocument();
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
    expect(screen.getAllByText(/Active Directory|AD|IT Helpdesk/i).length).toBeGreaterThanOrEqual(1);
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

  it("Error page renders accurate localized messages, hides raw traces, and restarts fresh OIDC login with portal home escape", () => {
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

    const { container, unmount } = render(<KcPage kcContext={errorCtx} />);
    expect(screen.getByRole("alert")).toBeInTheDocument();
    expect(screen.getByText(/Chưa thể đăng nhập/i)).toBeInTheDocument();
    expect(screen.queryByText(/Unexpected error when handling/i)).not.toBeInTheDocument();
    const backLink = container.querySelector("a#backToApplication");
    expect(backLink).not.toBeNull();
    expect(backLink?.getAttribute("href")).toBe("/");
    expect(backLink?.getAttribute("href")).not.toContain("login-actions/authenticate");
    expect(container.querySelector("a#backToPortalHome")).toBeNull();
    unmount();

    // Account disabled must NOT be mislabeled as session expired, and button renders even when skipLink=true
    const disabledCtx: any = {
      ...errorCtx,
      skipLink: true,
      message: { type: "error", summary: "Account is disabled, contact your administrator." }
    };
    const { container: disContainer, unmount: unmountDis } = render(<KcPage kcContext={disabledCtx} />);
    expect(screen.getByRole("alert")).toHaveTextContent(/đang bị tạm khóa hoặc vô hiệu hóa/i);
    expect(disContainer.querySelector("a#backToApplication")?.getAttribute("href")).toBe("/");
    unmountDis();

    // External business app (e.g. QSystem) restarts via its client baseUrl; tenant-broker escapes to "/"
    const externalCtx: any = {
      ...errorCtx,
      client: { clientId: "qsystem-pilot", baseUrl: "https://qsystem.is-local.org" },
      message: { type: "error", summary: "Cookie not found. Please make sure cookies are enabled in your browser." }
    };
    const { container: extContainer, unmount: unmountExt } = render(<KcPage kcContext={externalCtx} />);
    expect(screen.getByRole("alert")).toHaveTextContent(/cookie/i);
    expect(extContainer.querySelector("a#backToApplication")?.getAttribute("href")).toBe(
      "https://qsystem.is-local.org"
    );
    unmountExt();

    const brokerCtx: any = {
      ...errorCtx,
      realm: { ...baseRealm, name: "platform" },
      client: { clientId: "tenant-broker", baseUrl: "" }
    };
    const { container: brokerContainer } = render(<KcPage kcContext={brokerCtx} />);
    expect(brokerContainer.querySelector("a#backToApplication")?.getAttribute("href")).toBe("/");
    expect(brokerContainer.querySelector("a#backToPortalHome")).toBeNull();
  });

  it("LoginPageExpired renders branded expired page and routes admin-portal back to unified '/' login", () => {
    const expiredCtx: any = {
      pageId: "login-page-expired.ftl",
      themeType: "login",
      realm: baseRealm,
      client: { clientId: "admin-portal", baseUrl: "https://sso.qtsgroup.vn" },
      locale: baseLocale,
      url: {
        loginRestartFlowUrl: "/realms/cty-b/login-actions/restart?client_id=admin-portal&tab_id=stale",
        loginAction: "/realms/cty-b/login-actions/authenticate?session_code=stale"
      }
    };

    const { container } = render(<KcPage kcContext={expiredCtx} />);
    expect(screen.getByText(/Phiên đăng nhập đã hết hạn/i)).toBeInTheDocument();
    const restartLink = container.querySelector("a#loginRestartLink");
    expect(restartLink?.getAttribute("href")).toBe("/");
    expect(restartLink?.getAttribute("href")).not.toContain("login-actions");
  });

  it("Single login screen: admin-portal NEVER renders a second login form on Keycloak login.ftl (bounces to '/'), while external apps render unified login", () => {
    const baseLoginCtx: any = {
      pageId: "login.ftl",
      themeType: "login",
      realm: { ...baseRealm, name: "platform", displayName: "QTS Central System" },
      locale: baseLocale,
      url: { loginAction: "https://sso.qtsgroup.vn/realms/platform/login-actions/authenticate?session_code=ok" },
      login: { username: "" },
      auth: { showTryAnotherWayLink: true },
      usernameHidden: false,
      social: {
        providers: [
          {
            alias: "platform-sso",
            displayName: "Platform Superadmin SSO",
            loginUrl: "https://sso.qtsgroup.vn/realms/cty-b/broker/platform-sso/login"
          }
        ]
      }
    };

    // 1. admin-portal (platform OR tenant) MUST NEVER show a second login form or "Platform Admin Sign-In"
    const { container: portalContainer, unmount } = render(
      <KcPage kcContext={{ ...baseLoginCtx, client: { clientId: "admin-portal" } }} />
    );
    expect(portalContainer.querySelector("form#kc-form-login")).toBeNull();
    expect(screen.getByTestId("portal-single-login-redirect")).toBeInTheDocument();
    expect(portalContainer.querySelector("a#redirectToUnifiedLogin")?.getAttribute("href")).toBe("/");
    expect(screen.queryByText(/Đăng nhập quản trị trung tâm|Platform Admin Sign-In/i)).not.toBeInTheDocument();
    unmount();

    // 2. External app (e.g. QSystem) renders unified login form with ten@congty.vn placeholder & broker link
    const { container: appContainer, unmount: unmountApp } = render(
      <KcPage
        kcContext={{
          ...baseLoginCtx,
          realm: { ...baseRealm, name: "qts", displayName: "QTS" },
          client: { clientId: "qsystem-pilot" }
        }}
      />
    );
    expect(appContainer.querySelector("form#kc-form-login")).not.toBeNull();
    expect(screen.getByRole("heading", { name: /^Đăng nhập$/i })).toBeInTheDocument();
    expect((screen.getByLabelText(/Email hoặc tài khoản/i) as HTMLInputElement).placeholder).toBe("ten@congty.vn");
    expect(appContainer.querySelector("a#social-platform-sso")?.getAttribute("href")).toBe(
      "https://sso.qtsgroup.vn/realms/cty-b/broker/platform-sso/login"
    );
    unmountApp();

    // 3. Reset password "Back to login" on admin-portal links directly to "/" (never login.ftl)
    const resetCtx: any = {
      pageId: "login-reset-password.ftl",
      themeType: "login",
      realm: { ...baseRealm, name: "platform" },
      client: { clientId: "admin-portal" },
      locale: baseLocale,
      url: {
        loginAction: "https://sso.qtsgroup.vn/realms/platform/login-actions/reset-credentials",
        loginUrl: "https://sso.qtsgroup.vn/realms/platform/login-actions/authenticate"
      },
      auth: { attemptedUsername: "" },
      messagesPerField: { existsError: () => false, get: () => "" }
    };
    const { container: resetContainer } = render(<KcPage kcContext={resetCtx} />);
    expect(resetContainer.querySelector("a#backToLoginLink")?.getAttribute("href")).toBe("/");
  });
});
