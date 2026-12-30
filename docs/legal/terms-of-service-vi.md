# ĐIỀU KHOẢN SỬ DỤNG DỊCH VỤ QTS SSO & QSYSTEM

> **Lưu ý pháp lý:** Đây là dự thảo tiêu chuẩn kỹ thuật – thương mại do đội ngũ kỹ thuật soạn thảo theo đúng kiến trúc thực tế của QTS SSO và QSystem. Doanh nghiệp cần rà soát và phê duyệt với bộ phận Pháp chế/Luật sư trước khi ban hành chính thức hoặc ký kết hợp đồng thương mại.

**Đơn vị cung cấp dịch vụ:** Công ty Cổ phần Tập đoàn QTS (**"QTS Group"**)  
**Phạm vi áp dụng:** Nền tảng Đăng nhập Một lần Tập trung (**QTS Enterprise SSO** tại `https://sso.qtsgroup.vn`) và Hệ thống Quản trị Doanh nghiệp (**QSystem** tại `https://qsystem.is-local.org`) cùng các ứng dụng tích hợp thuộc hệ sinh thái QTS.  
**Phiên bản:** 1.0 (Dự thảo thương mại hóa)

---

## Điều 1. Giải thích từ ngữ

1. **Dịch vụ:** Bao gồm QTS Enterprise SSO (định danh, xác thực OIDC/Passkey/MFA, phân quyền ứng dụng, quản trị vòng đời nhân sự) và các phân hệ QSystem mà Khách hàng đăng ký sử dụng theo Hợp đồng/Đơn đặt hàng.
2. **Khách hàng Doanh nghiệp ("Khách hàng"):** Tổ chức, doanh nghiệp ký kết Hợp đồng sử dụng Dịch vụ với QTS Group và được cấp một không gian định danh riêng biệt (Tenant / Doanh nghiệp).
3. **Chủ doanh nghiệp (Tenant Admin):** Người đại diện được Khách hàng chỉ định có quyền cao nhất trong phạm vi Doanh nghiệp của mình để quản lý nhân sự, phân quyền phần mềm/module và chỉ định Admin phần mềm.
4. **Người dùng cuối (End User):** Cán bộ, nhân viên hoặc cộng tác viên thuộc Khách hàng được cấp tài khoản truy cập Dịch vụ.
5. **Dữ liệu Khách hàng:** Toàn bộ thông tin tài khoản nhân sự, cơ cấu tổ chức, phân quyền, tài liệu, công việc và dữ liệu nghiệp vụ do Khách hàng hoặc Người dùng cuối tạo lập, tải lên hoặc đồng bộ vào Dịch vụ.

---

## Điều 2. Phạm vi cung cấp dịch vụ và Mô hình phân quyền

1. QTS Group cung cấp Dịch vụ theo mô hình SaaS (Software-as-a-Service) đa doanh nghiệp với cơ chế cô lập dữ liệu theo từng Doanh nghiệp (Realm riêng trên Keycloak và Row-Level Security trên cơ sở dữ liệu QSystem).
2. Phân cấp trách nhiệm quản trị:
   - **QTS Group (Superadmin nền tảng):** Vận hành hạ tầng, bảo mật nền tảng, khởi tạo Doanh nghiệp mới, kích hoạt gói thương mại/module đã mua và hỗ trợ kỹ thuật theo yêu cầu được xác thực.
   - **Khách hàng (Chủ doanh nghiệp & Admin phần mềm):** Toàn quyền và chịu trách nhiệm đối với việc tạo, cập nhật, phân quyền, đình chỉ hoặc thu hồi tài khoản nhân sự trong Doanh nghiệp của mình.
3. Khi Khách hàng thay đổi trạng thái nhân sự (khóa/nghỉ việc) hoặc thu hồi quyền ứng dụng trên QTS SSO, hệ thống sẽ tự động đồng bộ và thu hồi phiên đăng nhập của người dùng đó trên các ứng dụng tích hợp thông qua chuẩn **OpenID Connect Back-Channel Logout 1.0**.

