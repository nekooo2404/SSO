# Runbook 04 — Security Incident Response & Break-Glass Operations

**Owner:** Security Operations (SOC), IAM Lead & Platform SRE  
**Scope:** Edge Nginx/Ingress, Keycloak, `management-api`, `sso-worker`, Vault, Pilot Apps (`demo-crm`, `QSystem`)  
**Reference:** Proposal v2.3 (Hình 09, 10, 11, 19, 21, 22) & Phase 4 Adversarial Security Suite (`verify-phase4-security.ps1`)

> **Nguyên tắc bất biến về Break-Glass `master` Realm (Proposal v2.3 Hard Invariant):**  
> Thông tin đăng nhập tài khoản break-glass của realm `master` (`secret/sso/keycloak/admin`) **chỉ được lưu trữ duy nhất trong HashiCorp Vault** (tuyệt đối không lưu trong Git, biến môi trường tĩnh, wiki hay máy cá nhân) và **BẮT BUỘC phải được xoay (rotate) ngay lập tức sau mỗi lần sử dụng khẩn cấp**, kèm biên bản audit & phê duyệt Security Lead.

---

## 1. Trigger / Alert Names

| Alert Name | Severity | PromQL / Condition | Incident Playbook |
|---|---|---|---|
| `BruteForceOrRateLimitSpike` | `warning` | 429 rate `> 1/s`, Keycloak `401\|403\|429 > 2/s`, `sso_jwt_rejected_total > 5/s`, hoặc `nginx_ingress_controller_requests{status="429"} > 1/s` for `1m` | Section 3A (Brute-Force & Credential Stuffing) |
| `JwtUnknownKidAttackStorm` | `critical` | `sum(rate(sso_jwt_rejected_total{reason="UNKNOWN_KID"}[5m])) > 0.5` for `1m` | Section 3B (Unknown-`kid` JWKS Cache-Busting DoS) |
| `SsrfProbeAttemptsDetected` | `critical` | `sum(increase(sso_probe_ssrf_blocked_total[5m])) > 0` for `0m` | Section 3C (SSRF Probe Attempt & Insider/Compromised Admin Triage) |
| `HrmBulkThrottleTriggered` | `warning` | `sum(increase(sso_hrm_bulk_throttled_total[5m])) > 0` for `1m` | Section 3D (HRM Sync Flood / Compromised HRM Credential) |
| **Leaked Client Secret / Refresh Token Replay / Compromised Tenant** | `critical` | SOC report, Vault audit anomaly, hoặc replay alert (`refreshTokenMaxReuse=0`) | Sections 3E, 3F, 3G |

---

## 2. Pre-Checks

1. **Tạo Incident Ticket (P0/P1), gán `Incident Commander`, và thu thập snapshot metrics trước khi chặn nguồn tấn công:**
   ```bash
   # Thu thập nhanh các counter bảo mật nội bộ (KHÔNG public qua Ingress)
   curl -s http://127.0.0.1:8081/actuator/prometheus | grep -E 'sso_hrm_bulk_throttled_total|http_server_requests_seconds_count'
   curl -s http://127.0.0.1:8082/actuator/prometheus | grep -E 'sso_probe_ssrf_blocked_total'
   curl -s http://127.0.0.1:8083/actuator/prometheus | grep -E 'sso_jwt_rejected_total|sso_bcl_received_total'
   curl -s http://127.0.0.1:9000/metrics | grep -E 'http_server_requests_seconds_count.*(token|certs|auth)'
   ```
