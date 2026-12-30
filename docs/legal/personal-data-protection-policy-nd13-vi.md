# CHÍNH SÁCH BẢO VỆ DỮ LIỆU CÁ NHÂN (TUÂN THỦ NGHỊ ĐỊNH 13/2023/NĐ-CP)

> **Lưu ý pháp lý:** Tài liệu này được xây dựng bám sát quy định của **Nghị định số 13/2023/NĐ-CP ngày 17/04/2023 của Chính phủ về bảo vệ dữ liệu cá nhân** và phản ánh chính xác luồng xử lý kỹ thuật của QTS Enterprise SSO & QSystem. Đề nghị bộ phận Pháp chế rà soát và điền đầy đủ thông tin pháp nhân, địa chỉ liên hệ và đầu mối DPO chính thức trước khi công bố.

**Đơn vị ban hành:** Công ty Cổ phần Tập đoàn QTS (**"QTS Group"**)  
**Áp dụng cho:** Hệ thống QTS Enterprise SSO (`https://sso.qtsgroup.vn`) và QSystem (`https://qsystem.is-local.org`)

---

## 1. Phạm vi điều chỉnh và Phân định vai trò theo Nghị định 13/2023/NĐ-CP

1. **Đối với dữ liệu nhân sự thuộc Khách hàng Doanh nghiệp:**
   - **Khách hàng Doanh nghiệp** là **Bên Kiểm soát dữ liệu cá nhân** (quyết định mục đích, phương tiện xử lý, danh sách nhân sự, quyền truy cập và thời hạn lưu giữ).
   - **QTS Group** là **Bên Xử lý dữ liệu cá nhân** (thực hiện lưu trữ, xác thực, đồng bộ phân quyền và vận hành kỹ thuật theo Hợp đồng và chỉ thị hợp pháp của Khách hàng).
2. **Đối với thông tin đầu mối liên hệ hợp đồng và quản trị viên đăng ký với QTS Group:**
   - **QTS Group** là **Bên Kiểm soát và Xử lý dữ liệu cá nhân**.

---

## 2. Danh mục Dữ liệu Cá nhân được xử lý

### 2.1. Dữ liệu cá nhân cơ bản (Khoản 3 Điều 2 NĐ 13/2023/NĐ-CP)
- **Thông tin định danh công việc:** Họ và tên, địa chỉ email doanh nghiệp, tên đăng nhập (`username`), mã nhân viên (`employee_code`), đơn vị/phòng ban, chức danh và trạng thái làm việc (`ACTIVE`, `SUSPENDED`, `OFFBOARDED`).
- **Thông tin quản trị quyền & ứng dụng:** Mã doanh nghiệp (`tenant_id`/`slug`), danh sách phần mềm/module/chức năng được cấp quyền.
- **Dữ liệu kỹ thuật & nhật ký an ninh (Audit Log):** Địa chỉ IP đăng nhập, thông tin trình duyệt/thiết bị (`User-Agent`), thời điểm xác thực (`auth_time`), mức xác thực (`acr`/`LoA`), lịch sử đăng nhập/đăng xuất và nhật ký thay đổi phân quyền.

### 2.2. Dữ liệu cá nhân nhạy cảm (Khoản 4 Điều 2 NĐ 13/2023/NĐ-CP)
- **Thông tin xác thực mạnh (MFA / Passkey):**
  - Mật khẩu người dùng **không bao giờ** lưu ở dạng văn bản thuần (chỉ lưu mã băm một chiều chuẩn Argon2/PBKDF2 tại Keycloak).
  - Xác thực Passkey (Windows Hello / Touch ID / FIDO2) **không thu thập hay lưu trữ dữ liệu sinh trắc học thô** (vân tay, khuôn mặt) trên máy chủ QTS; thiết bị người dùng chỉ gửi khóa công khai mật mã (Public Key Credential).
- **Dữ liệu nghiệp vụ nhân sự trên QSystem (nếu Khách hàng kích hoạt phân hệ HRM/Payroll):** Số CCCD/CMND, mã số thuế, thông tin tài khoản ngân hàng, hồ sơ chấm công/lương — do Khách hàng toàn quyền kiểm soát trong không gian dữ liệu cô lập của mình.

---

## 3. Mục đích xử lý và Luồng đồng bộ dữ liệu

