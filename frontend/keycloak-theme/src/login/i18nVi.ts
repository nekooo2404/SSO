// Static object literal required by Keycloakify's generateMessageProperties evaluator
// so messages_vi.properties is generated directly inside enterprise-sso-theme.jar.
const messages = {
  loginAccountTitle: "Đăng nhập hệ thống",
  doLogIn: "Đăng nhập",
  doSubmit: "Xác nhận",
  doCancel: "Hủy",
  doContinue: "Tiếp tục",
  doBack: "Quay lại",
  doTryAnotherWay: "Thử phương thức xác thực khác",
  backToLogin: "Quay lại đăng nhập",
  backToApplication: "Quay lại ứng dụng",
  logoutConfirmTitle: "Xác nhận đăng xuất",
  logoutConfirmHeader: "Bạn có chắc chắn muốn đăng xuất không?",
  doLogout: "Đăng xuất",
  pageExpiredTitle: "Phiên trang đã hết hạn",
  pageExpiredMsg1: "Quá trình đăng nhập đã hết thời gian chờ.",
  configureTotpMessage: "Bạn cần thiết lập ứng dụng xác thực (Mobile Authenticator) để kích hoạt tài khoản.",
  invalidTotpMessage: "Mã xác thực OTP không hợp lệ. Vui lòng kiểm tra và nhập lại.",
  updatePasswordMessage: "Bạn cần thay đổi mật khẩu để tiếp tục đăng nhập.",
  emailSentMessage:
    "Nếu tài khoản hợp lệ, hướng dẫn đặt lại mật khẩu sẽ được gửi qua email đã xác minh trong vài phút."
};

export default messages as unknown as typeof import("keycloakify/login/i18n/messages_defaultSet/en").default;