2. **Xác nhận không có lộ bí mật trong log** (quy trình log redaction chặn raw Bearer JWT `eyJhbGci`, Vault token và client secret).
3. **Kiểm tra trạng thái khóa bảo vệ đang bật sẵn:**
   - Nginx tách riêng 7 quota zone (`login_zone: 20r/s`, `refresh_zone: 50r/s`, `jwks_zone: 30r/s`, `admin_zone: 10r/s`, `mgmt_api_zone: 30r/s`, `hrm_sync_zone: 20r/s`, `bcl_zone: 20r/s`), ghi đè `X-Forwarded-For` bằng `$remote_addr`, giới hạn body `1m`, trả `403` cho `/actuator` & `/metrics`.
   - Keycloak bật `bruteForceProtected=true` (`failureFactor=5`), `revokeRefreshToken=true`, `refreshTokenMaxReuse=0`, và chặn hoàn toàn Password Grant trên mọi app client.

---

## 3. Step-by-Step Incident Playbooks with Exact Commands

### 3A. Brute-Force / Credential Stuffing Surge (`BruteForceOrRateLimitSpike`)

1. **Xác định IP nguồn và endpoint bị nhắm tới từ Nginx Ingress access logs:**
   ```bash
   kubectl -n ingress-nginx logs -l app.kubernetes.io/name=ingress-nginx --since=15m | \
     grep -E ' 429 | 401 |login-actions|/protocol/openid-connect/(auth|token)' | \
     awk '{print $1, $7, $9}' | sort | uniq -c | sort -nr | head -n 20
   ```
2. **Xác nhận quota isolation vẫn bảo vệ người dùng hợp lệ:**
   - `login_zone` (`20 r/s`) trả `429` + `Retry-After: 5` trong khi `refresh_zone` (`50 r/s`) và `jwks_zone` (`30 r/s`) vẫn phục vụ `200 OK` cho các phiên đang hoạt động (đã kiểm chứng tại Drill L3).
3. **Kiểm tra danh sách tài khoản bị Keycloak khóa tạm bởi brute-force detector:**
   ```bash
   curl -sk -H "Authorization: Bearer $KC_TOKEN" \
     "$KC_BASE/admin/realms/$REALM/attack-detection/brute-force/users/${USER_ID}" | jq .
   ```
4. **Chặn dải IP/ASN tấn công ở WAF / Ingress `denylist-source-range`** nếu nguồn tấn công phân tán vượt giới hạn per-IP:
   ```bash
   kubectl -n enterprise-sso annotate ingress enterprise-sso-login \
     nginx.ingress.kubernetes.io/denylist-source-range="<ATTACKER_CIDR_1>,<ATTACKER_CIDR_2>" --overwrite
   ```
5. **Mở khóa cho nạn nhân hợp lệ bị khóa nhầm (chỉ sau khi xác minh danh tính):**
   ```bash
   curl -sk -X DELETE -H "Authorization: Bearer $KC_TOKEN" \
     "$KC_BASE/admin/realms/$REALM/attack-detection/brute-force/users/${USER_ID}"
   ```

---

### 3B. Unknown-`kid` JWT Cache-Busting DoS (`JwtUnknownKidAttackStorm`)

1. **Xác minh đây là tấn công chứ không phải xoay khóa thiếu phối hợp:**
   - Kiểm tra xem có ticket xoay khóa ([Runbook 01](./01-key-rotation.md)) đang mở hay không và đối chiếu `kid` hiện hành trên `/realms/<realm>/protocol/openid-connect/certs`.
   - Kiểm tra tỷ lệ fetch `/certs` trên Keycloak (`:9000/metrics`) — nhờ **negative cache cho `kid` lạ + `30s` forced-refresh cooldown** trong `sso-java-sdk` và `QSystem`, lượng gọi `/certs` phải gần như bằng `0` (Phase 4 L2: `+1` fetch cho `600` unknown-`kid` requests).
2. **Xác nhận Nginx `jwks_zone` (`30 r/s`, burst `60`) không bị bão hòa và ứng dụng trả `401 UNKNOWN_KID` (0 lỗi `5xx`).**
3. **Chặn IP/client gửi bão JWT giả mạo tại WAF/Ingress** và trích xuất `sub`/`jti`/`kid` mẫu từ log ứng dụng (đã redact chữ ký) để lập hồ sơ SOC.

---