QTS Group chỉ xử lý dữ liệu cá nhân cho các mục đích minh bạch sau:
1. **Định danh & Xác thực tập trung (SSO):** Cung cấp luồng đăng nhập OIDC PKCE an toàn, kiểm soát phiên và đăng xuất đồng bộ (OIDC Back-Channel Logout 1.0) trên toàn bộ ứng dụng tích hợp.
2. **Đồng bộ vòng đời nhân sự & phân quyền (SSO ↔ QSystem):** Đồng bộ tự động hồ sơ nhân sự cơ bản, trạng thái khóa/mở khóa và quyền truy cập từng phân hệ giữa QTS SSO và QSystem qua kênh nội bộ được xác thực chữ ký mật mã (HMAC / OAuth2 Client Credentials).
3. **Bảo mật, Phòng chống gian lận & Kiểm toán:** Phát hiện brute-force, giới hạn tần suất truy cập (rate limiting), ghi nhận Audit Log bất biến cho các hành động quản trị nhạy cảm (duyệt quyền 4-mắt, xoay bí mật, thay đổi chính sách MFA).
4. **Hỗ trợ kỹ thuật & Sao lưu khôi phục:** Đảm bảo khả năng khôi phục hệ thống khi có sự cố kỹ thuật.

> **Cam kết không rò rỉ PII sang công cụ theo dõi lỗi:** Hệ thống giám sát lỗi (Sentry) được cấu hình cứng `send-default-pii: false`, tuyệt đối không tự động gửi mật khẩu, token, cookie hay dữ liệu cá nhân nhạy cảm ra bên ngoài.

---

## 4. Biện pháp kỹ thuật và tổ chức bảo vệ dữ liệu cá nhân

| Lớp bảo vệ | Biện pháp triển khai thực tế trên QTS SSO & QSystem |
| --- | --- |
| **Mã hóa truyền tải** | Bắt buộc HTTPS TLS 1.2/1.3, HSTS `max-age=31536000; includeSubDomains`, chặn HTTP thuần |
| **Cô lập đa doanh nghiệp** | Tách Realm Keycloak theo từng doanh nghiệp; áp dụng PostgreSQL Row-Level Security (RLS) tại QSystem |
| **Quản lý bí mật** | Lưu trữ bí mật ứng dụng tập trung trên HashiCorp Vault (Raft storage), tách biệt khỏi mã nguồn và cơ sở dữ liệu ứng dụng |
| **Kiểm soát truy cập** | RBAC phân tầng (Superadmin / Chủ doanh nghiệp / Admin phần mềm / Nhân sự), yêu cầu xác thực bước tăng cường (`Step-Up MFA` LoA-2) cho thao tác nhạy cảm và cơ chế duyệt 4-mắt |
| **Chống tấn công & Thu hồi phiên** | Rate-limit đa tầng tại Nginx/Caddy, chặn truy cập công khai `/actuator` và `/metrics`, chống SSRF, thu hồi phiên tức thì qua Back-Channel Logout |
| **Sao lưu mã hóa** | Sao lưu tự động hằng ngày, mã hóa **AES-256-CBC (PBKDF2)** trước khi chuyển lưu trữ dự phòng ngoại tuyến (off-site) |
| **Giám sát liên tục** | Prometheus + Alertmanager + Grafana (chỉ lắng nghe giao diện nội bộ được xác thực), watchdog kiểm tra sức khỏe tự động |

---

## 5. Quyền của Chủ thể dữ liệu (Điều 9 Nghị định 13/2023/NĐ-CP)

Chủ thể dữ liệu có đầy đủ các quyền theo luật định, bao gồm:
1. Quyền được biết về hoạt động xử lý dữ liệu cá nhân;
2. Quyền đồng ý hoặc rút lại sự đồng ý;
3. Quyền truy cập để xem, chỉnh sửa hoặc yêu cầu chỉnh sửa dữ liệu cá nhân;
4. Quyền yêu cầu xóa dữ liệu cá nhân;
5. Quyền yêu cầu hạn chế xử lý hoặc phản đối xử lý dữ liệu cá nhân;
6. Quyền yêu cầu cung cấp dữ liệu cá nhân của bản thân;
7. Quyền khiếu nại, tố cáo, khởi kiện và yêu cầu bồi thường thiệt hại theo quy định pháp luật.

