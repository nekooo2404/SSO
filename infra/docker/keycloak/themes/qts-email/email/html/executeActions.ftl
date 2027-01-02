<#import "template.ftl" as layout>
<@layout.emailLayout badge="KÍCH HOẠT & BẢO MẬT TÀI KHOẢN" title="Hoàn tất thiết lập tài khoản doanh nghiệp">
  <p style="margin:0 0 16px 0;font-size:14px;line-height:1.65;color:#334155;">
    Xin chào<#if user?? && user.firstName??> <strong>${user.firstName?html}</strong></#if>,
  </p>
  <p style="margin:0 0 16px 0;font-size:14px;line-height:1.65;color:#334155;">
    Quản trị viên của đơn vị <strong>${(realmName!'QTS')?html}</strong> đã gửi yêu cầu kích hoạt và cập nhật bảo mật cho tài khoản của bạn trên hệ thống <strong>QTS Enterprise SSO</strong>.
  </p>
  <#if requiredActions?? && (requiredActions?size > 0)>
  <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="background-color:#f8fafc;border:1px solid #e2e8f0;border-radius:12px;margin-bottom:20px;">
    <tr>
      <td style="padding:14px 16px;font-size:13px;line-height:1.7;color:#334155;">
        <div style="font-weight:700;color:#0f172a;margin-bottom:6px;">Các bước cần thực hiện:</div>
        <ul style="margin:0;padding-left:18px;">
          <#list requiredActions as reqActionItem>
            <li>${msg("requiredAction.${reqActionItem}")}</li>
          </#list>
        </ul>
      </td>
    </tr>
  </table>
  </#if>
  <table role="presentation" cellspacing="0" cellpadding="0" border="0" style="margin:0 0 20px 0;">
    <tr>
      <td style="border-radius:10px;background-color:#1d4ed8;">
        <a href="${link}" target="_blank" rel="noopener noreferrer" style="display:inline-block;padding:12px 24px;font-size:14px;font-weight:600;color:#ffffff;text-decoration:none;border-radius:10px;">
          Kích hoạt tài khoản ngay &rarr;
        </a>
      </td>
    </tr>
  </table>
  <p style="margin:0 0 12px 0;font-size:13px;line-height:1.6;color:#475569;">
    Liên kết có hiệu lực trong vòng <strong>${linkExpirationFormatter(linkExpiration)}</strong>.
  </p>
  <p style="margin:0;font-size:12px;line-height:1.6;color:#64748b;word-break:break-all;">
    Đường dẫn dự phòng:<br>
    <a href="${link}" style="color:#1d4ed8;text-decoration:none;">${link}</a>
  </p>
</@layout.emailLayout>