### 3C. SSRF Probe Alert (`SsrfProbeAttemptsDetected`)

Alert này có `for: 0m` (kích hoạt tức thì ngay khi `sso_probe_ssrf_blocked_total` tăng).

1. **Truy vết ngay ai đã khai báo target vi phạm (FQDN/CIDR/redirect trỏ tới `169.254.169.254`, `127.0.0.1`, link-local, RFC1918 không nằm trong allowlist):**
   ```sql
   -- Kiểm tra app_ip_configs vừa bị sso-worker chặn SSRF
   SELECT c.id AS config_id, a.tenant_id, a.client_id, a.fqdn, c.service_cidrs,
          c.port, c.health_path, c.probe_status, c.probe_last_error, c.updated_at
   FROM app_ip_configs c
   JOIN applications a ON a.id = c.application_id
   WHERE c.probe_status = 'FAILED'
     AND LOWER(COALESCE(c.probe_last_error, '')) LIKE '%blocked%'
   ORDER BY c.updated_at DESC
   LIMIT 20;

   -- Truy vết actor từ audit_logs & approval_requests
   SELECT created_at, actor_iss, actor_sub, action, target_id, outcome, details_json
   FROM audit_logs
   WHERE action IN ('APP_REGISTER', 'APP_IP_CHANGE', 'APPROVAL_APPROVE')
   ORDER BY created_at DESC
   LIMIT 20;
   ```
2. **Xác minh lớp phòng thủ chiều sâu (Defense-in-Depth) của `sso-worker` vẫn nguyên vẹn:**
   - Kiểm tra NetworkPolicy `enterprise-sso-sso-worker` đang chặn tuyệt đối egress `8200` (Vault), `8080` (Keycloak), `169.254.169.254/32`, `127.0.0.0/8`, `fe80::/10`, `fc00::/7`:
     ```bash
     kubectl -n enterprise-sso get networkpolicy enterprise-sso-sso-worker -o yaml
     ```
   - Xác minh pod `sso-worker` có **ZERO** biến môi trường/Secret liên quan Vault hoặc Keycloak.
3. **Thu hồi phiên và đình chỉ `admin_bindings`** của tài khoản Maker/Checker nếu xác định là hành vi cố ý hoặc tài khoản Admin bị chiếm quyền.

---

### 3D. HRM Inbound Flood / Suspected Compromised HRM Credential (`HrmBulkThrottleTriggered`)

1. Kiểm tra `audit_logs` và log `management-api` đối với `/api/v1/hrm/identity-events` (tìm các mã `401` sai HMAC, `400` batch > 500, hoặc `429` vượt `600 events/min`).
2. Nếu nghi ngờ lộ HRM OAuth2 client secret hoặc HMAC signing key:
   - Vô hiệu hóa tạm client `hrm-sync-client` trên realm `platform` trong Keycloak.
   - Xoay bí mật trong Vault: cập nhật cả đường dẫn dev/compose (`secret/sso/platform/hrm-sync` và `secret/sso/hrm/hmac`) và đường dẫn K8s External Secrets Operator (`secret/sso/management-api/hrm`), đồng bộ ExternalSecret, cập nhật phía HRM, rồi kích hoạt lại client `hrm-sync-client`.

---

### 3E. Leaked OIDC Client Secret or Refresh Token Replay

1. **Refresh Token Replay (`refreshTokenMaxReuse=0`):**
   - Keycloak tự động thu hồi toàn bộ phiên liên quan ngay khi phát hiện RT cũ bị dùng lại (đã kiểm chứng tại A2.2).
   - Kiểm tra Keycloak Login Events (`REFRESH_TOKEN_ERROR`) để xác định `userId`, `sessionId`, `ipAddress` và cảnh báo người dùng đổi mật khẩu / kiểm tra thiết bị MFA.
