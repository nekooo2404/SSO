# PHỤ LỤC THỎA THUẬN XỬ LÝ DỮ LIỆU CÁ NHÂN (DPA)

*(Đính kèm Hợp đồng cung cấp Dịch vụ QTS Enterprise SSO & QSystem — Tuân thủ Nghị định 13/2023/NĐ-CP)*

> **Lưu ý pháp lý:** Mẫu Phụ lục B2B sẵn sàng đính kèm hợp đồng doanh nghiệp. Đề nghị bộ phận Pháp chế rà soát thông tin pháp nhân hai bên và phụ lục danh sách Bên xử lý phụ trước khi ký kết.

---

## 1. Các Bên tham gia

- **Bên Kiểm soát dữ liệu cá nhân ("Bên A" / "Khách hàng"):** [Tên Doanh nghiệp Khách hàng], Mã số thuế: [MST], Địa chỉ: [Địa chỉ].
- **Bên Xử lý dữ liệu cá nhân ("Bên B" / "QTS Group"):** Công ty Cổ phần Tập đoàn QTS, Mã số thuế: [MST QTS], Địa chỉ: [Địa chỉ QTS].

---

## 2. Phạm vi, Đối tượng và Thời hạn Xử lý Dữ liệu

1. **Mục đích xử lý:** Vận hành hệ thống đăng nhập tập trung (QTS SSO), đồng bộ danh mục nhân sự/phân quyền và cung cấp các phân hệ QSystem theo Hợp đồng chính số `[Số Hợp đồng]`.
2. **Nhóm chủ thể dữ liệu:** Cán bộ, nhân viên, quản trị viên và cộng tác viên thuộc phạm vi quản lý của Bên A.
3. **Loại dữ liệu cá nhân:** Dữ liệu cá nhân cơ bản (họ tên, email, mã nhân viên, phòng ban, chức danh, phân quyền, nhật ký truy cập) và dữ liệu nghiệp vụ/nhạy cảm do Bên A chủ động nhập vào các phân hệ QSystem đã đăng ký.
4. **Thời hạn xử lý:** Tương ứng với hiệu lực của Hợp đồng chính cho đến khi hoàn tất bàn giao hoặc xóa toàn bộ dữ liệu theo Điều 7 Phụ lục này.

---

## 3. Nghĩa vụ của Bên Kiểm soát (Bên A)

1. Đảm bảo có đầy đủ cơ sở pháp lý và sự đồng ý hợp lệ của nhân sự/chủ thể dữ liệu theo Điều 11 Nghị định 13/2023/NĐ-CP trước khi đưa dữ liệu vào QTS SSO và QSystem.
2. Thực hiện lập và lưu giữ **Hồ sơ đánh giá tác động xử lý dữ liệu cá nhân (DPIA)** theo Điều 24 Nghị định 13/2023/NĐ-CP đối với hoạt động xử lý dữ liệu nhân sự của mình.
3. Quản lý chặt chẽ phân quyền quản trị viên nội bộ, chính sách mật khẩu/MFA và kịp thời khóa tài khoản nhân sự nghỉ việc.

---

## 4. Nghĩa vụ của Bên Xử lý (Bên B — QTS Group)

1. **Chỉ xử lý theo chỉ thị hợp pháp:** Chỉ tiếp nhận và xử lý dữ liệu cá nhân đúng phạm vi Hợp đồng và cấu hình quản trị của Bên A; tuyệt đối không sử dụng dữ liệu cho mục đích riêng hoặc chuyển giao trái phép cho bên thứ ba.
2. **Cam kết bảo mật nhân sự:** Đảm bảo mọi kỹ sư vận hành có quyền tiếp cận hạ tầng đều ký cam kết bảo mật thông tin (NDA), sử dụng xác thực đa yếu tố và mọi thao tác quản trị đều được ghi vết Audit Log.
3. **Duy trì biện pháp bảo vệ kỹ thuật:** Duy trì đầy đủ các lớp bảo mật đã nêu tại *Chính sách Bảo vệ Dữ liệu Cá nhân* (TLS 1.2/1.3, cô lập Realm & PostgreSQL RLS, HashiCorp Vault, Step-Up MFA, sao lưu mã hóa AES-256-CBC, giám sát Prometheus/Grafana và `send-default-pii: false` đối với tracking lỗi).
4. **Hỗ trợ thực hiện quyền chủ thể dữ liệu (72 giờ):** Phối hợp kịp thời khi Bên A nhận được yêu cầu truy cập, chỉnh sửa, hạn chế hoặc xóa dữ liệu từ chủ thể dữ liệu.
5. **Hỗ trợ lập Hồ sơ DPIA (Điều 24 NĐ 13/2023/NĐ-CP):** Cung cấp tài liệu kiến trúc bảo mật, danh mục biện pháp kỹ thuật và kết quả kiểm thử bảo mật cần thiết để Bên A hoàn thiện hồ sơ nộp cơ quan chức năng.

