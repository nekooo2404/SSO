<#import "template.ftl" as layout>
<@layout.emailLayout badge="KIỂM TRA KẾT NỐI SMTP" title="Kết nối gửi email QTS SSO hoạt động ổn định">
  <p style="margin:0 0 16px 0;font-size:14px;line-height:1.65;color:#334155;">
    Đây là email kiểm tra tự động từ hệ thống <strong>QTS Enterprise SSO</strong> (đơn vị <strong>${(realmName!'QTS')?html}</strong>).
  </p>
  <p style="margin:0;font-size:14px;line-height:1.65;color:#334155;">
    Cấu hình máy chủ gửi thư thương mại đang hoạt động ổn định và sẵn sàng phục vụ quy trình kích hoạt tài khoản cũng như khôi phục mật khẩu cho nhân sự.
  </p>
</@layout.emailLayout>
