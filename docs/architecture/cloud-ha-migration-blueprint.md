# Bản thiết kế Chuyển đổi Hạ tầng Dự phòng (Cloud HA) & Kiểm chứng SLA 99.9%

**Phạm vi hệ thống:** QTS Enterprise SSO (`https://sso.qtsgroup.vn`) + QSystem (`https://qsystem.is-local.org`)  
**Trạng thái hiện tại:** Single-Node LAN (`192.168.1.101`, 15 GiB RAM) + 1 VPS WireGuard/Caddy Gateway (`103.75.185.136`)  
**Mục tiêu:** Loại bỏ toàn bộ điểm lỗi đơn (SPOF) để đủ điều kiện kỹ thuật cam kết **SLA 99.9%** (downtime tối đa **43.8 phút/tháng**) trong hợp đồng thương mại doanh nghiệp.

---

## 1. Phân tích Điểm lỗi đơn (SPOF) của Mô hình Hiện tại

| Thành phần | Mô hình hiện tại (1 máy LAN) | Rủi ro khi cam kết SLA 99.9% |
| --- | --- | --- |
| **Internet & Nguồn điện** | Đường truyền LAN nội bộ + 1 nguồn vật lý tại `192.168.1.101` | Mất điện, đứt cáp hoặc reboot kernel làm gián đoạn toàn bộ SSO + QSystem |
| **Public Ingress Gateway** | 1 VPS `103.75.185.136` chạy WireGuard + Caddy | VPS bảo trì hoặc sự cố mạng = mất toàn bộ truy cập công khai |
| **Identity & App Compute** | 1 container mỗi dịch vụ (`sso-keycloak`, `sso-management-api`, `sso-worker`, `infra-api-1`, `infra-web-1`) | Nâng cấp/restart ứng dụng hoặc OOM gây gián đoạn tức thời |
| **Database & Secrets** | `sso-postgres` (1 node), `infra-postgres-1` (1 node), `sso-vault` (1 node Raft) | Hỏng ổ cứng phải khôi phục từ bản sao lưu hàng đêm (RPO tối đa 24h) |
| **Broker / Cache / Storage** | 1 node Redis, 1 node RabbitMQ, 1 node RustFS | Mất trạng thái tạm / hàng đợi outbox nếu node sập đột ngột |

> **Nguyên tắc hợp đồng:** Chỉ ký cam kết **SLA 99.9%** sau khi hoàn tất chuyển đổi sang **Phương án A** hoặc **Phương án B** bên dưới và vượt qua bộ kiểm thử chịu tải `k6` + diễn tập failover thực tế. Trong giai đoạn chạy trên 1 máy LAN đơn, hợp đồng phải ghi rõ mức **Pilot / Best-Effort (mục tiêu 99.0%–99.5%, RPO ≤ 24h, RTO 2–4h)**.

---

## 2. Hai Phương án Kiến trúc Cloud HA

### Phương án A — Managed Cloud HA trên 2–3 Cloud VMs (Khuyến nghị triển khai nhanh 1–2 tuần)

Phù hợp giai đoạn thương mại hóa 10–50 doanh nghiệp đầu tiên: **tối thiểu hóa gánh nặng vận hành Kubernetes/DB**, tách hoàn toàn tầng dữ liệu sang dịch vụ Managed HA tại Data Center Việt Nam (VNPT Cloud / Viettel Cloud / CMC Cloud / FPT Cloud / AWS Singapore).