---

## Điều 3. An toàn tài khoản và Nghĩa vụ của Khách hàng

1. Khách hàng có trách nhiệm:
   - Đảm bảo tính chính xác và hợp pháp của thông tin nhân sự được khởi tạo trên hệ thống.
   - Yêu cầu người dùng đổi mật khẩu tạm ngay trong lần đăng nhập đầu tiên và khuyến khích/bắt buộc bật xác thực đa yếu tố (**MFA — TOTP hoặc Passkey/Windows Hello/Touch ID**) đối với các tài khoản quản trị.
   - Thu hồi ngay tài khoản nhân sự khi nhân sự nghỉ việc hoặc thay đổi vị trí công tác.
   - Thông báo ngay cho QTS Group khi phát hiện dấu hiệu lộ lọt thông tin đăng nhập hoặc truy cập trái phép.
2. Các hành vi bị nghiêm cấm:
   - Sử dụng Dịch vụ để lưu trữ, phát tán nội dung vi phạm pháp luật Việt Nam.
   - Thực hiện quét lỗ hổng, kiểm thử xâm nhập (pentest), tấn công từ chối dịch vụ (DDoS) hoặc vượt cơ chế giới hạn tần suất (rate-limit) khi chưa có văn bản chấp thuận trước từ QTS Group.
   - Chia sẻ tài khoản quản trị dùng chung cho nhiều cá nhân làm sai lệch nhật ký kiểm toán (Audit Log).

---

## Điều 4. Cam kết chất lượng dịch vụ (SLA) và Bảo trì

1. Mức cam kết tính sẵn sàng của Dịch vụ được áp dụng minh bạch theo gói hạ tầng trong Hợp đồng:
   - **Gói Thử nghiệm / Pilot (Hạ tầng tiêu chuẩn):** Vận hành trên nguyên tắc nỗ lực tối đa (Best-Effort), mục tiêu sẵn sàng 99.0%–99.5%, sao lưu mã hóa hằng ngày (RPO ≤ 24 giờ, RTO 2–4 giờ). Không áp dụng điều khoản bồi hoàn SLA.
   - **Gói Doanh nghiệp (Enterprise Cloud HA):** Chỉ áp dụng sau khi Khách hàng đăng ký gói triển khai trên cụm hạ tầng dự phòng đa nút (Multi-Node Cloud HA). QTS Group cam kết độ sẵn sàng **99.9%/tháng** (thời gian gián đoạn ngoài kế hoạch không quá 43,8 phút/tháng), RPO ≤ 5 phút, RTO ≤ 15 phút.
2. **Bảo trì định kỳ:** QTS Group thông báo trước tối thiểu 48 giờ đối với bảo trì có kế hoạch (thực hiện ngoài giờ hành chính từ 23:00 đến 05:00 GMT+7). Thời gian bảo trì đã thông báo trước không tính vào thời gian gián đoạn SLA.
3. **Ngoại lệ SLA:** Không bao gồm sự cố do đường truyền Internet phía Khách hàng, thiết bị đầu cuối, lỗi cấu hình do Quản trị viên Khách hàng tự thực hiện, hoặc sự kiện bất khả kháng theo quy định pháp luật.

---

## Điều 5. Gói thương mại, Thời gian ân hạn và Tạm ngừng dịch vụ

1. Quy mô nhân sự tối đa (`max_users`), danh sách phần mềm/module được cấp và ngày hết hạn gói được thể hiện minh bạch trong Bảng điều khiển quản trị của Khách hàng.
2. **Thời gian ân hạn (Grace Period):** Khi gói dịch vụ hết hạn, Khách hàng có thời gian ân hạn mặc định **07 ngày lịch** (hoặc theo thỏa thuận trong Hợp đồng) để hoàn tất gia hạn mà không bị gián đoạn ngay lập tức.
3. **Chế độ Chỉ đọc (Read-Only) & Tạm khóa:** Sau khi kết thúc thời gian ân hạn mà chưa gia hạn, hệ thống có thể chuyển sang trạng thái hạn chế/chỉ đọc hoặc tạm khóa quyền đăng nhập mới nhưng vẫn giữ nguyên Dữ liệu Khách hàng trong tối thiểu **30 ngày** để Khách hàng gia hạn hoặc xuất dữ liệu.

