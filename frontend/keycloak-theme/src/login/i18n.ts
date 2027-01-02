export type SupportedLang = "vi" | "en";

const messages = {
  vi: {
    brandName: "QTS SSO",
    brandSubtitle: "Quản lý tài khoản & đăng nhập",
    brandHeadline: "Một tài khoản cho toàn bộ hệ sinh thái QTS",
    brandDescription:
      "Truy cập tập trung vào quản trị đơn vị và các ứng dụng nội bộ bằng phiên đăng nhập an toàn, đồng nhất.",
    platformWorkspaceLabel: "Hệ thống trung tâm QTS",
    signingIntoUnit: "Đang đăng nhập vào đơn vị",
    realmLabel: "Đơn vị",
    themeLight: "Sáng",
    themeDark: "Tối",
    signInTitle: "Đăng nhập",
    signInPlatformTitle: "Đăng nhập",
    signInIntoUnitTitle: "Đăng nhập",
    signInSubtitle: "Nhập tài khoản công việc của bạn để tiếp tục.",
    signInPlatformSubtitle: "Nhập tài khoản công việc của bạn để tiếp tục.",
    usernameLabel: "Email hoặc tài khoản",
    usernamePlaceholder: "ten@congty.vn",
    platformUsernamePlaceholder: "ten@congty.vn",
    redirectingToLogin: "Đang chuyển về trang đăng nhập...",
    passwordLabel: "Mật khẩu",
    passwordPlaceholder: "Nhập mật khẩu",
    showPassword: "Hiện mật khẩu",
    hidePassword: "Ẩn mật khẩu",
    forgotPassword: "Quên mật khẩu?",
    signInButton: "Đăng nhập",
    signingIn: "Đang đăng nhập...",
    idpDivider: "hoặc",
    platformAdminSsoLabel: "Đăng nhập quản trị QTS",
    switchUnitShort: "Đổi đơn vị",
    backToUnitLoginLink: "Về đăng nhập đơn vị",
    passkeyHelperHint: "Hỗ trợ Windows Hello, macOS Touch ID và khóa bảo mật",
    genericAuthError:
      "Thông tin đăng nhập không hợp lệ hoặc tài khoản đã bị khóa. Vui lòng thử lại hoặc liên hệ bộ phận hỗ trợ.",
    sessionRefreshedNotice:
      "Trang đăng nhập trước đó đã hết thời gian chờ nên hệ thống vừa làm mới phiên. Vui lòng nhập lại mật khẩu và bấm Đăng nhập ngay trên trang này.",
    otpTitle: "Xác thực 2 bước",
    otpSubtitle: "Nhập mã 6 số từ ứng dụng xác thực (Google Authenticator hoặc Microsoft Authenticator).",
    otpLabel: "Mã xác thực OTP",
    otpPlaceholder: "000000",
    otpVerifyButton: "Xác minh mã OTP",
    totpSetupTitle: "Cài đặt xác thực 2 bước",
    totpSetupSubtitle:
      "Lần đăng nhập đầu tiên cần liên kết ứng dụng xác thực trên điện thoại để bảo vệ tài khoản.",
    totpStep1: "Mở ứng dụng Authenticator trên điện thoại và quét mã QR bên dưới:",
    totpManualKey: "Hoặc nhập mã thủ công",
    copyKey: "Sao chép",
    copiedKey: "Đã sao chép",
    totpStep2: "Nhập mã 6 số hiển thị trên ứng dụng để hoàn tất:",
    totpDeviceNameLabel: "Tên thiết bị (tùy chọn)",
    totpDeviceNamePlaceholder: "Ví dụ: Điện thoại công việc",
    totpSubmitButton: "Hoàn tất cài đặt",
    webauthnAuthTitle: "Xác thực bằng Passkey (Windows Hello / Touch ID)",
    webauthnAuthSubtitle: "Xác nhận bằng vân tay, khuôn mặt (Windows Hello, macOS Touch ID / Face ID) hoặc khóa bảo mật.",
    webauthnAuthButton: "Xác thực bằng Passkey",
    webauthnRegTitle: "Thiết lập Passkey (Windows Hello / Touch ID)",
    webauthnRegSubtitle: "Lưu Passkey trực tiếp vào Windows Hello hoặc macOS Touch ID / iCloud Keychain để đăng nhập 1 chạm.",
    webauthnRegButton: "Đăng ký Passkey trên thiết bị này",
    webauthnDevicePlaceholder: "Ví dụ: Windows Hello hoặc MacBook Touch ID",
    webauthnOsHint: "Hỗ trợ chuẩn Windows Hello (PIN/Vân tay/Khuôn mặt), macOS Touch ID / iCloud Keychain và quét mã QR điện thoại.",
    webauthnWaitingPrompt: "Đang chờ xác nhận từ Windows Hello / Touch ID...",
    webauthnCancelledError: "Bạn đã hủy xác thực hoặc thiết bị chưa bật Windows Hello / Touch ID. Hãy bấm nút bên dưới để thử lại.",
    webauthnAlreadyRegisteredError: "Thiết bị này đã được đăng ký Passkey cho tài khoản của bạn.",
    webauthnUnsupportedError: "Trình duyệt hiện tại không hỗ trợ Passkey hoặc chưa chạy trên HTTPS.",
    cancelAction: "Hủy và quay lại",
    signInWithPasskeyOrOther: "Dùng passkey",
    tryAnotherWay: "Thử cách xác thực khác",
    resetTitle: "Khôi phục mật khẩu",
    resetSubtitle: "Nhập tên đăng nhập hoặc email công việc của bạn.",
    resetNeutralNotice:
      "Nếu tài khoản hợp lệ, hướng dẫn đặt lại mật khẩu sẽ được gửi qua email đã xác minh trong vài phút. Hãy kiểm tra cả hộp thư rác (Spam).",
    resetAdSummary: "Tài khoản do công ty quản lý (Active Directory / IT)",
    resetAdNotice:
      "Nếu tài khoản của bạn thuộc Active Directory (AD) chỉ đọc, vui lòng đổi mật khẩu theo quy trình nội bộ hoặc liên hệ IT Helpdesk.",
    resetSubmitButton: "Gửi hướng dẫn khôi phục",
    backToLogin: "Quay lại đăng nhập",
    startNewSignIn: "Đăng nhập lại",
    backToHomeLink: "Đổi đơn vị",
    updatePasswordTitle: "Đổi mật khẩu mới",
    updatePasswordSubtitle:
      "Tạo mật khẩu mới tối thiểu 12 ký tự, gồm chữ hoa, chữ thường, số và ký tự đặc biệt.",
    newPasswordLabel: "Mật khẩu mới",
    confirmPasswordLabel: "Nhập lại mật khẩu mới",
    logoutOtherSessions: "Đăng xuất khỏi tất cả các thiết bị khác",
    updatePasswordButton: "Cập nhật mật khẩu",
    errorTitle: "Chưa thể đăng nhập",
    errorExpiredTitle: "Phiên đăng nhập đã hết hạn",
    errorDefaultBody:
      "Yêu cầu đăng nhập chưa thể hoàn tất lúc này. Vui lòng thử đăng nhập lại từ đầu.",
    errorSessionExpiredBody:
      "Phiên đăng nhập đã hết thời gian chờ do để màn hình quá lâu. Bấm nút bên dưới để đăng nhập lại.",
    errorCookieNotFoundBody:
      "Phiên trình duyệt đã hết hạn hoặc thiếu cookie xác thực. Vui lòng bật cookie và đăng nhập lại.",
    errorAccountDisabledBody:
      "Tài khoản này đang bị tạm khóa hoặc vô hiệu hóa tại đơn vị này. Vui lòng liên hệ quản trị viên hoặc đăng nhập bằng tài khoản khác.",
    errorSupportHint: "Nếu lỗi tiếp tục xảy ra, gửi thời điểm gặp lỗi cho bộ phận hỗ trợ.",
    pageExpiredTitle: "Phiên đăng nhập đã hết hạn",
    pageExpiredBody:
      "Phiên xác thực đã quá thời gian chờ hoặc bạn vừa quay lại bước trước đó. Bấm nút bên dưới để đăng nhập lại an toàn.",
    footerNotice: "QTS Group"
  },
  en: {
    brandName: "QTS SSO",
    brandSubtitle: "Account & Sign-in Portal",
    brandHeadline: "One account for the entire QTS ecosystem",
    brandDescription:
      "Reach unit administration and connected applications through a single secure sign-in session.",
    platformWorkspaceLabel: "QTS Central System",
    signingIntoUnit: "Signing in to",
    realmLabel: "Unit",
    themeLight: "Light",
    themeDark: "Dark",
    signInTitle: "Sign in",
    signInPlatformTitle: "Sign in",
    signInIntoUnitTitle: "Sign in",
    signInSubtitle: "Enter your work credentials to continue.",
    signInPlatformSubtitle: "Enter your work credentials to continue.",
    usernameLabel: "Work email or username",
    usernamePlaceholder: "name@company.vn",
    platformUsernamePlaceholder: "name@company.vn",
    redirectingToLogin: "Redirecting to sign in...",
    passwordLabel: "Password",
    passwordPlaceholder: "Enter password",
    showPassword: "Show password",
    hidePassword: "Hide password",
    forgotPassword: "Forgot password?",
    signInButton: "Sign in",
    signingIn: "Signing in...",
    idpDivider: "or",
    platformAdminSsoLabel: "QTS Admin Sign-In",
    switchUnitShort: "Switch unit",
    backToUnitLoginLink: "Back to unit sign-in",
    passkeyHelperHint: "Supports Windows Hello, macOS Touch ID, and security keys",
    genericAuthError:
      "Invalid credentials or account is locked. Please try again or contact IT support.",
    sessionRefreshedNotice:
      "The previous sign-in page expired and has been refreshed automatically. Please re-enter your password and click Sign in.",
    otpTitle: "Two-Step Verification",
    otpSubtitle: "Enter the 6-digit code from your authenticator app.",
    otpLabel: "One-Time Code (OTP)",
    otpPlaceholder: "000000",
    otpVerifyButton: "Verify Code",
    totpSetupTitle: "Set Up Two-Step Verification",
    totpSetupSubtitle:
      "Link an authenticator app on your phone on first sign-in to protect your account.",
    totpStep1: "Open your Authenticator app and scan the QR code below:",
    totpManualKey: "Or enter the setup key manually",
    copyKey: "Copy",
    copiedKey: "Copied",
    totpStep2: "Enter the 6-digit verification code from your app:",
    totpDeviceNameLabel: "Device Name (optional)",
    totpDeviceNamePlaceholder: "e.g., Work Phone",
    totpSubmitButton: "Complete Setup",
    webauthnAuthTitle: "Verify with Passkey (Windows Hello / Touch ID)",
    webauthnAuthSubtitle: "Confirm with Windows Hello, macOS Touch ID / Face ID, or your registered security key.",
    webauthnAuthButton: "Verify with Passkey",
    webauthnRegTitle: "Set Up Passkey (Windows Hello / Touch ID)",
    webauthnRegSubtitle: "Save a synced Passkey to Windows Hello or macOS Touch ID / iCloud Keychain for 1-tap phishing-resistant sign-in.",
    webauthnRegButton: "Register Passkey on this device",
    webauthnDevicePlaceholder: "e.g., Windows Hello or MacBook Touch ID",
    webauthnOsHint: "Supports Windows Hello (PIN/Fingerprint/Face), macOS Touch ID / iCloud Keychain, and phone QR Passkeys.",
    webauthnWaitingPrompt: "Waiting for Windows Hello / Touch ID...",
    webauthnCancelledError: "Verification was cancelled or Windows Hello / Touch ID is not set up on this device. Click below to retry.",
    webauthnAlreadyRegisteredError: "This device already has a Passkey registered for your account.",
    webauthnUnsupportedError: "This browser does not support Passkeys or is not in a secure HTTPS context.",
    cancelAction: "Cancel and go back",
    signInWithPasskeyOrOther: "Use Passkey",
    tryAnotherWay: "Try another verification method",
    resetTitle: "Reset Password",
    resetSubtitle: "Enter your username or work email address.",
    resetNeutralNotice:
      "If the account is eligible, password reset instructions will be sent to your verified email shortly. Check Spam/Junk if needed.",
    resetAdSummary: "Company-managed account (Active Directory / IT)",
    resetAdNotice:
      "If your account is managed by read-only Active Directory (AD), please follow the AD/IT Helpdesk password reset process.",
    resetSubmitButton: "Send Reset Instructions",
    backToLogin: "Back to Sign in",
    startNewSignIn: "Sign in again",
    backToHomeLink: "Switch unit",
    updatePasswordTitle: "Update Password",
    updatePasswordSubtitle:
      "Create a new password of at least 12 characters with uppercase, lowercase, number, and symbol.",
    newPasswordLabel: "New Password",
    confirmPasswordLabel: "Confirm New Password",
    logoutOtherSessions: "Sign out of all other active devices",
    updatePasswordButton: "Update Password",
    errorTitle: "Unable to Sign In",
    errorExpiredTitle: "Sign-in Session Expired",
    errorDefaultBody:
      "We could not complete your sign-in request right now. Please start a fresh sign-in.",
    errorSessionExpiredBody:
      "Your sign-in session timed out after being idle. Click below to sign in again.",
    errorCookieNotFoundBody:
      "Your browser session expired or authentication cookies are missing. Make sure cookies are enabled and sign in again.",
    errorAccountDisabledBody:
      "This account is currently disabled in this workspace. Please contact your administrator or sign in with another account.",
    errorSupportHint: "If the issue persists, share the timestamp with support.",
    pageExpiredTitle: "Sign-in Session Expired",
    pageExpiredBody:
      "This sign-in step has expired or was superseded by a newer tab. Click below to sign in again safely.",
    footerNotice: "QTS Group"
  }
} as const;

