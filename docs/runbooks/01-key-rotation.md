# Runbook 01 — Zero-Downtime & Emergency Key Rotation (RSA / ES256)

**Owner:** Platform SRE & Identity Security Team  
**Scope:** Keycloak Realms (`platform`, `<tenant-slug>` e.g., `cty-b`) — Enterprise SSO Platform (Proposal v2.3, Hình 21)  
**Target Zero-Downtime Cutover:** `< 1s` (Phase 4 F4 baseline: `0.12s`, `0` restarts, `RPO = 0`)

---

## 1. Trigger / Alert Names

| Trigger / Alert Name | Severity | PromQL / Condition | Action Path |
|---|---|---|---|
| **Routine 90-Day Scheduled Rotation** | Planned Change | Calendar schedule (every 90 days per realm) | Section 3A (Zero-Downtime Routine Rotation) |
| `JwksRefreshFailureOrStaleActive` | `critical` | `sum(increase(sso_jwt_rejected_total{reason="JWKS_UNAVAILABLE"}[5m])) > 0` for `1m` | Verify Keycloak `/certs` reachability, JWKS cache stale window, and Nginx `jwks_zone` before touching keys |
| `JwtUnknownKidAttackStorm` | `critical` | `sum(rate(sso_jwt_rejected_total{reason="UNKNOWN_KID"}[5m])) > 0.5` for `1m` | Distinguish genuine uncoordinated key rotation from unknown-`kid` JWT DoS (see also [Runbook 04](./04-security-incident-response.md)) |
| **Compromised Realm Private Key (P0)** | `critical` | Suspected private-key disclosure or signing compromise | Section 3B (Emergency Compromised-Key Rotation) |

---

## 2. Pre-Checks

Trước khi thực hiện xoay khóa (key rotation), operator bắt buộc kiểm tra:

1. **Xác nhận sức khỏe Keycloak & endpoint JWKS (`/certs`) và metrics (`:9000/metrics`, `/actuator/prometheus`):**
   ```bash
   # Kubernetes (Single-Cluster 3-Node HA, namespace enterprise-sso)
   # Lưu ý: image Keycloak 26 (UBI9-micro) không cài sẵn curl; dùng port-forward từ máy operator (hoặc bash /dev/tcp)
   kubectl -n enterprise-sso get pods -l app.kubernetes.io/component=keycloak
   kubectl -n enterprise-sso port-forward svc/enterprise-sso-keycloak 9000:9000 &
   PF_PID=$!
   curl -sf http://127.0.0.1:9000/health/ready
   curl -sf http://127.0.0.1:9000/metrics | grep 'http_server_requests_seconds_count.*certs'
   kill "$PF_PID"

   # Hoặc kiểm tra trực tiếp không cần port-forward bằng bash /dev/tcp (giống docker-compose.yml):
   kubectl -n enterprise-sso exec deploy/enterprise-sso-keycloak -- \
     bash -c 'exec 3<>/dev/tcp/127.0.0.1/9000; printf "GET /health/ready HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n" >&3; cat <&3'

   # Local Docker Compose / Staging
   curl -sk -H "Host: login.sso.local" https://localhost/realms/cty-b/protocol/openid-connect/certs | jq '.keys[] | {kid, alg, use, kty}'
   curl -s http://127.0.0.1:9000/metrics | grep 'certs'
   curl -s http://127.0.0.1:8083/actuator/prometheus | grep -E 'sso_jwt_rejected_total|sso_bcl_received_total'
   ```
2. **Xác nhận không có cảnh báo `JwksRefreshFailureOrStaleActive` đang firing** và không có sự cố mạng tới Nginx `jwks_zone` (`30 r/s`, burst `60`).
3. **Nắm rõ các thông số TTL baseline (Proposal v2.3 §3):**
   - Access Token TTL: **5 phút (`300s`)**.
   - JWKS cache TTL tại ứng dụng: **`15–60 phút`** (`demo-crm`: `30m`, `QSystem`: `5m`); forced-refresh cooldown: **`30s`**; negative cache cho `kid` lạ: ngắn hạn để chống JWKS cache-busting.
   - **Cửa sổ chồng lấn tối thiểu (Routine Rotation Overlap Window):** `>= 2 × Access Token TTL + JWKS Cache TTL` (tối thiểu `2 × 5m + 60m = 70 phút` cho cấu hình tối đa, hoặc `>= 40 phút` nếu toàn bộ app trong realm dùng JWKS TTL `<= 30m`).
