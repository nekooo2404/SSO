<#macro emailLayout badge="THÔNG BÁO TÀI KHOẢN" title="Thông báo từ QTS Enterprise SSO">
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>${title?html}</title>
</head>
<body style="margin:0;padding:0;background-color:#eef2f7;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,'Helvetica Neue',Arial,sans-serif;color:#0f172a;-webkit-font-smoothing:antialiased;">
  <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="background-color:#eef2f7;padding:32px 16px;">
    <tr>
      <td align="center">
        <table role="presentation" width="600" cellspacing="0" cellpadding="0" border="0" style="width:100%;max-width:600px;background-color:#ffffff;border-radius:16px;overflow:hidden;border:1px solid #dbe3ee;box-shadow:0 12px 32px rgba(15,23,42,0.08);">
          <tr>
            <td style="height:4px;background-color:#1d4ed8;font-size:0;line-height:0;">&nbsp;</td>
          </tr>
          <tr>
            <td style="background-color:#0b1528;background-image:linear-gradient(135deg,#0b1528 0%,#162a4f 100%);padding:24px 28px;">
              <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0">
                <tr>
                  <td width="48" valign="middle" style="padding-right:14px;">
                    <img src="https://sso.qtsgroup.vn/qts-logo.png" alt="QTS Group" width="42" height="42" style="display:block;width:42px;height:42px;border:0;outline:none;">
                  </td>
                  <td valign="middle">
                    <div style="font-size:17px;font-weight:700;letter-spacing:-0.01em;color:#ffffff;line-height:1.25;">QTS Enterprise SSO</div>
                    <div style="font-size:12px;color:#cbd5e1;margin-top:3px;">Hệ thống Đăng nhập Một lần Tập trung · ${(realmName!'QTS Group')?html}</div>
                  </td>
                </tr>
              </table>
            </td>
          </tr>
          <tr>
            <td style="padding:28px 28px 24px 28px;">
              <table role="presentation" cellspacing="0" cellpadding="0" border="0" style="margin-bottom:16px;">
                <tr>
                  <td style="background-color:#eff6ff;border:1px solid #bfdbfe;border-radius:999px;padding:5px 12px;font-size:11px;font-weight:700;letter-spacing:0.04em;color:#1d4ed8;">
                    <span style="display:inline-block;width:7px;height:7px;border-radius:50%;background-color:#2563eb;vertical-align:middle;margin-right:6px;"></span>
                    ${badge?html}
                  </td>
                </tr>
              </table>
              <h1 style="margin:0 0 12px 0;font-size:21px;font-weight:700;line-height:1.35;letter-spacing:-0.02em;color:#0f172a;">
                ${title?html}
              </h1>
              <#nested>
            </td>
          </tr>
          <tr>
            <td style="background-color:#f8fafc;border-top:1px solid #e2e8f0;padding:18px 28px;">
              <div style="font-size:12px;font-weight:600;color:#334155;margin-bottom:4px;">
                Công ty Cổ phần Tập đoàn QTS (QTS Group)
              </div>
              <div style="font-size:11.5px;line-height:1.6;color:#64748b;">
                Cổng đăng nhập an toàn: <a href="https://sso.qtsgroup.vn" style="color:#1d4ed8;text-decoration:none;">https://sso.qtsgroup.vn</a><br>
                Lưu ý bảo mật: QTS Group không bao giờ yêu cầu bạn cung cấp mật khẩu hoặc mã OTP qua email. Nếu bạn không thực hiện yêu cầu này, hãy bỏ qua email này.
              </div>
            </td>
          </tr>
        </table>
      </td>
    </tr>
  </table>
</body>
</html>
</#macro>
