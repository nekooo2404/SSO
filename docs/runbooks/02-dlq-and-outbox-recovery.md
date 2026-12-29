# Runbook 02 — DLQ, Outbox Backlog & Reconciliation Recovery

**Owner:** Platform SRE & IAM Operations Team  
**Scope:** `management-api`, `sso-worker`, PostgreSQL (`management` DB), RabbitMQ (`sso.lifecycle.exchange`, `sso.lifecycle.dlq`, `sso.ack.queue`)  
**Reference:** Proposal v2.3 (Hình 08, 19, 20) & Design Spec §6.3, §6.5

> **Nguyên tắc kiến trúc bất biến (Zero-Trust Boundary):**  
> `sso-worker` **TUYỆT ĐỐI KHÔNG** kết nối Keycloak Admin API hay HashiCorp Vault.  
> - `sso-worker` chỉ đọc `outbox_events` / `app_ip_configs` trong `management` DB, phát sự kiện lên `sso.lifecycle.exchange`, và nhận ACK từ `sso.ack.queue`.  
> - Các bản ghi `operations` bị lỗi gọi Keycloak (`PENDING_RECONCILE`) được đối soát **độc quyền bên trong `management-api`** (`KeycloakReconciler`).

---

## 1. Trigger / Alert Names

| Alert Name | Severity | PromQL / Condition | Primary Root Cause |
|---|---|---|---|
| `OutboxPendingBacklogHigh` | `warning` | `sso_outbox_pending_count > 100` for `2m` | `sso-worker` ngừng chạy/chậm, RabbitMQ nghẽn hoặc đợt đồng bộ HRM bulk lớn |
| `OutboxDeliveryLagOver60s` | `critical` | `sso_delivery_max_lag_seconds > 60` for `1m` | Ứng dụng đích offline (`event_deliveries` kẹt `PENDING`), consumer crash, hoặc mất ACK về `sso.ack.queue` |
| `LifecycleDlqNonZero` | `critical` | `sso_outbox_dlq_count > 0` for `1m` | Tin nhắn poison-pill bị app NACK/reject vào `sso.lifecycle.dlq`, hoặc bản ghi `outbox_events` / `event_deliveries` chuyển `FAILED`/`DLQ` |
| `HrmBulkThrottleTriggered` | `warning` | `sum(increase(sso_hrm_bulk_throttled_total[5m])) > 0` for `1m` | HRM gửi vượt ngưỡng `600 events/min` hoặc vượt batch `500` items vào `/api/v1/hrm/identity-events` |

---

## 2. Pre-Checks

1. **Kiểm tra Prometheus metrics trực tiếp trên `management-api` (`:8081/actuator/prometheus`) và `sso-worker` (`:8082/actuator/prometheus`):**
   ```bash
   # Local Docker / Port-forward
   curl -s http://127.0.0.1:8081/actuator/prometheus | grep -E \
     'sso_outbox_pending_count|sso_outbox_dlq_count|sso_delivery_pending_count|sso_delivery_max_lag_seconds|sso_hrm_bulk_throttled_total'

   # Kiểm tra sức khỏe sso-worker
   curl -s http://127.0.0.1:8082/actuator/health
   ```
   Trên Kubernetes (`enterprise-sso`):
   ```bash
   kubectl -n enterprise-sso get pods -l 'app.kubernetes.io/component in (management-api,sso-worker)'
   kubectl -n enterprise-sso exec deploy/enterprise-sso-management-api -- \
     wget -qO- http://127.0.0.1:8081/actuator/prometheus | grep -E 'sso_outbox_|sso_delivery_|sso_hrm_bulk_throttled_total'
   ```