**Thời hạn và Quy trình tiếp nhận (72 giờ):**
- Đối với Người dùng cuối thuộc Khách hàng Doanh nghiệp: yêu cầu được gửi tới Quản trị viên Doanh nghiệp (Bên Kiểm soát). QTS Group hỗ trợ kỹ thuật để Bên Kiểm soát thực hiện yêu cầu (truy xuất, chỉnh sửa, khóa/xóa dữ liệu) trong vòng **72 giờ** kể từ khi nhận yêu cầu hợp lệ (Điều 14, 16, 17 NĐ 13/2023/NĐ-CP).
- Lưu ý: Việc rút lại sự đồng ý hoặc yêu cầu xóa dữ liệu định danh cơ bản có thể dẫn đến việc tài khoản không thể tiếp tục đăng nhập vào hệ thống công việc của doanh nghiệp.

---

## 6. Xử lý và Thông báo Vi phạm Bảo vệ Dữ liệu Cá nhân (Điều 23 NĐ 13/2023/NĐ-CP)

Khi phát hiện sự cố vi phạm quy định bảo vệ dữ liệu cá nhân (rò rỉ, truy cập trái phép hoặc mất mát dữ liệu):
1. QTS Group kích hoạt ngay quy trình ứng phó sự cố an ninh (cô lập thành phần ảnh hưởng, thu hồi token/phiên, xoay khóa bí mật trên Vault, bảo toàn nhật ký điều tra).
2. QTS Group thông báo cho Khách hàng Doanh nghiệp (Bên Kiểm soát) ngay khi xác minh sự cố và **không chậm quá 24 giờ** (để Khách hàng kịp thời hoàn thiện thông báo pháp lý).
3. Trong trường hợp QTS Group đóng vai trò Bên Kiểm soát hoặc được Khách hàng ủy quyền hỗ trợ, QTS Group phối hợp lập và gửi **Thông báo vi phạm theo Mẫu số 03** kèm Nghị định 13/2023/NĐ-CP tới **Cục An ninh mạng và phòng, chống tội phạm sử dụng công nghệ cao (A05) — Bộ Công An** trong thời hạn **không quá 72 giờ** kể từ khi xảy ra hành vi vi phạm.

---

## 7. Thời gian lưu trữ và Xóa dữ liệu

- **Dữ liệu tài khoản & nghiệp vụ:** Được lưu trữ trong suốt thời gian Hợp đồng giữa Khách hàng và QTS Group còn hiệu lực.
- **Sau khi chấm dứt hợp đồng / yêu cầu xóa hợp lệ:** Xóa dữ liệu vận hành trong vòng **30 ngày** sau thời hạn bàn giao (trừ trường hợp có yêu cầu **Tạm giữ pháp lý — Legal Hold** của cơ quan nhà nước có thẩm quyền).
- **Nhật ký kiểm toán an ninh (Audit Log):** Lưu giữ tối thiểu 12 tháng (hoặc theo yêu cầu tuân thủ chuyên ngành của Khách hàng) nhằm phục vụ truy vết sự cố.
- **Bản sao lưu mã hóa (Encrypted Backups):** Tự động luân chuyển và xóa vĩnh viễn sau tối đa **30 ngày**.

---

## 8. Chuyển dữ liệu cá nhân ra nước ngoài

Dữ liệu cốt lõi của QTS SSO và QSystem được ưu tiên lưu trữ trên hạ tầng máy chủ đặt tại Việt Nam. Trường hợp Khách hàng lựa chọn kích hoạt bất kỳ dịch vụ tích hợp phụ nào có máy chủ ngoài lãnh thổ Việt Nam (ví dụ: nhà cung cấp gửi email SMTP quốc tế hoặc Sentry Cloud), hai bên có trách nhiệm phối hợp lập **Hồ sơ đánh giá tác động chuyển dữ liệu cá nhân ra nước ngoài** gửi Bộ Công An (Cục A05) trong thời hạn 60 ngày theo **Điều 25 Nghị định 13/2023/NĐ-CP**.

---

## 9. Thông tin liên hệ Bộ phận Bảo vệ Dữ liệu Cá nhân (DPO)

- **Đơn vị:** Bộ phận An toàn Thông tin & Bảo vệ Dữ liệu Cá nhân — Công ty Cổ phần Tập đoàn QTS
- **Email tiếp nhận yêu cầu về dữ liệu cá nhân & sự cố an ninh:** `security@qtsgroup.vn` *(cập nhật email DPO chính thức nếu tách riêng)*
- **Địa chỉ trụ sở:** *(Điền địa chỉ đăng ký kinh doanh chính thức của QTS Group trước khi ban hành)*