2. **Lộ Confidential Client Secret (ví dụ `demo-crm`, `qsystem-pilot`, `admin-portal`):**
   - Tạo secret mới trên Keycloak client:
     ```bash
     NEW_SECRET=$(curl -sk -X POST -H "Authorization: Bearer $KC_TOKEN" \
       "$KC_BASE/admin/realms/$REALM/clients/${CLIENT_UUID}/client-secret" | jq -r '.value')
     ```
   - Ghi ngay vào Vault KV v2 (`VaultSecretStore` path chuẩn):
     ```bash
     vault kv put "secret/sso/tenants/${REALM}/clients/${CLIENT_ID}" client_secret="$NEW_SECRET"
     ```
   - Kích hoạt đồng bộ ExternalSecret (`kubectl -n enterprise-sso annotate externalsecret <name> force-sync=$(date +%s) --overwrite`), rolling restart ứng dụng đích, và thu hồi toàn bộ phiên cũ của client đó.

---

### 3F. Emergency Global Logout & Tenant Decommission Freeze

1. **Thu hồi phiên khẩn cấp cho 1 người dùng (Global Logout — Hình 19):**
   - Qua **Admin Portal** (phiên BFF) hoặc `management-api` (yêu cầu step-up MFA `auth_time <= 900s`; nếu dùng Bearer token phải có `aud=sso-management-admin-api` và `scope=sso:admin`, và `SSO_ADMIN_BEARER_ENABLED=true`):
     ```bash
     curl -sk -X POST "https://admin.sso.local/api/v1/admin/users/${USER_RECORD_ID}/revoke-sessions" \
       -H "Authorization: Bearer $ADMIN_TOKEN" \
       -H "Content-Type: application/json" \
       -d '{"reason":"P1 security incident containment"}'
     ```
   - Luồng này đồng thời thu hồi phiên Keycloak (kích hoạt OIDC Back-Channel Logout — theo dõi `sso_bcl_received_total`) **VÀ** ghi outbox `SESSION_REVOKED` qua `sso.lifecycle.exchange` cho các app offline. Nếu có app offline chưa ACK, trạng thái sẽ giữ `GLOBAL_LOGOUT_PENDING` (theo dõi theo [Runbook 02](./02-dlq-and-outbox-recovery.md)).
2. **Đóng băng khẩn cấp toàn bộ một Tenant (Tenant Decommission / Freeze — Hình 09):**
   - Khởi tạo yêu cầu Maker-Checker `POST /api/v1/admin/tenants/${TENANT_ID}/decommission` và phê duyệt bởi Checker khác (`GLOBAL_ADMIN` / `SECURITY_APPROVER`).
   - Hệ thống sẽ khóa login trên realm mục tiêu và phát `TENANT_DISABLED` tới mọi ứng dụng (lưu ý: `TENANT_DISABLED` có độ ưu tiên cao hơn `USER_ENABLED` — không thể bị ghi đè mở lại bởi HRM event).
   - Bật cờ `legal_hold = TRUE` trên `tenants` hoặc `identity_records` để **đóng băng xóa dữ liệu** phục vụ điều tra pháp chứng (forensics):
     ```sql
     UPDATE tenants SET legal_hold = TRUE, updated_at = NOW() WHERE id = '<TENANT_UUID>';
     ```

---

### 3G. `master` Realm Break-Glass Access & Mandatory Post-Incident Rotation

Chỉ sử dụng khi toàn bộ quy trình `platform` realm / `management-api` / Admin Portal không thể truy cập trong sự cố P0.

1. **Truy xuất thông tin Break-Glass từ Vault (có ghi Vault Audit Log):**
   ```bash
   vault kv get secret/sso/keycloak/admin
   ```