---

## Điều 6. Sở hữu trí tuệ và Dữ liệu Khách hàng

1. QTS Group giữ toàn bộ quyền sở hữu trí tuệ đối với mã nguồn, giao diện, thiết kế, thương hiệu, tài liệu kỹ thuật của QTS SSO và QSystem.
2. Khách hàng giữ toàn quyền sở hữu đối với toàn bộ Dữ liệu Khách hàng. QTS Group không mua bán, chia sẻ hoặc khai thác Dữ liệu Khách hàng cho mục đích quảng cáo hay mục đích thương mại ngoài phạm vi cung cấp Dịch vụ.
3. Việc thu thập, lưu trữ và xử lý dữ liệu cá nhân tuân thủ tuyệt đối **Chính sách Bảo vệ Dữ liệu Cá nhân theo Nghị định 13/2023/NĐ-CP** và **Phụ lục Thỏa thuận Xử lý Dữ liệu (DPA)** đính kèm Hợp đồng.

---

## Điều 7. Chấm dứt dịch vụ, Bàn giao và Xóa dữ liệu

1. Khi Hợp đồng chấm dứt hoặc hết hạn mà không gia hạn:
   - Khách hàng có quyền yêu cầu xuất toàn bộ Dữ liệu Khách hàng ở định dạng tiêu chuẩn (JSON/CSV/SQL export) trong vòng **30 ngày** kể từ ngày chấm dứt.
   - Sau thời hạn bàn giao (hoặc ngay khi có xác nhận bằng văn bản của Khách hàng), QTS Group thực hiện quy trình vô hiệu hóa phiên, xóa dữ liệu khỏi hệ thống vận hành và ghi nhận nhật ký bàn giao/xóa dữ liệu, trừ trường hợp dữ liệu đang thuộc diện **Tạm giữ pháp lý (Legal Hold)** theo yêu cầu của cơ quan nhà nước có thẩm quyền.
   - Các bản sao lưu mã hóa chứa dữ liệu cũ sẽ tự động hết hạn và bị hủy hoàn toàn theo chu kỳ lưu giữ sao lưu (tối đa 30 ngày).

---

## Điều 8. Giới hạn trách nhiệm và Bất khả kháng

1. Trong phạm vi tối đa pháp luật Việt Nam cho phép, tổng trách nhiệm bồi thường của QTS Group đối với mọi khiếu nại phát sinh từ hoặc liên quan đến Hợp đồng sẽ không vượt quá tổng phí dịch vụ mà Khách hàng đã thực thanh toán cho QTS Group trong **12 tháng** gần nhất trước thời điểm phát sinh sự kiện.
2. Không bên nào phải chịu trách nhiệm đối với thiệt hại gián tiếp, tổn thất lợi nhuận dự kiến hoặc gián đoạn kinh doanh phát sinh từ sự kiện bất khả kháng (thiên tai, hỏa hoạn, sự cố hạ tầng viễn thông quốc gia, thay đổi chính sách pháp luật bắt buộc).

---

## Điều 9. Luật áp dụng và Giải quyết tranh chấp

Điều khoản này được điều chỉnh và giải thích theo pháp luật nước Cộng hòa Xã hội Chủ nghĩa Việt Nam. Mọi tranh chấp phát sinh ưu tiên giải quyết thông qua thương lượng trong vòng 30 ngày; trường hợp không đạt được thỏa thuận, tranh chấp sẽ được giải quyết tại Tòa án nhân dân có thẩm quyền tại Việt Nam (hoặc Trung tâm Trọng tài Quốc tế Việt Nam — VIAC theo thỏa thuận riêng trong Hợp đồng).
