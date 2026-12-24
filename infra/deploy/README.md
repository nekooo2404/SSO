# Triển khai Enterprise SSO lên `192.168.1.101` qua Jump Server `103.75.185.136`

Bộ tệp trong thư mục này chuẩn hóa toàn bộ cấu hình và thao tác triển khai Enterprise SSO lên server nội bộ **`qtsserver` (`192.168.1.101` / WireGuard `10.0.0.2`)** thông qua gateway công khai **`103.75.185.136:24700` (WireGuard `10.0.0.1`)**, phục vụ công khai tại **`https://sso.qtsgroup.vn`**.

## 1. Kiến trúc mạng & đường đi triển khai

```text
Máy quản trị (Windows/Linux)
   │  SSH (port 24700)
   ▼
Gateway 103.75.185.136 (WireGuard 10.0.0.1)
   ├── TCP:80/443  ──(iptables DNAT)──▶ 10.0.0.2:80/443 (infra-caddy-1, Let's Encrypt TLS)
   ├── UDP:443     ──(Caddy HTTP/3)───▶ 10.0.0.2:8443 / 8444 (Caddyfile.gateway-103.snippet)
   └── SSH Tunnel  ───────────────────▶ 10.0.0.2:22 (qtsserver / LAN 192.168.1.101)
                                            └── /home/dev/SSO/infra/docker
                                                ├── docker-compose.yml
                                                ├── docker-compose.lan.yml
                                                └── nginx/nginx.lan.conf (8443/8444/8445)
```

## 2. Danh sách tệp cấu hình

| Tệp | Mục đích |
|---|---|
| `infra/docker/docker-compose.lan.yml` | Docker Compose overlay cho `qtsserver`: gán `KC_HOSTNAME=https://sso.qtsgroup.vn`, mở cổng `8443/8444/8445`, kết nối mạng `infra_default`. |
| `infra/docker/nginx/nginx.lan.conf` | Cấu hình Nginx cho `qtsserver`: tin cậy IP `10.0.0.1`, giữ `X-Forwarded-Port=443`, chặn `/actuator*` và `/metrics*` (`403`). |
| `infra/deploy/caddy/Caddyfile.qtsserver.snippet` | Block Caddy cho `infra-caddy-1` trên `192.168.1.101` (TCP:443 + Let's Encrypt). |
| `infra/deploy/caddy/Caddyfile.gateway-103.snippet` | Block Caddy cho gateway `103.75.185.136` (UDP:443 HTTP/3 QUIC, tránh lệch định tuyến Alt-Svc). |
| `infra/deploy/.env.deploy.example` | Mẫu biến kết nối jump host & server đích (**không chứa mật khẩu**). |
| `infra/deploy/ssh_config.example` | Mẫu OpenSSH `ProxyJump` (`ssh -F infra/deploy/ssh_config.example qtsserver-sso`). |
| `infra/deploy/deploy_via_jump.py` | Script Python triển khai tự động qua SSH jump tunnel (hỗ trợ `status`, `ui`, `services`, `full`, `--build-theme`, `--dry-run`). |
| `infra/deploy/deploy-qtsserver.ps1` | PowerShell wrapper chạy nhanh trên Windows. |

## 3. Thiết lập lần đầu trên máy cá nhân

1. Cài `paramiko` (nếu chưa có):
   ```powershell
   pip install paramiko
   ```
2. Sao chép tệp cấu hình cục bộ (đã được thêm vào `.gitignore`, **không bao giờ commit lên Git**):
   ```powershell
   Copy-Item infra/deploy/.env.deploy.example infra/deploy/.env.deploy
   ```
3. Điền thông tin đăng nhập (khuyến nghị dùng SSH key `SSO_JUMP_KEY` / `SSO_TARGET_KEY`, hoặc điền `SSO_JUMP_PASS` / `SSO_TARGET_PASS`) trong `infra/deploy/.env.deploy`.

## 4. Các lệnh triển khai thường dùng

- **Kiểm tra trạng thái cụm & endpoint public (read-only):**
  ```powershell
  .\infra\deploy\deploy-qtsserver.ps1 -Mode status
  ```
- **Xem trước thao tác (Dry-Run, không thay đổi server):**
  ```powershell
  .\infra\deploy\deploy-qtsserver.ps1 -Mode ui -BuildTheme -DryRun
  ```
- **Triển khai nhanh cập nhật UI (build theme JAR mới + rebuild `admin-portal` + restart `keycloak`, an toàn tuyệt đối cho `sso-vault`):**
  ```powershell
  .\infra\deploy\deploy-qtsserver.ps1 -Mode ui -BuildTheme
  ```
- **Triển khai cập nhật Backend + UI (rebuild `management-api`, `sso-worker`, `admin-portal`, `demo-crm`, `nginx` + restart `keycloak`, không đụng `sso-vault`):**
  ```powershell
  .\infra\deploy\deploy-qtsserver.ps1 -Mode services
  ```
- **Triển khai toàn bộ stack (lần đầu hoặc dựng mới hoàn toàn):**
  ```powershell
  .\infra\deploy\deploy-qtsserver.ps1 -Mode full -BuildTheme
  ```
  > **Lưu ý an toàn Vault:** `sso-vault` đang chạy chế độ dev in-memory. Luôn ưu tiên `-Mode ui` hoặc `-Mode services` khi cập nhật định kỳ để không làm mất secret đang lưu trong Vault; chỉ dùng `-Mode full` khi dựng mới hoặc đã có kế hoạch nạp lại Vault & đồng bộ client secret.