4. **Lấy Keycloak Admin token thông qua Vault (chỉ dùng tài khoản dịch vụ/break-glass hợp lệ, có ticket & `operation_id`):**
   ```bash
   export KC_BASE="https://login.sso.local"
   export REALM="cty-b"
   KC_ADMIN_USER=$(vault kv get -field=username secret/sso/keycloak/admin)
   KC_ADMIN_PASS=$(vault kv get -field=password secret/sso/keycloak/admin)

   KC_TOKEN=$(curl -sk -X POST "$KC_BASE/realms/master/protocol/openid-connect/token" \
     -H "Content-Type: application/x-www-form-urlencoded" \
     --data-urlencode "grant_type=password" \
     --data-urlencode "client_id=admin-cli" \
     --data-urlencode "username=$KC_ADMIN_USER" \
     --data-urlencode "password=$KC_ADMIN_PASS" | jq -r '.access_token')
   ```
   > **Lưu ý bảo mật:** Không bao giờ log biến `$KC_TOKEN` hoặc `$KC_ADMIN_PASS`. Nếu sử dụng break-glass `master` credentials trong tình huống khẩn cấp, bắt buộc xoay mật khẩu ngay sau sự cố theo [Runbook 04](./04-security-incident-response.md).

---

## 3. Step-by-Step Procedure with Exact Commands

### 3A. Routine 90-Day Zero-Downtime Key Rotation (RSA / ES256)

Quy trình giữ song song khóa cũ (`kid1`) ở trạng thái `PASSIVE` và khóa mới (`kid2`) ở trạng thái `ACTIVE` để toàn bộ Access Token đang lưu hành vẫn hợp lệ **không cần restart bất kỳ ứng dụng nào**.

#### Bước 1 — Ghi nhận khóa `ACTIVE` hiện tại (`kid1`) và `realmId`
```bash
REALM_ID=$(curl -sk -H "Authorization: Bearer $KC_TOKEN" \
  "$KC_BASE/admin/realms/$REALM" | jq -r '.id')

curl -sk -H "Authorization: Bearer $KC_TOKEN" \
  "$KC_BASE/admin/realms/$REALM/keys" | \
  jq '.keys[] | select(.algorithm=="RS256" or .algorithm=="ES256") | {kid, algorithm, status, providerId, providerPriority}'
```
Lưu lại `OLD_KID` (`kid1`) và `OLD_COMPONENT_ID` (`providerId` của khóa cũ) vào change ticket.

#### Bước 2 — Tạo Key Provider mới với `priority=200` (cao hơn mặc định `100`)
- **Với RS256 (mặc định chuẩn Proposal v2.3):**
  ```bash
  ROTATION_DATE=$(date -u +%Y%m%d)
  curl -sk -i -X POST "$KC_BASE/admin/realms/$REALM/components" \
    -H "Authorization: Bearer $KC_TOKEN" \
    -H "Content-Type: application/json" \
    -d "{
      \"name\": \"rsa-generated-rot-${ROTATION_DATE}\",
      \"providerId\": \"rsa-generated\",
      \"providerType\": \"org.keycloak.keys.KeyProvider\",
      \"parentId\": \"${REALM_ID}\",
      \"config\": {
        \"priority\": [\"200\"],
        \"enabled\": [\"true\"],
        \"active\": [\"true\"],
        \"algorithm\": [\"RS256\"],
        \"keySize\": [\"2048\"]
      }
    }"
  ```
- **Hoặc nếu xoay/nâng cấp sang ES256 (ECDSA P-256):**
  ```bash
  curl -sk -i -X POST "$KC_BASE/admin/realms/$REALM/components" \
    -H "Authorization: Bearer $KC_TOKEN" \
    -H "Content-Type: application/json" \
    -d "{
      \"name\": \"ecdsa-generated-rot-${ROTATION_DATE}\",
      \"providerId\": \"ecdsa-generated\",
      \"providerType\": \"org.keycloak.keys.KeyProvider\",
      \"parentId\": \"${REALM_ID}\",
      \"config\": {
        \"priority\": [\"200\"],
        \"enabled\": [\"true\"],
        \"active\": [\"true\"],
        \"algorithm\": [\"ES256\"],
        \"ecdsaEllipticCurveKey\": [\"P-256\"]
      }
    }"
  ```

#### Bước 3 — Xác minh `/certs` chứa CẢ `kid1` (cũ) và `kid2` (mới)
```bash
curl -sk "$KC_BASE/realms/$REALM/protocol/openid-connect/certs" | \
  jq '.keys[] | select(.use=="sig") | {kid, alg, kty}'
```
Kiểm tra:
- `kid2` đang ở trạng thái `ACTIVE` trong `/admin/realms/$REALM/keys` (dùng để ký mọi token mới phát hành).
- `kid1` vẫn xuất hiện trong `/certs` ở trạng thái `PASSIVE` (dùng để xác minh các token cũ còn hạn).
- Các ứng dụng (`demo-crm`, `QSystem`, các service dùng `sso-java-sdk`) khi gặp token có `kid2` sẽ tự động single-flight refresh JWKS và trả `200 OK` mà **không cần restart**.