2. **Kiểm tra trạng thái hàng đợi & consumer trên RabbitMQ (`sso.lifecycle.exchange`, `sso.lifecycle.dlq`, `sso.ack.queue`, `sso.app.*.events`):**
   ```bash
   # Docker Compose
   curl -s -u "${RABBITMQ_DEFAULT_USER:-sso_broker}:${RABBITMQ_DEFAULT_PASS}" \
     http://127.0.0.1:15672/api/queues | jq '.[] | {name, messages, messages_unacknowledged, consumers}'

   # Kubernetes (namespace sso-data, RabbitMQ 3-node quorum cluster)
   kubectl -n sso-data exec sso-rabbitmq-server-0 -- \
     rabbitmqctl list_queues name messages messages_unacknowledged consumers state
   ```
3. **Truy vấn nhanh `management` DB để phân loại sự cố** (Offline App vs Poison-Pill vs `PENDING_RECONCILE`):
   ```sql
   -- 1. Tổng hợp outbox_events theo trạng thái
   SELECT status, COUNT(*), MIN(created_at) AS oldest
   FROM outbox_events
   GROUP BY status;

   -- 2. Tổng hợp event_deliveries bị kẹt theo ứng dụng đích
   SELECT a.client_id, a.fqdn, d.status, COUNT(*) AS cnt,
          ROUND(EXTRACT(EPOCH FROM (NOW() - MIN(d.created_at)))) AS max_lag_sec
   FROM event_deliveries d
   JOIN applications a ON a.id = d.application_id
   WHERE d.status <> 'ACKED'
   GROUP BY a.client_id, a.fqdn, d.status
   ORDER BY max_lag_sec DESC;

   -- 3. Kiểm tra các tác vụ Keycloak bị PENDING_RECONCILE hoặc FAILED trong management-api
   SELECT operation_id, action_type, tenant_id, status, attempts, max_attempts,
          next_retry_at, LEFT(last_error, 160) AS last_error
   FROM operations
   WHERE status IN ('PENDING_RECONCILE', 'FAILED')
   ORDER BY updated_at DESC
   LIMIT 20;
   ```

---

## 3. Step-by-Step Procedure with Exact Commands

### 3A. Triage & Replay RabbitMQ `sso.lifecycle.dlq` (Alert: `LifecycleDlqNonZero`)

> **Cảnh báo:** **KHÔNG BAO GIỜ** xóa (purge) `sso.lifecycle.dlq` trên production khi chưa kiểm tra nội dung tin nhắn và chưa xác định rõ nguyên nhân gốc (chỉ được bỏ qua bản ghi nếu xác nhận trùng lặp đã được xử lý trong App DB).

1. **Đọc thử (peek — `ackmode: ack_requeue_true`, không làm mất tin nhắn) tối đa 10 tin nhắn đầu tiên trong `sso.lifecycle.dlq`:**
   ```bash
   curl -s -u "${RABBITMQ_DEFAULT_USER}:${RABBITMQ_DEFAULT_PASS}" \
     -H "Content-Type: application/json" \
     -X POST "http://127.0.0.1:15672/api/queues/%2F/sso.lifecycle.dlq/get" \
     -d '{"count":10,"ackmode":"ack_requeue_true","encoding":"auto","truncate":50000}' | \
     jq '.[] | {routing_key, death: .properties.headers["x-death"], payload}'
   ```
2. **Phân loại nguyên nhân từ header `x-death` và log ứng dụng:**
   - **Trường hợp 1 — Lỗi tạm thời (Transient: App DB timeout / Redis down / restart giữa chừng):**
     Kiểm tra sức khỏe ứng dụng đích (`demo-crm`, `QSystem`...) đã `UP` và consumer đã gắn lại vào queue đích (`consumers >= 1`).
   - **Trường hợp 2 — Poison-Pill (JSON sai định dạng, schema mismatch, lỗi logic ở app):**
     - Ghi lại `event_id`, `tenant_slug`, `event_type`, `payload` vào incident ticket.
     - Sửa lỗi hoặc deploy hotfix cho ứng dụng đích TRƯỚC khi replay; tuyệt đối không replay mù gây vòng lặp vô hạn.