---

## 5. Bên Xử lý phụ (Sub-processors)

1. Bên A đồng ý cho phép Bên B sử dụng các nhà cung cấp hạ tầng thiết yếu phục vụ vận hành Dịch vụ (ví dụ: nhà cung cấp Data Center / Cloud IaaS tại Việt Nam, nhà cung cấp dịch vụ gửi email giao dịch SMTP nếu Bên A không tự cung cấp SMTP riêng).
2. Bên B cam kết thông báo bằng văn bản/email cho Bên A trước ít nhất **15 ngày** khi bổ sung hoặc thay đổi Bên xử lý phụ có tiếp cận dữ liệu cá nhân, đồng thời ràng buộc Bên xử lý phụ nghĩa vụ bảo vệ dữ liệu không thấp hơn Phụ lục này.
3. Trường hợp có hoạt động chuyển dữ liệu cá nhân ra nước ngoài qua Bên xử lý phụ, hai bên phối hợp tuân thủ thủ tục đánh giá tác động chuyển dữ liệu theo **Điều 25 Nghị định 13/2023/NĐ-CP**.

---

## 6. Thông báo Sự cố và Vi phạm Dữ liệu Cá nhân

1. Khi phát hiện sự cố an ninh ảnh hưởng đến Dữ liệu Cá nhân của Bên A, Bên B có nghĩa vụ:
   - Thông báo sơ bộ bằng văn bản/email cho đầu mối kỹ thuật và pháp chế của Bên A **trong vòng 24 giờ** kể từ khi xác nhận sự cố;
   - Cung cấp báo cáo chi tiết về phạm vi dữ liệu bị ảnh hưởng, nguyên nhân gốc rễ, biện pháp khắc phục tức thời và khuyến nghị phòng ngừa để Bên A hoàn tất **Thông báo vi phạm Mẫu số 03** gửi Cục A05 (Bộ Công An) trong hạn **72 giờ** theo Điều 23 Nghị định 13/2023/NĐ-CP.

---

## 7. Hoàn trả và Hủy dữ liệu khi chấm dứt Hợp đồng

1. Trong vòng **30 ngày** sau khi Hợp đồng chính chấm dứt, Bên B hỗ trợ xuất toàn bộ Dữ liệu Khách hàng của Bên A ở định dạng đọc được bằng máy (JSON/CSV/SQL) theo kênh bảo mật.
2. Sau khi Bên A xác nhận đã nhận đủ dữ liệu (hoặc hết thời hạn 30 ngày kể từ ngày chấm dứt mà không có yêu cầu gia hạn/Tạm giữ pháp lý), Bên B thực hiện xóa dữ liệu của Bên A trên hệ thống vận hành và cấp **Biên bản xác nhận xóa dữ liệu** khi Bên A yêu cầu. Bản sao lưu mã hóa chứa dữ liệu cũ sẽ tự động bị ghi đè/hủy theo chu kỳ lưu giữ tối đa 30 ngày.

---

## 8. Quyền kiểm tra và Đánh giá tuân thủ

Mỗi năm một lần (với thông báo trước tối thiểu 15 ngày làm việc), Bên A có quyền yêu cầu Bên B cung cấp báo cáo kiểm tra an ninh, kết quả kiểm thử chịu tải hoặc giải trình biện pháp bảo vệ dữ liệu thuộc phạm vi dịch vụ mà Bên A đang sử dụng, với điều kiện không làm ảnh hưởng đến hoạt động và bảo mật của các khách hàng khác trên nền tảng.

---

| ĐẠI DIỆN BÊN A (BÊN KIỂM SOÁT) | ĐẠI DIỆN BÊN B (BÊN XỬ LÝ — QTS GROUP) |
| --- | --- |
| *(Ký, ghi rõ họ tên và đóng dấu)* | *(Ký, ghi rõ họ tên và đóng dấu)* |
| Ngày: …… / …… / 202… | Ngày: …… / …… / 202… |
