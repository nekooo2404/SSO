# Hướng dẫn nâng cấp QTS SSO lên Cloud / Multi-Node HA (SLA 99,9%)

Tài liệu này mô tả lộ trình chuyển QTS Enterprise SSO từ mô hình 1 máy chủ (`192.168.1.101`) lên cụm **Multi-Node Cloud HA (3 Availability Zones)** mà **không cần chỉnh sửa mã nguồn ứng dụng**.

## 1. Kiến trúc mục tiêu (SLA 99,9% · RPO ≤ 5 phút · RTO ≤ 15 phút)

| Lớp dịch vụ | Số node / Replica | Công nghệ HA đã cấu hình sẵn trong repo |
|---|---|---|
| **Edge / Load Balancer** | Multi-AZ Cloud LB + 2x `ingress-nginx` | [templates/ingress.yaml](../infra/k8s/helm/enterprise-sso/templates/ingress.yaml) (chặn `/admin/`, `/actuator/`, `/metrics/`, TLS 1.3, rate-limit tách zone) |
| **Keycloak** | 3 pods (HPA 3–6, PDB `minAvailable: 2`) | Infinispan `jdbc-ping` + Quarkus `--optimized` |
| **Management API** | 2 pods (HPA 2–6, PDB `minAvailable: 1`) | Stateless + Redis session + Spring Security BFF |
| **SSO Worker** | 2 pods (PDB `minAvailable: 1`) | PostgreSQL `FOR UPDATE SKIP LOCKED` + CAS `status='PUBLISHING'` |
| **Admin Portal** | 2 pods (PDB `minAvailable: 1`) | Nginx SPA tĩnh + PWA Service Worker |
| **PostgreSQL** | 3 nodes (1 Primary + 2 Standby) | [postgres-cnpg-cluster.yaml](../infra/k8s/dependencies/postgres-cnpg-cluster.yaml) (CloudNativePG + WAL archiving PITR lên S3/R2) |
| **Vault KMS** | 3 nodes (Raft consensus) | [vault-ha-raft.yaml](../infra/k8s/dependencies/vault-ha-raft.yaml) + Cloud KMS Auto-Unseal |
| **RabbitMQ & Redis** | 3 nodes Quorum / 3 nodes Sentinel | [rabbitmq-cluster.yaml](../infra/k8s/dependencies/rabbitmq-cluster.yaml), [redis-sentinel.yaml](../infra/k8s/dependencies/redis-sentinel.yaml) |

## 2. Cấu hình hạ tầng tối thiểu đề xuất

- **Kubernetes Cluster (EKS / GKE / DOKS / Viettel / VNG Cloud)**: 3 worker nodes trải đều 3 AZ (mỗi node tối thiểu `4 vCPU / 16 GB RAM / 100 GB SSD`).
- **Object Storage (S3 / Cloudflare R2)**: Lưu PostgreSQL WAL PITR + Vault Raft Snapshot mã hóa.
- **Managed Cloud KMS** (AWS KMS / GCP KMS / Azure Key Vault): Bật Auto-Unseal cho Vault 3 node để node tự mở khóa sau reboot mà không cần lưu `unseal.key` trên đĩa.

## 3. Quy trình chuyển đổi (Zero-Data-Loss Cutover)

1. **Khởi tạo tầng dữ liệu HA trên cluster**:
   ```bash
   kubectl create namespace sso-data
   kubectl apply -n sso-data -f infra/k8s/dependencies/postgres-cnpg-cluster.yaml
   kubectl apply -n sso-data -f infra/k8s/dependencies/redis-sentinel.yaml
   kubectl apply -n sso-data -f infra/k8s/dependencies/rabbitmq-cluster.yaml
   kubectl apply -n sso-data -f infra/k8s/dependencies/vault-ha-raft.yaml
   ```
2. **Nạp dữ liệu từ bản sao lưu mã hóa mới nhất của `192.168.1.101`**:
   - Chạy `/home/dev/SSO/infra/ops/backup-sso-and-qsystem.sh` ngay trước giờ bảo trì (`23:00–01:00 GMT+7`).
   - Giải mã bản backup bằng passphrase, nạp `sso-postgres.sql` vào CNPG Primary (`sso-postgres-rw`) và khôi phục `vault-raft.snap` vào cụm Vault HA (`vault operator raft snapshot restore -force`).
3. **Triển khai Helm Chart với overlay QTS HA**:
   ```bash
   helm upgrade --install enterprise-sso ./infra/k8s/helm/enterprise-sso \
     -n sso-prod --create-namespace \
     -f ./infra/k8s/helm/enterprise-sso/values-prod-ha.yaml \
     -f ./infra/k8s/helm/enterprise-sso/values-qts-cloud-ha.yaml
   ```
4. **Kiểm thử trước khi đổi DNS (staging host override)**:
   - Xác minh `GET /api/v1/public/trust-status` → `OPERATIONAL`, `GET /admin/` → `403`, `GET /api/v1/auth/tenants` → `401`.
   - Chạy kiểm thử tải `infra/load/k6/05-live-sso-qsystem-readiness.js` và diễn tập tắt 1 node Keycloak + 1 node Postgres để xác nhận failover tự động không rớt phiên đăng nhập.
5. **Chuyển DNS `sso.qtsgroup.vn` (TTL 60s)** từ `103.75.185.136` sang IP Cloud Load Balancer. Giữ `192.168.1.101` ở chế độ standby read-only 7 ngày để rollback tức thì nếu cần.