3. **Replay an toàn & idempotent — Phân tách rõ 2 trường hợp (DB `FAILED` vs Broker `sso.lifecycle.dlq`):**
   - **(a) Bản ghi `outbox_events.status = 'FAILED'` (lỗi publish lên RabbitMQ từ `sso-worker`):**
     - Chỉ áp dụng cho các dòng `outbox_events` có `status = 'FAILED'` (lưu ý: `AuditAndOutboxController` trả **`409 Conflict`** nếu gọi `/retry` cho bản ghi đã ở trạng thái `PUBLISHED`).
     - Trên **Admin Portal** (`https://admin.sso.local`): mở tab **Audit & Outbox / DLQ**, lọc theo `status=FAILED` hoặc `eventId`, nhấn nút **Retry**.
     - Hoặc gọi trực tiếp API (với token Global/Tenant Admin có \ud=sso-management-admin-api\ và \scope=sso:admin\ (token CRM/HRM hoặc ID token sẽ bị từ chối)):
       ```bash
       curl -sk -X POST "https://admin.sso.local/api/v1/admin/outbox/${EVENT_ID}/retry" \
         -H "Authorization: Bearer $ADMIN_TOKEN"
       ```
   - **(b) Tin nhắn nằm trong RabbitMQ `sso.lifecycle.dlq` (Consumer NACK/reject — `outbox_events.status` thường đã là `PUBLISHED`):**
     Mọi ứng dụng xử lý idempotent theo `event_id` + `event_version` (`crm_processed_events` / `sso_processed_events`). Có 2 cách replay an toàn về `sso.lifecycle.exchange`:
     - **Cách 1 — RabbitMQ Shovel plugin (khuyến nghị cho hàng loạt tin nhắn transient trong `sso.lifecycle.dlq`):**
       > **Điều kiện tiên quyết:** `rabbitmq_shovel` không được bật mặc định trong `infra/k8s/dependencies/rabbitmq-cluster.yaml`. Trước khi tạo dynamic shovel, phải bật plugin (`rabbitmq-plugins enable rabbitmq_shovel` trên broker hoặc bổ sung `rabbitmq_shovel` vào `spec.rabbitmq.additionalPlugins` của `RabbitmqCluster`).
       ```bash
       # Kubernetes (namespace sso-data) — bật plugin rabbitmq_shovel (nếu chưa có trong additionalPlugins) và tạo dynamic shovel
       kubectl -n sso-data exec sso-rabbitmq-server-0 -- rabbitmq-plugins enable rabbitmq_shovel
       kubectl -n sso-data exec sso-rabbitmq-server-0 -- \
         rabbitmqctl set_parameter shovel replay-dlq-temp \
         '{"src-protocol":"amqp091","src-uri":"amqp://","src-queue":"sso.lifecycle.dlq","dest-protocol":"amqp091","dest-uri":"amqp://","dest-exchange":"sso.lifecycle.exchange","delete-after":"queue-length"}'
       ```
     - **Cách 2 — Republish thủ công có chọn lọc về `sso.lifecycle.exchange` (khi không bật `rabbitmq_shovel` hoặc cần lọc từng bản ghi):**
       Lấy tin nhắn bằng `/api/queues/%2F/sso.lifecycle.dlq/get` (`ackmode: ack_requeue_false`), sau đó gọi `POST /api/exchanges/%2F/sso.lifecycle.exchange/publish` với **đúng `routing_key` gốc** (ví dụ `cty-b.USER_DISABLED`) và **giữ nguyên toàn bộ `properties` (`headers`, `message_id`, `content_type`, `delivery_mode`) và `payload_encoding`**, sau đó xác nhận `routed == true` và `event_deliveries.status = 'ACKED'`.

### 3B. Xử lý `event_deliveries` kẹt `PENDING` (Alert: `OutboxDeliveryLagOver60s` / `OutboxPendingBacklogHigh`)