```mermaid
flowchart TB
    DNS["Cloudflare / DNS (TTL 60s)"] --> LB["Cloud Load Balancer (Active-Active, 2 AZ)"]
    LB --> Edge1["Node 1 (AZ-A): Nginx/Caddy + Keycloak + Management API + Worker + QSystem API/Web"]
    LB --> Edge2["Node 2 (AZ-B): Nginx/Caddy + Keycloak + Management API + Worker + QSystem API/Web"]
    Edge1 --> PG["Managed PostgreSQL HA (Primary AZ-A + Sync Standby AZ-B + WAL PITR)"]
    Edge2 --> PG
    Edge1 --> Redis["Managed Redis HA (Primary + Replica)"]
    Edge2 --> Redis
    Edge1 --> RMQ["RabbitMQ 3-Node Quorum / Managed AMQP"]
    Edge2 --> RMQ
    Edge1 --> S3["Managed S3 Object Storage (Files + Encrypted Backups)"]
    Edge2 --> S3
    Edge1 --> Vault["Vault 3-Node Raft + Cloud KMS Auto-Unseal"]
    Edge2 --> Vault
    Obs["Monitoring Node / Managed Stack: Prometheus + Alertmanager + Grafana + Sentry"] -.-> Edge1
    Obs -.-> Edge2
```

- **Quy mô tài nguyên tối thiểu (20–50 doanh nghiệp, ~2.000–5.000 nhân sự hoạt động):**
  - **2 App Nodes (AZ-A & AZ-B):** mỗi node `4 vCPU / 16 GB RAM / 100 GB NVMe`. Chạy Keycloak cụm Infinispan (`KC_CACHE=ispn`, `KC_CACHE_STACK=jdbc-ping` dùng chung Managed PostgreSQL), 2 replica `management-api` + `sso-worker`, 2 replica QSystem `api` + `web` + `worker`.
  - **Managed PostgreSQL HA:** `4 vCPU / 8–16 GB RAM`, Primary + Standby khác AZ, bật **WAL Continuous Archiving (PITR)** lưu tối thiểu 14 ngày (RPO ≤ 5 phút). Tách 2 database hoặc 2 cluster (`sso` và `qsystem`).
  - **Managed Redis HA:** `2 GB RAM`, Replication + Automatic Failover.
  - **RabbitMQ HA / Managed AMQP:** 3-node Quorum Queue (hoặc CloudAMQP/Managed RabbitMQ) để đảm bảo zero-loss cho `sso.lifecycle.exchange`.
  - **Vault 3-Node Raft:** 3 node nhỏ (`1 vCPU / 1 GB RAM`) kèm Cloud KMS Auto-Unseal (tránh phải unseal thủ công khi khởi động lại).
  - **Object Storage:** S3-compatible (Viettel/CMC/AWS S3) thay cho RustFS 1 node + lưu bản sao lưu off-site có bật Object Lock (chống ransomware).
  - **Chi phí vận hành tham khảo:** ~\$350–\$650/tháng tại Cloud VN hoặc AWS Singapore.

### Phương án B — Single-Cluster 3-Node Managed Kubernetes (Dùng sẵn Helm Chart Phase 4 của repo)

Phù hợp khi quy mô vượt 50+ doanh nghiệp hoặc yêu cầu tự động co giãn (HPA) & kiểm toán Enterprise chặt chẽ. Repo SSO đã xây dựng sẵn đầy đủ manifest:

