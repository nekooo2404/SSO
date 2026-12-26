# QSystem Dedicated / Silo Multi-Enterprise Provisioning Kit

Mỗi doanh nghiệp chạy một cụm QSystem hoàn toàn độc lập (`postgres`, `redis`, `rustfs`, `meilisearch`, `api`, `worker`, `web` trong mạng nội bộ riêng) và kết nối về cùng hệ thống **QTS Enterprise SSO** qua mạng cầu `infra_default`.

## Cơ chế chống trùng & cách ly
- **Database / File / Cache / Search:** Mỗi doanh nghiệp có volume & mạng riêng (`qsystem-<slug>`), mã nhân sự (`NV-001`) hay email không bao giờ xung đột giữa các doanh nghiệp.
- **OIDC / Keycloak:** Mỗi doanh nghiệp tương ứng 1 Tenant / Realm riêng (`/realms/<slug>`) và 1 OIDC client riêng (`<slug>-qsystem-prod`).
- **HMAC HRM Sync:** Mỗi doanh nghiệp có khóa HMAC riêng lưu tại Vault `secret/sso/tenants/<slug>/hrm-hmac`.
- **RabbitMQ Lifecycle:** Mỗi Silo tiêu thụ queue riêng `sso.app.qsystem.<slug>.events` gắn routing key `<slug>.#`.

## Quy trình tạo doanh nghiệp mới (4 bước)
1. **Tạo Đơn vị trên QTS SSO Admin Portal** (`Đơn vị` → `Tạo đơn vị mới`, ví dụ slug `cty-a`).
2. **Đăng ký ứng dụng QSystem cho `cty-a`** trên SSO (`Ứng dụng kết nối`) và lấy `client_secret` + `app_id`.
3. **Kết nối HRM trên SSO** (`Đơn vị` → nút **Kết nối HRM** trên `cty-a`):
   - Địa chỉ QSystem API: `http://qsystem-cty-a-api:3001`
   - Sao chép khóa HMAC hiển thị 1 lần (`oneTimeHmacSecret`).
4. **Khởi tạo Silo QSystem trên server:**
   ```bash
   ./provision-silo.sh cty-a cty-a.qsystem.vn \
     --sso-app-id "<app_id>" \
     --client-secret "<client_secret>" \
     --hmac-secret "<oneTimeHmacSecret>" \
     --admin-email "director@cty-a.vn" \
     --admin-name "Giám đốc Công ty A" \
     --register-caddy
   ```

## Gỡ bỏ Silo
```bash
./deprovision-silo.sh cty-a            # Dừng container, giữ lại dữ liệu
./deprovision-silo.sh cty-a --purge-volumes  # Xóa hoàn toàn dữ liệu
```
