<#import "template.ftl" as layout>
<@layout.emailLayout badge="KHÔI PHỤC MẬT KHẨU" title="Yêu cầu đặt lại mật khẩu tài khoản">
  <p style="margin:0 0 16px 0;font-size:14px;line-height:1.65;color:#334155;">
    Xin chào<#if user?? && user.firstName??> <strong>${user.firstName?html}</strong></#if>,
  </p>
  <p style="margin:0 0 20px 0;font-size:14px;line-height:1.65;color:#334155;">
    Hệ thống <strong>QTS Enterprise SSO</strong> vừa nhận được yêu cầu đặt lại mật khẩu cho tài khoản thuộc đơn vị <strong>${(realmName!'QTS')?html}</strong>. Vui lòng nhấn nút bên dưới để tạo mật khẩu mới an toàn:
  </p>
  <table role="presentation" cellspacing="0" cellpadding="0" border="0" style="margin:0 0 20px 0;">
    <tr>
      <td style="border-radius:10px;background-color:#1d4ed8;">
        <a href="${link}" target="_blank" rel="noopener noreferrer" style="display:inline-block;padding:12px 24px;font-size:14px;font-weight:600;color:#ffffff;text-decoration:none;border-radius:10px;">
          Đặt lại mật khẩu mới &rarr;
        </a>
      </td>
    </tr>
  </table>
  <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="background-color:#f8fafc;border:1px solid #e2e8f0;border-radius:12px;margin-bottom:16px;">
    <tr>
      <td style="padding:14px 16px;font-size:13px;line-height:1.6;color:#475569;">
        <strong>Thời hạn hiệu lực:</strong> Liên kết có hiệu lực trong vòng <strong>${linkExpirationFormatter(linkExpiration)}</strong>.<br>
        <strong>Lưu ý:</strong> Nếu bạn không gửi yêu cầu này, tài khoản của bạn vẫn an toàn và không có thay đổi nào được áp dụng.
      </td>
    </tr>
  </table>
  <p style="margin:0;font-size:12px;line-height:1.6;color:#64748b;word-break:break-all;">
    Trường hợp nút bấm không hoạt động, hãy sao chép đường dẫn sau vào trình duyệt:<br>
    <a href="${link}" style="color:#1d4ed8;text-decoration:none;">${link}</a>
  </p>
</@layout.emailLayout>