#### Bước 4 — Chờ hết cửa sổ chồng lấn (`>= 2 × Access Token TTL + JWKS Cache TTL`)
- Chờ tối thiểu **70 phút** (với Access Token `5m` và JWKS TTL tối đa `60m`) để đảm bảo:
  1. Toàn bộ Access Token ký bằng `kid1` đã hết hạn hoàn toàn.
  2. Mọi ứng dụng đã hoàn tất chu kỳ refresh JWKS tự nhiên chứa `kid2`.
- Theo dõi Grafana / Prometheus trong suốt cửa sổ này: `sso_jwt_rejected_total{reason="UNKNOWN_KID"}` và `sso_jwt_rejected_total{reason="JWKS_UNAVAILABLE"}` không được tăng bất thường.

#### Bước 5 — Chuyển khóa cũ sang `active=false` (Passive xác nhận), sau đó `enabled=false`
```bash
# Lấy cấu hình đầy đủ của component cũ trước khi PUT
OLD_COMP_JSON=$(curl -sk -H "Authorization: Bearer $KC_TOKEN" \
  "$KC_BASE/admin/realms/$REALM/components/$OLD_COMPONENT_ID")

# 5a. Đặt active=false (giữ enabled=true để chỉ verify, không ký mới)
echo "$OLD_COMP_JSON" | jq '.config.active = ["false"] | .config.enabled = ["true"]' | \
  curl -sk -i -X PUT "$KC_BASE/admin/realms/$REALM/components/$OLD_COMPONENT_ID" \
    -H "Authorization: Bearer $KC_TOKEN" -H "Content-Type: application/json" --data-binary @-

# 5b. Sau khi xác nhận không còn token kid1 lưu hành, vô hiệu hóa hẳn (enabled=false) để gỡ khỏi /certs
echo "$OLD_COMP_JSON" | jq '.config.active = ["false"] | .config.enabled = ["false"]' | \
  curl -sk -i -X PUT "$KC_BASE/admin/realms/$REALM/components/$OLD_COMPONENT_ID" \
    -H "Authorization: Bearer $KC_TOKEN" -H "Content-Type: application/json" --data-binary @-
```
Xác minh `kid1` đã biến mất khỏi `/realms/$REALM/protocol/openid-connect/certs` và `kid2` vẫn còn.

#### Bước 6 — Xóa vĩnh viễn component khóa cũ sau giai đoạn quan sát (24h)
```bash
curl -sk -i -X DELETE "$KC_BASE/admin/realms/$REALM/components/$OLD_COMPONENT_ID" \
  -H "Authorization: Bearer $KC_TOKEN"
```

---

### 3B. Emergency Compromised-Key Rotation (P0 — Immediate Revocation)

Áp dụng khi nghi ngờ private key của realm bị rò rỉ. **Ưu tiên vô hiệu hóa ngay lập tức mọi token ký bằng `kid1`**, chấp nhận gián đoạn ngắn buộc user đăng nhập lại.

1. **Tạo ngay khóa mới (`priority=200`)** theo Bước 2 của Mục 3A và xác nhận `kid2` đã xuất hiện trên `/certs`.
2. **Vô hiệu hóa NGAY LẬP TỨC khóa bị lộ (`enabled=false`, `active=false`)** — KHÔNG chờ cửa sổ 70 phút:
   ```bash
   echo "$OLD_COMP_JSON" | jq '.config.active = ["false"] | .config.enabled = ["false"]' | \
     curl -sk -i -X PUT "$KC_BASE/admin/realms/$REALM/components/$OLD_COMPONENT_ID" \
       -H "Authorization: Bearer $KC_TOKEN" -H "Content-Type: application/json" --data-binary @-
   ```
3. **Thu hồi toàn bộ phiên SSO trong realm (`logout-all`) để ép phát Back-Channel Logout (`sso_bcl_received_total`) và vô hiệu hóa Refresh Token:**
   ```bash
   curl -sk -i -X POST "$KC_BASE/admin/realms/$REALM/logout-all" \
     -H "Authorization: Bearer $KC_TOKEN"
   ```
   - Đồng thời phát `TENANT_DISABLED` hoặc thu hồi session qua `management-api` nếu cần phong tỏa cục bộ tại các app offline (xem [Runbook 04](./04-security-incident-response.md)).