const VI_KEYCLOAK_SYSTEM_MESSAGES: Array<[RegExp, string]> = [
  [
    /you need to set up mobile authenticator to activate your account/i,
    "Bạn cần thiết lập ứng dụng xác thực (Mobile Authenticator) để kích hoạt tài khoản."
  ],
  [
    /invalid authenticator code/i,
    "Mã xác thực OTP không hợp lệ. Vui lòng kiểm tra và nhập lại."
  ],
  [
    /you need to change your password to activate your account/i,
    "Bạn cần đổi mật khẩu để kích hoạt tài khoản."
  ],
  [
    /account is disabled/i,
    "Tài khoản đang bị vô hiệu hóa. Vui lòng liên hệ quản trị hệ thống."
  ],
  [
    /your login attempt timed out/i,
    "Phiên đăng nhập đã hết thời gian chờ. Vui lòng thử lại từ đầu."
  ]
];

export type ThemeMessages = (typeof messages)[SupportedLang];

export function resolveLang(currentLanguageTag?: string): SupportedLang {
  if (currentLanguageTag?.toLowerCase().startsWith("en")) {
    return "en";
  }
  return "vi";
}

export function getMessages(currentLanguageTag?: string): ThemeMessages {
  return messages[resolveLang(currentLanguageTag)];
}