1. **Phân biệt Ứng dụng Offline vs Lỗi `sso-worker` / `sso.ack.queue`:**
   - Nếu `outbox_events` có nhiều dòng `PENDING` (`sso_outbox_pending_count > 100`):
     - Kiểm tra `sso-worker` pod/container (`kubectl -n enterprise-sso logs deploy/enterprise-sso-sso-worker --tail=100`).
     - Nếu `sso-worker` chết hoặc mất kết nối RabbitMQ → khởi động lại / kiểm tra RabbitMQ theo [Runbook 03](./03-ha-failover-and-pitr.md). `sso-worker` dùng `SELECT ... FOR UPDATE SKIP LOCKED`, khi lên lại sẽ tự hút sạch backlog mà không phát trùng.
   - Nếu `outbox_events` đã `PUBLISHED` nhưng `event_deliveries` của **một ứng dụng cụ thể** vẫn `PENDING` (`sso_delivery_pending_count > 0`, `sso_delivery_max_lag_seconds > 60`):
     - Kiểm tra queue riêng của ứng dụng đó (ví dụ `sso.app.crm.events`, `sso.app.qsystem.events`):
       - `consumers == 0`: Ứng dụng đang offline/mất kết nối AMQP. **KHÔNG xóa delivery hay bỏ qua cảnh báo** — theo Proposal v2.3 Hình 19/20, Global Logout / Disable phải giữ trạng thái `PENDING` cho đến khi ứng dụng online trở lại, xử lý hết queue và gửi ACK.
       - `consumers >= 1` nhưng `sso.ack.queue` tồn đọng tin nhắn: Kiểm tra `sso-worker` ACK consumer (`AckConsumer`) có đang đọc `sso.ack.queue` hay không.
2. **Xác nhận hội tụ sau khi ứng dụng online lại:**
   ```sql
   SELECT event_id, application_id, status, attempts, acked_at, updated_at
   FROM event_deliveries
   WHERE status <> 'ACKED'
   ORDER BY created_at ASC
   LIMIT 25;
   ```

### 3C. Xử lý `operations` bị kẹt `PENDING_RECONCILE` trong `management-api`

Khi Keycloak trả `timeout` / `429` / `5xx`, `management-api` ghi `operations.status = 'PENDING_RECONCILE'` (lưu ý: `sso-worker` **không bao giờ** xử lý bảng này).

1. **Kiểm tra trạng thái tác vụ và lỗi gần nhất trong `management` DB:**
   ```sql
   SELECT operation_id, action_type, target_id, status, attempts, max_attempts,
          next_retry_at, last_error, correlation_id
   FROM operations
   WHERE status = 'PENDING_RECONCILE'
   ORDER BY created_at ASC;
   ```
2. **Đối chiếu trạng thái thực tế trên Keycloak (read-only) trước khi can thiệp:**
   - Kiểm tra xem realm/client/user tương ứng đã tồn tại trên Keycloak hay chưa (tránh tạo trùng).
   - Kiểm tra `management-api` logs theo `correlation_id` / `operation_id`:
     ```bash
     kubectl -n enterprise-sso logs deploy/enterprise-sso-management-api --since=30m | grep "<operation_id>"
     ```
3. **Kích hoạt lại đối soát khi Keycloak đã phục hồi (nếu tác vụ đã hết `max_attempts`):**
   ```sql
   -- Chỉ chạy sau khi xác nhận Keycloak khỏe mạnh và không phải lỗi 4xx vĩnh viễn
   UPDATE operations
   SET status = 'PENDING_RECONCILE',
       attempts = 0,
       next_retry_at = NOW(),
       updated_at = NOW()
   WHERE operation_id = '<OPERATION_ID>'
     AND status IN ('PENDING_RECONCILE', 'FAILED');
   ```
   `management-api` scheduled reconciler sẽ tự động kiểm tra lại trên Keycloak và hoàn tất idempotent.