4. **Ép ứng dụng làm mới JWKS cache ngay lập tức (loại bỏ `kid1` khỏi bộ nhớ app mà không chờ hết TTL 30 phút):**
   - Sau tối thiểu `30s` kể từ lần refresh JWKS gần nhất (hết cửa sổ `jwksForceRefreshCooldown`), gửi một probe JWT có `kid` lạ tới từng ứng dụng (hoặc rolling restart pod ứng dụng nếu có nhu cầu xóa cache tức thì `0s`):
     ```bash
     # Cách 1 (Zero-Restart): Sau >30s cooldown, kiểm chứng token kid1 trả 401 sau forced refresh
     # (Kỹ thuật này đã được kiểm chứng tự động trong infra/docker/tests/verify-phase4-load-failover.ps1 Drill F4)

     # Cách 2 (Immediate Cache Flush trên K8s nếu đang P0):
     kubectl -n enterprise-sso rollout restart deploy/demo-crm deploy/enterprise-sso-management-api
     ```
5. **Xác minh mọi token cũ ký bởi `kid1` đều bị từ chối với `HTTP 401`** trên toàn bộ ứng dụng, sau đó xóa hẳn `OLD_COMPONENT_ID` và lập biên bản sự cố an ninh (Audit).

---

## 4. Rollback Procedure

Nếu phát hiện ứng dụng legacy/pilot không đọc được `kid2` (ví dụ lỗi thuật toán ES256 hoặc lỗi TLS/JWKS fetch gây tăng `sso_jwt_rejected_total{reason="JWKS_UNAVAILABLE"}`):

1. **Bật lại khóa cũ (`kid1`) ngay lập tức với `priority=250`** (cao hơn `kid2` đang ở `200`) trước khi xóa `kid2`:
   ```bash
   echo "$OLD_COMP_JSON" | jq '.config.priority = ["250"] | .config.enabled = ["true"] | .config.active = ["true"]' | \
     curl -sk -i -X PUT "$KC_BASE/admin/realms/$REALM/components/$OLD_COMPONENT_ID" \
       -H "Authorization: Bearer $KC_TOKEN" -H "Content-Type: application/json" --data-binary @-
   ```
2. **Xác minh `/certs` hiển thị lại `kid1` và token mới được ký bằng `kid1`.**
3. **Chỉ sau khi chờ hết TTL Access Token (`>= 10 phút`)** mới disable/delete `NEW_COMPONENT_ID` (`kid2`) để tránh làm đứt các phiên vừa nhận `kid2`.
   > **Cảnh báo:** **KHÔNG BAO GIỜ** rollback về khóa cũ trong kịch bản 3B (khóa bị lộ). Nếu khóa bị lộ, phải tạo khóa thứ 3 (`kid3`, RS256 chuẩn) thay vì bật lại `kid1`.

---

## 5. Verification Criteria

- [ ] `GET /realms/<realm>/protocol/openid-connect/certs` trả `200 OK`, chỉ chứa `kid2` sau bước retire (không còn `kid1`).
- [ ] Token mới phát hành mang header `kid == kid2` và trả `200 OK` trên `demo-crm`, `QSystem`, `management-api` **không cần restart**.
- [ ] Token cũ ký bằng `kid1` trả **`401 Unauthorized`** sau khi `kid1` bị `enabled=false` và JWKS cache đã refresh.
- [ ] Không có cảnh báo `JwksRefreshFailureOrStaleActive` hoặc `JwtUnknownKidAttackStorm` firing sau khi hoàn tất.
- [ ] Trên staging/pre-prod, kiểm chứng lại bằng kịch bản tự động:
  ```powershell
  powershell -ExecutionPolicy Bypass -File infra/docker/tests/verify-phase4-load-failover.ps1 -Profile smoke
  ```
  (Drill **F4** xác nhận zero-restart cutover `kid1 -> kid2`, overlap `200`, retire `kid1 -> 401`).

---

## 6. Audit / Escalation Notes

- **Audit Trail:** Mọi thao tác trên Keycloak Admin API đều được ghi vào Keycloak Admin Events (`adminEventsEnabled=true`). Đính kèm `REALM`, `OLD_KID`, `NEW_KID`, thời điểm tạo/disable/xóa vào change ticket CAB/Security.
- **Escalation:**
  - Nếu `JwksRefreshFailureOrStaleActive` vẫn firing > 5 phút sau khi kiểm tra `/certs` → Leo thang **Platform SRE Lead** (kiểm tra Nginx `jwks_zone`, TLS cert SAN, DNS nội bộ và tình trạng cụm Keycloak theo [Runbook 03](./03-ha-failover-and-pitr.md)).
  - Nếu xác nhận private key bị lộ → Kích hoạt ngay **Incident Commander & SOC/InfoSec** theo [Runbook 04](./04-security-incident-response.md).
