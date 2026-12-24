export type SupportedLang = "vi" | "en";

const messages = {
  vi: {
    brandSubtitle: "Cổng Xác thực Tập trung Doanh nghiệp",
    realmLabel: "Miền xác thực",
    securityPostureTitle: "Tiêu chuẩn bảo mật phiên",
    postureOidc: "OIDC + PKCE (S256) chống đánh cắp mã xác thực",
    postureMfa: "Xác thực đa yếu tố bắt buộc (TOTP / Passkey)",
    postureZeroTrust: "Phiên tập trung • Phân quyền độc lập theo ứng dụng",
    signInTitle: "Đăng nhập hệ thống",
    signInSubtitle: "Sử dụng tài khoản doanh nghiệp để truy cập các ứng dụng được cấp quyền.",
    usernameLabel: "Tên đăng nhập hoặc Email công việc",
    usernamePlaceholder: "ten.nhanvien@company.vn",
    passwordLabel: "Mật khẩu",
    passwordPlaceholder: "Nhập mật khẩu",
    showPassword: "Hiện mật khẩu",
    hidePassword: "Ẩn mật khẩu",
    forgotPassword: "Quên mật khẩu?",
    signInButton: "Đăng nhập",
    signingIn: "Đang xác thực...",
    idpDivider: "hoặc đăng nhập quản trị hệ sinh thái",
    genericAuthError:
      "Thông tin đăng nhập không hợp lệ hoặc tài khoản đã bị khóa. Vui lòng thử lại hoặc liên hệ bộ phận hỗ trợ.",
    otpTitle: "Xác thực hai yếu tố (MFA)",
    otpSubtitle: "Nhập mã 6 chữ số từ ứng dụng xác thực (Google Authenticator / Microsoft Authenticator).",
    otpLabel: "Mã xác thực OTP",
    otpPlaceholder: "000000",
    otpVerifyButton: "Xác minh mã OTP",
    totpSetupTitle: "Thiết lập xác thực đa yếu tố (Bắt buộc)",
    totpSetupSubtitle:
      "Chính sách bảo mật yêu cầu tất cả người dùng thiết lập ứng dụng xác thực (TOTP) ngay từ lần đăng nhập đầu tiên.",
    totpStep1: "Mở ứng dụng Authenticator và quét mã QR bên dưới:",
    totpManualKey: "Hoặc nhập mã bí mật thủ công",
    copyKey: "Sao chép",
    copiedKey: "Đã sao chép",
    totpStep2: "Nhập mã 6 chữ số hiển thị trên ứng dụng để hoàn tất:",
    totpDeviceNameLabel: "Tên thiết bị (tùy chọn)",
    totpDeviceNamePlaceholder: "Ví dụ: Điện thoại công việc",
    totpSubmitButton: "Hoàn tất thiết lập MFA",
    webauthnAuthTitle: "Xác thực bằng Passkey / Khóa bảo mật",
    webauthnAuthSubtitle: "Sử dụng sinh trắc học (Windows Hello, Touch ID) hoặc khóa bảo mật đã đăng ký.",
    webauthnAuthButton: "Xác thực bằng Passkey",
    webauthnRegTitle: "Đăng ký Passkey / Khóa bảo mật",
    webauthnRegSubtitle: "Thêm khóa bảo mật hoặc sinh trắc học thiết bị để đăng nhập nhanh và an toàn hơn.",
    webauthnRegButton: "Đăng ký Passkey",
    tryAnotherWay: "Thử phương thức xác thực khác",
    resetTitle: "Khôi phục mật khẩu",
    resetSubtitle: "Nhập tên đăng nhập hoặc email công việc của bạn.",
    resetNeutralNotice:
      "Nếu tài khoản hợp lệ, hướng dẫn đặt lại mật khẩu sẽ được gửi qua email đã xác minh trong vài phút.",
    resetAdNotice:
      "Lưu ý: Nếu tài khoản của bạn thuộc Active Directory (AD) chỉ đọc, vui lòng thực hiện đổi mật khẩu theo quy trình AD hoặc liên hệ IT Helpdesk.",
    resetSubmitButton: "Gửi hướng dẫn khôi phục",
    backToLogin: "Quay lại đăng nhập",
    updatePasswordTitle: "Đổi mật khẩu bắt buộc",
    updatePasswordSubtitle:
      "Vui lòng tạo mật khẩu mới đáp ứng chính sách an toàn thông tin (tối thiểu 12 ký tự, gồm chữ hoa, chữ thường, số và ký tự đặc biệt).",
    newPasswordLabel: "Mật khẩu mới",
    confirmPasswordLabel: "Xác nhận mật khẩu mới",
    logoutOtherSessions: "Đăng xuất khỏi tất cả các thiết bị khác",
    updatePasswordButton: "Cập nhật mật khẩu",
    errorTitle: "Không thể hoàn tất yêu cầu xác thực",
    errorDefaultBody:
      "Đã xảy ra sự cố trong quá trình xác thực hoặc phiên giao dịch đã hết hạn. Vui lòng thử đăng nhập lại.",
    errorSupportHint: "Nếu lỗi tiếp tục xảy ra, vui lòng liên hệ Quản trị hệ thống kèm thời điểm phát sinh lỗi.",
    footerNotice: "Xác thực tập trung (OIDC + PKCE + MFA) • Phân quyền nghiệp vụ được kiểm soát độc lập tại từng ứng dụng."
  },
  en: {
    brandSubtitle: "Enterprise Single Sign-On Portal",
    realmLabel: "Identity Realm",
    securityPostureTitle: "Session Security Controls",
    postureOidc: "OIDC + PKCE (S256) authorization code protection",
    postureMfa: "Mandatory Multi-Factor Authentication (TOTP / Passkey)",
    postureZeroTrust: "Centralized auth • App-enforced business authorization",
    signInTitle: "Sign in to your account",
    signInSubtitle: "Use your corporate identity to access authorized applications.",
    usernameLabel: "Username or Work Email",
    usernamePlaceholder: "employee@company.vn",
    passwordLabel: "Password",
    passwordPlaceholder: "Enter password",
    showPassword: "Show password",
    hidePassword: "Hide password",
    forgotPassword: "Forgot password?",
    signInButton: "Sign in",
    signingIn: "Authenticating...",
    idpDivider: "or sign in with ecosystem admin",
    genericAuthError:
      "Invalid credentials or account is locked. Please try again or contact IT support.",
    otpTitle: "Two-Factor Authentication (MFA)",
    otpSubtitle: "Enter the 6-digit code from your authenticator app.",
    otpLabel: "One-Time Code (OTP)",
    otpPlaceholder: "000000",
    otpVerifyButton: "Verify OTP",
    totpSetupTitle: "Set Up Multi-Factor Authentication (Mandatory)",
    totpSetupSubtitle:
      "Security policy requires all users to enroll an authenticator app (TOTP) on first login.",
    totpStep1: "Open your Authenticator app and scan the QR code below:",
    totpManualKey: "Or enter the setup key manually",
    copyKey: "Copy",
    copiedKey: "Copied",
    totpStep2: "Enter the 6-digit verification code from your app:",
    totpDeviceNameLabel: "Device Name (optional)",
    totpDeviceNamePlaceholder: "e.g., Work Phone",
    totpSubmitButton: "Complete MFA Setup",
    webauthnAuthTitle: "Sign in with Passkey / Security Key",
    webauthnAuthSubtitle: "Use device biometrics (Windows Hello, Touch ID) or your registered security key.",
    webauthnAuthButton: "Authenticate with Passkey",
    webauthnRegTitle: "Register Passkey / Security Key",
    webauthnRegSubtitle: "Add a passkey or hardware security key for stronger passwordless MFA.",
    webauthnRegButton: "Register Passkey",
    tryAnotherWay: "Try another authentication method",
    resetTitle: "Reset Password",
    resetSubtitle: "Enter your username or work email address.",
    resetNeutralNotice:
      "If the account is eligible, password reset instructions will be sent to your verified email shortly.",
    resetAdNotice:
      "Note: If your account is managed by read-only Active Directory (AD), please follow the AD/IT Helpdesk password reset process.",
    resetSubmitButton: "Send Reset Instructions",
    backToLogin: "Back to Sign in",
    updatePasswordTitle: "Update Password Required",
    updatePasswordSubtitle:
      "Please set a strong password (minimum 12 characters with uppercase, lowercase, number, and symbol).",
    newPasswordLabel: "New Password",
    confirmPasswordLabel: "Confirm New Password",
    logoutOtherSessions: "Sign out of all other active sessions",
    updatePasswordButton: "Update Password",
    errorTitle: "Authentication Request Could Not Be Completed",
    errorDefaultBody:
      "An authentication error occurred or your login session has expired. Please start a new sign-in.",
    errorSupportHint: "If the issue persists, contact your system administrator with the timestamp of this error.",
    footerNotice: "Centralized OIDC Authentication + Mandatory MFA • Business permissions are enforced locally by each app."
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