### 3D. Xử lý Cảnh báo `HrmBulkThrottleTriggered`

1. Kiểm tra nguồn gọi `/api/v1/hrm/identity-events` và `/api/v1/hrm/identity-events/batch` (hạn mức mặc định: `600 events/min`, tối đa `500` items/batch, Nginx `hrm_sync_zone = 20 r/s`, `client_max_body_size = 1m`).
2. Xác nhận xem đây là đợt đồng bộ nhân sự hợp lệ (ví dụ tái cơ cấu/onboarding hàng loạt) hay vòng lặp retry sai từ phía HRM (xem thêm [Runbook 04](./04-security-incident-response.md) nếu nghi ngờ lạm dụng).
3. Nếu là đợt đồng bộ hợp lệ: hướng dẫn đội HRM tuân thủ header `Retry-After` với exponential backoff và giữ nguyên `Idempotency-Key` + `sourceVersion` tăng dần để tránh trùng lặp hoặc ghi đè ngược thứ tự.

---

## 4. Rollback Procedure

- **Nếu replay DLQ gây tăng đột biến lỗi 5xx hoặc tin nhắn quay ngược lại `sso.lifecycle.dlq`:**
  1. Xóa ngay dynamic shovel tạm (nếu đang dùng):
     ```bash
     kubectl -n sso-data exec sso-rabbitmq-server-0 -- \
       rabbitmqctl clear_parameter shovel replay-dlq-temp
     ```
  2. Tạm dừng đẩy lại và giữ tin nhắn an toàn trong `sso.lifecycle.dlq` cho đến khi đội ứng dụng hoàn tất fix.
- **Nếu tăng tạm `SSO_HRM_THROTTLE_MAX_EVENTS_PER_MINUTE` trong đợt migration lớn:** hoàn trả ngay về giá trị baseline `600` qua Helm values sau khi đợt đồng bộ kết thúc.

---

## 5. Verification Criteria

- [ ] `sso_outbox_pending_count == 0` (hoặc dưới ngưỡng cảnh báo `< 100` và đang giảm đều).
- [ ] `sso_outbox_dlq_count == 0` và RabbitMQ queue `sso.lifecycle.dlq` có `messages == 0`.
- [ ] `sso_delivery_pending_count == 0` và `sso_delivery_max_lag_seconds < 60` (SLA `<= 60s`).
- [ ] `sso.ack.queue` có `consumers >= 1` và `messages == 0`.
- [ ] Không còn bản ghi `operations` bị kẹt `PENDING_RECONCILE` quá hạn.
- [ ] Trên môi trường kiểm thử, xác nhận độ bền outbox/DLQ bằng:
  ```powershell
  powershell -ExecutionPolicy Bypass -File infra/docker/tests/verify-phase4-load-failover.ps1 -Profile smoke
  ```
  (Drill **L4**, **F2**, **F3** xác nhận 100% `ACKED`, `0` duplicates, `sso.lifecycle.dlq == 0`).

---

## 6. Audit / Escalation Notes

- **Audit Trail:** Mọi lệnh gọi `POST /api/v1/admin/outbox/{eventId}/retry` tự động ghi vào bảng `audit_logs` kèm `actor_sub`, `correlation_id`, `operation_id`. Mọi truy vấn `UPDATE` thủ công trên `management` DB bắt buộc có change ticket phê duyệt 2 người (four-eyes).
- **Escalation:**
  - App đích offline quá 15 phút (đặc biệt khi đang có sự kiện `USER_DISABLED` / `SESSION_REVOKED` / `TENANT_DISABLED` chưa ACK) → Leo thang ngay **App Owner** (tra từ `applications.owner_email`) và **Security Operations** để kích hoạt biện pháp chặn truy cập cục bộ.
  - RabbitMQ mất quorum hoặc phân vùng mạng (`pause_minority`) → Chuyển ngay sang [Runbook 03](./03-ha-failover-and-pitr.md).