export type ErrorCategory = "account_disabled" | "cookie_not_found" | "session_expired" | "generic";

export function classifySafeErrorReason(summary?: string | null): ErrorCategory {
  if (!summary) {
    return "generic";
  }
  const normalized = summary.toLowerCase();
  if (
    normalized.includes("account is disabled") ||
    normalized.includes("user_disabled") ||
    normalized.includes("tài khoản đang bị vô hiệu hóa")
  ) {
    return "account_disabled";
  }
  if (
    normalized.includes("cookie not found") ||
    normalized.includes("cookies are enabled") ||
    normalized.includes("cookie")
  ) {
    return "cookie_not_found";
  }
  if (
    normalized.includes("timed out") ||
    normalized.includes("timeout") ||
    normalized.includes("expired") ||
    normalized.includes("hết hạn") ||
    normalized.includes("page has expired") ||
    normalized.includes("action expired")
  ) {
    return "session_expired";
  }
  return "generic";
}

export function localizeKeycloakMessage(summary: string, lang: SupportedLang): string {
  if (lang !== "vi" || !summary) {
    return summary;
  }
  for (const [pattern, localized] of VI_KEYCLOAK_SYSTEM_MESSAGES) {
    if (pattern.test(summary)) {
      return localized;
    }
  }
  return summary;
}
