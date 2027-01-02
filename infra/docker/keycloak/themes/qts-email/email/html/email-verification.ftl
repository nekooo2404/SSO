<#import "template.ftl" as layout>
<@layout.emailLayout badge="XÁC MINH EMAIL" title="Xác minh địa chỉ email công việc">
  <p style="margin:0 0 16px 0;font-size:14px;line-height:1.65;color:#334155;">
    Xin chào<#if user?? && user.firstName??> <strong>${user.firstName?html}</strong></#if>,
  </p>
  <p style="margin:0 0 20px 0;font-size:14px;line-height:1.65;color:#334155;">
    Vui lòng xác nhận đây là địa chỉ email công việc của bạn trên hệ thống <strong>QTS Enterprise SSO</strong> thuộc đơn vị <strong>${(realmName!'QTS')?html}</strong>.
  </p>
  <table role="presentation" cellspacing="0" cellpadding="0" border="0" style="margin:0 0 20px 0;">
    <tr>
      <td style="border-radius:10px;background-color:#1d4ed8;">
        <a href="${link}" target="_blank" rel="noopener noreferrer" style="display:inline-block;padding:12px 24px;font-size:14px;font-weight:600;color:#ffffff;text-decoration:none;border-radius:10px;">
          Xác minh địa chỉ email &rarr;
        </a>
      </td>
    </tr>
  </table>
  <p style="margin:0;font-size:13px;line-height:1.6;color:#475569;">
    Liên kết có hiệu lực trong vòng <strong>${linkExpirationFormatter(linkExpiration)}</strong>.
  </p>
</@layout.emailLayout>