2. **Thực hiện đúng thao tác cứu hộ tối thiểu** với sự chứng kiến của người thứ 2 (four-eyes), ghi rõ `incident_id` và timestamp mọi lệnh thực thi.
3. **BẮT BUỘC XOAY MẬT KHẨU BREAK-GLASS NGAY LẬP TỨC SAU KHI ĐÓNG SỰ CỐ:**
   ```bash
   # 1. Sinh mật khẩu mới 32 ký tự ngẫu nhiên an toàn
   NEW_BG_PASS=$(openssl rand -base64 32 | tr -d '\n')

   # 2. Cập nhật mật khẩu trên Keycloak master realm cho tài khoản break-glass
   BG_USER=$(vault kv get -field=username secret/sso/keycloak/admin)
   BG_USER_ID=$(curl -sk -H "Authorization: Bearer $KC_TOKEN" \
     "$KC_BASE/admin/realms/master/users?username=${BG_USER}&exact=true" | jq -r '.[0].id')

   curl -sk -i -X PUT "$KC_BASE/admin/realms/master/users/${BG_USER_ID}/reset-password" \
     -H "Authorization: Bearer $KC_TOKEN" \
     -H "Content-Type: application/json" \
     -d "{\"type\":\"password\",\"value\":\"${NEW_BG_PASS}\",\"temporary\":false}"

   # 3. Lưu phiên bản mới vào HashiCorp Vault KV v2 và thu hồi toàn bộ phiên master cũ
   vault kv put secret/sso/keycloak/admin username="${BG_USER}" password="${NEW_BG_PASS}" rotated_at="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
   curl -sk -X POST -H "Authorization: Bearer $KC_TOKEN" "$KC_BASE/admin/realms/master/logout-all"

   # 4. Xóa biến khỏi môi trường shell
   unset NEW_BG_PASS KC_TOKEN
   ```

---

## 4. Rollback Procedure

- **Gỡ bỏ IP denylist tạm thời sau khi đợt tấn công kết thúc:**
  ```bash
  kubectl -n enterprise-sso annotate ingress enterprise-sso-login \
    nginx.ingress.kubernetes.io/denylist-source-range-
  ```
- **Khôi phục client `hrm-sync-client` sau khi xoay xong secret:** bật lại `enabled=true` trên Keycloak và xác nhận HRM đồng bộ lại qua `Idempotency-Key` không mất sự kiện.
- **Lưu ý không rollback:** Không bao giờ quay về client secret, HMAC key hoặc mật khẩu break-glass `master` đã bị nghi lộ.

---

## 5. Verification Criteria

- [ ] Tất cả 4 cảnh báo bảo mật (`BruteForceOrRateLimitSpike`, `JwtUnknownKidAttackStorm`, `SsrfProbeAttemptsDetected`, `HrmBulkThrottleTriggered`) đã về trạng thái bình thường.
- [ ] Mật khẩu break-glass `master` (nếu có sử dụng) đã tăng version trong Vault (`vault kv metadata get secret/sso/keycloak/admin`) và phiên `master` cũ đã bị thu hồi.
- [ ] Không có raw Bearer JWT, Vault token hay client secret xuất hiện trong container logs.
- [ ] Trên staging/pre-prod, tái kiểm chứng toàn bộ ma trận phòng thủ A1–A5:
  ```powershell
  powershell -ExecutionPolicy Bypass -File infra/docker/tests/verify-phase4-security.ps1
  ```

---

## 6. Audit / Escalation Notes

- **Audit Trail:** Xuất toàn bộ `audit_logs` theo `correlation_id` / `tenant_id`, Keycloak Events, Vault Audit Logs và Nginx Access Logs vào kho lưu trữ bất biến (WORM/SIEM) tối thiểu theo chính sách retention của doanh nghiệp.
- **Escalation Matrix:**
  - `SsrfProbeAttemptsDetected` hoặc rò rỉ `master` break-glass → **CISO / SOC Lead ngay lập tức (P0, SLA phản hồi < 15 phút)**.
  - Nghi ngờ lộ private key ký JWT của realm → Kích hoạt song song **Section 3B của [Runbook 01](./01-key-rotation.md)**.
  - Bão tấn công vượt năng lực Nginx Ingress → Leo thang **Network Security / DDoS Mitigation (Upstream WAF / ISP Scrubbing)**.