- **Helm Chart Production HA:** [values-prod-ha.yaml](file:///d:/Projects/SSO/infra/k8s/helm/enterprise-sso/values-prod-ha.yaml)
  - `global.topologyScope: "single-cluster-3-node-ha"` trải đều 3 AZ (`topology.kubernetes.io/zone`, `maxSkew: 1`).
  - `keycloak`: 3 replicas (HPA 3–6), PDB `minAvailable: 2`, image tối ưu Quarkus (`start --optimized`), `KC_CACHE=ispn` + `jdbc-ping`.
  - `management-api`: 2 replicas (HPA 2–6), PDB `minAvailable: 1`.
  - `sso-worker`: 2 replicas (HPA 2–4), PDB `minAvailable: 1`.
- **Stateful Dependencies (3-Node HA):**
  - PostgreSQL CloudNativePG 3 instances + Barman WAL PITR: [postgres-ha.yaml](file:///d:/Projects/SSO/infra/k8s/dependencies/postgres-ha.yaml)
  - Vault 3-Node Raft HA: [vault-ha.yaml](file:///d:/Projects/SSO/infra/k8s/dependencies/vault-ha.yaml)
  - RabbitMQ 3-Node Quorum Cluster: [rabbitmq-ha.yaml](file:///d:/Projects/SSO/infra/k8s/dependencies/rabbitmq-ha.yaml)
- **Runbook diễn tập Failover & PITR:** [03-ha-failover-and-pitr.md](file:///d:/Projects/SSO/docs/runbooks/03-ha-failover-and-pitr.md)

---

## 3. Ma trận Mục tiêu SLA theo Giai đoạn

| Chỉ tiêu | Giai đoạn 1: 1 máy LAN (Hiện tại) | Giai đoạn 2: Cloud HA (Phương án A/B) |
| --- | --- | --- |
| **Cam kết SLA hợp đồng** | Pilot / Best-Effort (mục tiêu 99.0%–99.5%) | **Enterprise SLA 99.9%** (≤ 43.8 phút/tháng) |
| **RPO (Mất dữ liệu tối đa)** | ≤ 24 giờ (cron backup 02:30 hằng ngày) | **≤ 5 phút** (PostgreSQL WAL PITR) |
| **RTO (Thời gian khôi phục)** | 2–4 giờ (khôi phục thủ công) | **≤ 15 phút** (auto-failover DB/LB + multi-replica) |
| **Giám sát & Cảnh báo** | Prometheus + Alertmanager + Grafana + Sentry DSN + Watchdog | Tách sang node/cluster Monitoring độc lập + Telegram/PagerDuty 24/7 |
| **Triển khai không gián đoạn** | Có downtime 10–30s khi restart container | **Zero-downtime rolling update** |

---

## 4. Quy trình Chuyển đổi (Cutover) từ `192.168.1.101` sang Cloud HA & Rollback

### Giai đoạn chuẩn bị (T-24h trở về trước)
1. Hạ TTL bản ghi DNS `sso.qtsgroup.vn` và `qsystem.is-local.org` xuống **60 giây** trước thời điểm chuyển đổi ít nhất 24 giờ.
2. Khởi tạo cụm Cloud HA (Phương án A hoặc B), cấu hình chứng chỉ TLS hợp lệ, Vault KV secrets (`sso/keycloak/admin`, AppRole, client secrets) và kết nối Prometheus/Grafana/Sentry.
3. Chạy kiểm thử đầy đủ trên domain staging (hoặc `/etc/hosts` trỏ vào Cloud LB): OIDC PKCE login, Passkey/MFA, HRM/Entitlement sync, Back-Channel Logout, k6 load test.

### Cửa sổ chuyển đổi (Maintenance Window: 15–20 phút, 00:00–00:20 ngoài giờ làm việc)
1. **T+00m (Đóng băng ghi):** Bật trang bảo trì tạm trên Caddy (`103.75.185.136`) để dừng request ghi mới vào SSO & QSystem; giữ nguyên `sso-postgres` và `infra-postgres-1` đang chạy.
2. **T+02m (Chụp dữ liệu cuối cùng):** Chạy `/home/dev/SSO/infra/ops/backup-sso-and-qsystem.sh` để tạo bản snapshot nhất quán (`sso-postgres.sql`, `qsystem-postgres.sql`, `vault-raft-data`) và `rclone sync` dữ liệu tập tin RustFS sang S3.
3. **T+06m (Nạp dữ liệu lên Cloud HA):** Khôi phục SQL vào Managed PostgreSQL / CNPG, đối chiếu số lượng bản ghi (`tenants`, `users`, `applications`, `event_deliveries`, QSystem `organizations`, `users`, `tasks`).
4. **T+10m (Khởi động & Smoke Test):** Khởi động tầng App Cloud HA, xác nhận toàn bộ target Prometheus `UP`, `/api/v1/public/trust-status` = `OPERATIONAL`, đăng nhập thử tài khoản test qua OIDC PKCE + Back-Channel Logout.
5. **T+14m (Chuyển DNS):** Trỏ bản ghi A/CNAME của `sso.qtsgroup.vn` và `qsystem.is-local.org` từ `103.75.185.136` sang Cloud Load Balancer.
6. **T+15m–T+20m (Giám sát sau cutover):** Theo dõi Grafana (`SSO Overview` + `QSystem SLO`) và Sentry trong 60 phút đầu; xác nhận 0 lỗi `5xx` và độ trễ p95 đạt ngưỡng.

### Kế hoạch Hoàn tác (Rollback < 5 phút)
- Nếu smoke test thất bại hoặc phát sinh lỗi nghiêm trọng trong 15 phút đầu trước khi mở ghi rộng rãi: **trỏ ngược DNS về `103.75.185.136`** và tắt chế độ bảo trì trên Caddy. Máy `192.168.1.101` vẫn giữ nguyên trạng thái dữ liệu nguyên vẹn trước cutover.

---

## 5. Kết quả Đo chịu tải Thực tế (k6 Production Readiness Benchmark)

Đo thực tế ngày **30/12/2026** bằng `grafana/k6:0.54.0` chạy script [05-live-sso-qsystem-readiness.js](file:///d:/Projects/SSO/infra/load/k6/05-live-sso-qsystem-readiness.js) qua đường truyền công khai HTTPS (`Internet → 103.75.185.136 Caddy TLS → WireGuard → 192.168.1.101 Nginx/Caddy → SSO & QSystem`):

| Chỉ số đo thực tế | Kết quả đo | Ngưỡng đạt | Trạng thái |
| --- | --- | --- | --- |
| **Tổng request / Kiểm tra (Checks)** | **2,823 / 2,823 (100.00%)** (`56.39 req/s` TB, đỉnh `90 req/s`) | 100% | **PASS** |
| **Lỗi máy chủ ngoài dự kiến (`HTTP 5xx`)** | **`0` (0.00%)** | `== 0` | **PASS** |
| **Tỷ lệ lỗi kịch bản tải ổn định (`steady_peak`, 12 VUs / 30s)** | **`0.00%` (0 / 1,728 requests)** | `< 1%` | **PASS** |
| **SSO Email Discovery (`POST /api/v1/auth/discover`)** | avg `19.22 ms` · p50 `18.20 ms` · **p95 `30.25 ms`** · max `33.24 ms` | `p95 < 500 ms` | **PASS** |
| **SSO Trust Status (`GET /api/v1/public/trust-status`)** | avg `35.71 ms` · p50 `28.74 ms` · **p95 `48.71 ms`** · max `244.77 ms` | `p95 < 500 ms` | **PASS** |
| **QSystem SSO Providers (`GET /api/auth/sso/providers`)** | avg `25.28 ms` · p50 `23.88 ms` · **p95 `40.94 ms`** · max `58.74 ms` | `p95 < 500 ms` | **PASS** |
| **Độ trễ tổng hợp toàn bộ phiên (`http_req_duration`)** | avg `26.13 ms` · p50 `20.37 ms` · **p95 `59.41 ms`** | — | **PASS** |
| **Chặn quá tải Edge (`edge_overload_shedding`, 25→90 req/s)** | **720 requests** bị giới hạn `HTTP 429` có `Retry-After` (**100.00%**, `720/720`), `0` lỗi `5xx` | `429 > 0` & `Retry-After > 95%` | **PASS** |

**Đánh giá năng lực chịu tải:** Hiệu năng tầng ứng dụng (p95 `30–49 ms` qua HTTPS công khai) và cơ chế chống quá tải Nginx (`429` + `Retry-After` 100%, `0` lỗi `5xx`) đã đạt dư chuẩn thương mại cho quy mô hàng chục doanh nghiệp vừa và nhỏ. Rào cản duy nhất trước khi ký **SLA 99.9%** trong hợp đồng là loại bỏ điểm lỗi đơn vật lý (SPOF) bằng cách chuyển đổi sang **Phương án A** hoặc **Phương án B** ở Mục 2.
