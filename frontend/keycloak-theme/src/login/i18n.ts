export type SupportedLang = "vi" | "en";

const messages = {
  vi: {
    brandName: "QTS SSO",
    brandSubtitle: "Quản lý tài khoản & đăng nhập",
    brandHeadline: "Một tài khoản cho toàn bộ hệ sinh thái QTS",
    brandDescription:
      "Truy cập tập trung vào quản trị đơn vị và các ứng dụng nội bộ bằng phiên đăng nhập an toàn, đồng nhất.",
    brandHighlights: [
      "Đăng nhập một lần cho các ứng dụng nội bộ",
      "Bảo vệ tài khoản bằng xác thực 2 bước",
      "Phân tách dữ liệu rõ ràng theo từng đơn vị"
    ],
    platformWorkspaceLabel: "Hệ thống trung tâm QTS",
    signingIntoUnit: "Đang đăng nhập vào đơn vị",
    realmLabel: "Đơn vị",
    themeLight: "Sáng",
    themeDark: "Tối",
    signInTitle: "Đăng nhập",
    signInSubtitle: "Nhập tài khoản công việc của bạn để tiếp tục.",
    usernameLabel: "Tên đăng nhập hoặc Email",
    usernamePlaceholder: "ten.nhanvien@qtsgroup.vn",
    passwordLabel: "Mật khẩu",
    passwordPlaceholder: "Nhập mật khẩu",
    showPassword: "Hiện mật khẩu",
    hidePassword: "Ẩn mật khẩu",
    forgotPassword: "Quên mật khẩu?",
    signInButton: "Đăng nhập",
    signingIn: "Đang đăng nhập...",
    idpDivider: "hoặc đăng nhập quản trị QTS",
    platformAdminSsoLabel: "Đăng nhập bằng tài khoản Quản trị QTS",
    genericAuthError:
      "Thông tin đăng nhập không hợp lệ hoặc tài khoản đã bị khóa. Vui lòng thử lại hoặc liên hệ bộ phận hỗ trợ.",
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
    webauthnAuthTitle: "Xác thực bằng Passkey / Khóa bảo mật",
    webauthnAuthSubtitle: "Sử dụng vân tay, khuôn mặt (Windows Hello, Touch ID) hoặc khóa bảo mật đã đăng ký.",
    webauthnAuthButton: "Xác thực bằng Passkey",
    webauthnRegTitle: "Đăng ký Passkey / Khóa bảo mật",
    webauthnRegSubtitle: "Thêm sinh trắc học hoặc khóa bảo mật thiết bị để đăng nhập nhanh và an toàn hơn.",
    webauthnRegButton: "Đăng ký Passkey",
    tryAnotherWay: "Thử cách xác thực khác",
    resetTitle: "Khôi phục mật khẩu",
    resetSubtitle: "Nhập tên đăng nhập hoặc email công việc của bạn.",
    resetNeutralNotice:
      "Nếu tài khoản hợp lệ, hướng dẫn đặt lại mật khẩu sẽ được gửi qua email đã xác minh trong vài phút.",
    resetAdNotice:
      "Lưu ý: Nếu tài khoản của bạn thuộc Active Directory (AD) chỉ đọc, vui lòng thực hiện đổi mật khẩu theo quy trình AD hoặc liên hệ IT Helpdesk.",
    resetSubmitButton: "Gửi hướng dẫn khôi phục",
    backToLogin: "Quay lại đăng nhập",
    updatePasswordTitle: "Đổi mật khẩu mới",
    updatePasswordSubtitle:
      "Tạo mật khẩu mới tối thiểu 12 ký tự, gồm chữ hoa, chữ thường, số và ký tự đặc biệt.",
    newPasswordLabel: "Mật khẩu mới",
    confirmPasswordLabel: "Nhập lại mật khẩu mới",
    logoutOtherSessions: "Đăng xuất khỏi tất cả các thiết bị khác",
    updatePasswordButton: "Cập nhật mật khẩu",
    errorTitle: "Không thể hoàn tất yêu cầu xác thực",
    errorDefaultBody:
      "Phiên đăng nhập đã hết hạn hoặc xảy ra lỗi xác thực. Vui lòng thử đăng nhập lại.",
    errorSupportHint: "Nếu lỗi tiếp tục xảy ra, hãy liên hệ bộ phận hỗ trợ kèm thời điểm gặp lỗi.",
    footerNotice: "QTS Group"
  },
  en: {
    brandName: "QTS SSO",
    brandSubtitle: "Account & Sign-in Portal",
    brandHeadline: "One account for the entire QTS ecosystem",
    brandDescription:
      "Reach unit administration and connected applications through a single secure sign-in session.",
    brandHighlights: [
      "Single sign-in across connected QTS apps",
      "Account protection with two-step verification",
      "Clean isolation for each company unit"
    ],
    platformWorkspaceLabel: "QTS Central System",
    signingIntoUnit: "Signing in to",
    realmLabel: "Unit",
    themeLight: "Light",
    themeDark: "Dark",
    signInTitle: "Sign in",
    signInSubtitle: "Enter your work credentials to continue.",
    usernameLabel: "Username or Email",
    usernamePlaceholder: "employee@qtsgroup.vn",
    passwordLabel: "Password",
    passwordPlaceholder: "Enter password",
    showPassword: "Show password",
    hidePassword: "Hide password",
    forgotPassword: "Forgot password?",
    signInButton: "Sign in",
    signingIn: "Signing in...",
    idpDivider: "or sign in with QTS admin",
    platformAdminSsoLabel: "Sign in with QTS Admin Account",
    genericAuthError:
      "Invalid credentials or account is locked. Please try again or contact IT support.",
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
    webauthnAuthTitle: "Sign in with Passkey / Security Key",
    webauthnAuthSubtitle: "Use device biometrics (Windows Hello, Touch ID) or your registered security key.",
    webauthnAuthButton: "Verify with Passkey",
    webauthnRegTitle: "Register Passkey / Security Key",
    webauthnRegSubtitle: "Add biometrics or a hardware security key for faster, safer sign-in.",
    webauthnRegButton: "Register Passkey",
    tryAnotherWay: "Try another verification method",
    resetTitle: "Reset Password",
    resetSubtitle: "Enter your username or work email address.",
    resetNeutralNotice:
      "If the account is eligible, password reset instructions will be sent to your verified email shortly.",
    resetAdNotice:
      "Note: If your account is managed by read-only Active Directory (AD), please follow the AD/IT Helpdesk password reset process.",
    resetSubmitButton: "Send Reset Instructions",
    backToLogin: "Back to Sign in",
    updatePasswordTitle: "Update Password",
    updatePasswordSubtitle:
      "Create a new password of at least 12 characters with uppercase, lowercase, number, and symbol.",
    newPasswordLabel: "New Password",
    confirmPasswordLabel: "Confirm New Password",
    logoutOtherSessions: "Sign out of all other active devices",
    updatePasswordButton: "Update Password",
    errorTitle: "Authentication Request Could Not Be Completed",
    errorDefaultBody:
      "Your sign-in session expired or an error occurred. Please start a new sign-in.",
    errorSupportHint: "If the issue persists, contact support with the time of the error.",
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
