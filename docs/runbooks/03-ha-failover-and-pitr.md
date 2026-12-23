# Runbook 03 — Single-Cluster 3-Node HA Failover & PostgreSQL WAL PITR

**Owner:** Platform SRE & Infrastructure Engineering  
**Scope:** Single-Cluster 3-Node HA (`enterprise-sso`, `sso-data`, `vault` namespaces)  
**Helm Chart & Manifests:** `infra/k8s/helm/enterprise-sso/` (`values-prod-ha.yaml`), `infra/k8s/dependencies/`

> **Phạm vi kiến trúc bắt buộc (Design Spec §2 & Proposal v2.3 Hard Invariant):**  
> Kiến trúc hiện tại cam kết **Single-Cluster 3-Node HA** (phân bổ 3 Availability Zones qua `topology.kubernetes.io/zone`) kết hợp **PostgreSQL Continuous WAL Archiving & Point-In-Time Recovery (PITR)**.  
> **Active-Active Multi-Site DR nằm ngoài phạm vi (OUT OF SCOPE)** của bản phát hành này (`global.topologyScope: "single-cluster-3-node-ha"`, `global.multiSiteActiveActiveDrSupported: false`) do chưa có bằng chứng đo đạc latency/replication liên site thực tế. Không cam kết hay quảng bá RPO=0 liên vùng địa lý nếu chưa triển khai phase Multi-Site riêng.

---

## 1. Trigger / Alert Names

| Alert Name | Severity | PromQL / Condition | Affected Component |
|---|---|---|---|
| `KeycloakInstanceDown` | `critical` | `up{job="keycloak"} == 0` for `30s` | Keycloak pod (`:9000/metrics`) |
| `ManagementApiDown` | `critical` | `up{job="management-api"} == 0` for `30s` | `management-api` pod (`:8081/actuator/prometheus`) |
| `SsoWorkerDown` | `critical` | `up{job="sso-worker"} == 0` for `30s` | `sso-worker` pod (`:8082/actuator/prometheus`) |
| `DemoCrmDown` | `warning` | `up{job="demo-crm"} == 0` for `30s` | Pilot application `demo-crm` (`:8083/actuator/prometheus`) |
| `HighAuth5xxErrorRate` | `critical` | 5xx ratio `> 5%` (`>= 3` errors over `5m`) for `2m` | Keycloak / Management API / Edge Ingress |
| `HighTokenEndpointLatencyP95` | `warning` | Keycloak `/token` P95 `> 1.5s` over `5m` for `3m` | Keycloak DB pool, Infinispan JGroups, hoặc token storm |

---

## 2. Target RTO / RPO SLA Table (Grounded in Phase 4 Chaos Baselines)

| Failure Scenario | Architecture Safeguard | Target RTO | Target RPO | Phase 4 Measured Baseline (`verify-phase4-load-failover.ps1`) |
|---|---|---|---|---|
| **Keycloak 1-of-3 Pod / Zone Loss** | 3 replicas, `PDB minAvailable: 2`, HPA `3..6`, Infinispan `jdbc-ping` | `< 15s` (0s cho API dùng JWKS cache) | `0` (session & realm trong PostgreSQL + Infinispan) | **F1:** Offline API `200 OK` (3/3 `demo-crm` + `QSystem`), recovery RTO **`0.11s`**, RPO **`0`** |
| **PostgreSQL CNPG Primary Failover** | CloudNativePG 3 nodes, `minSyncReplicas: 1`, zone anti-affinity | `< 30s` (auto-promotion) | `0` (synchronous standby) | Validated via `verify-helm-ha.ps1` (`instances: 3`, `minSyncReplicas: 1`) |
| **PostgreSQL Corruption / Drop (WAL PITR)** | CNPG Barman S3 continuous WAL archive + daily `ScheduledBackup` (`30d` retention) | `<= 30 min` (restore cluster mới + cutover) | `<= 5 min` (tùy độ trễ archive WAL cuối) | Validated via `verify-helm-ha.ps1` (`barmanObjectStore`, `ScheduledBackup`) |
| **RabbitMQ Node / Broker Restart** | 3-node Quorum Cluster (`default_queue_type = quorum`, `pause_minority`, PDB `2`) + Outbox DB | `< 30s` (broker + auto-reconnect & convergence) | `0` (Transactional Outbox + Quorum Queues) | **F2:** Broker UP **`11.03s`**, full ACK convergence **`16.85s`**, RPO **`0`**, `sso.lifecycle.dlq = 0` |
| **`sso-worker` Pod Kill / Crash** | 2 replicas, PDB `1`, PostgreSQL `SKIP LOCKED` + idempotent consumers | `< 15s` | `0` (`0` duplicates, `0` DLQ) | **F3:** Worker UP **`4.91s`**, full ACK convergence **`7.90s`**, RPO **`0`**, Dups **`0`** |
| **Redis Sentinel Master Loss** | 3-node Redis + Sentinel (`quorum: 2`, `failover-timeout: 15s`, PDB `2`) | `< 20s` (Sentinel failover) | `<= 1s` (`appendfsync everysec`) | **Fail-closed invariant:** Mất Redis hoàn toàn → QSystem SSO security checks trả **`503`** (không fail-open) |
| **Vault Raft Leader Loss / Sealed Node** | 3-node Vault Raft HA (`quorum: 2`, TLS, `vault-active` service, PDB `2`) | `< 15s` (standby auto-promote) / `< 10m` (manual unseal) | `0` (Raft consensus log) | Validated via `verify-helm-ha.ps1` (`readinessProbe` `/v1/sys/health?standbyok=true`) |

---

## 3. Pre-Checks

1. **Tổng quan toàn cụm (Pods, PDBs, Events) trên 3 namespace (`enterprise-sso`, `sso-data`, `vault`):**
   ```bash
   kubectl -n enterprise-sso get pods,pdb,hpa -o wide
   kubectl -n sso-data get pods,pdb -o wide
   kubectl -n vault get pods,pdb -o wide
   kubectl get events -A --sort-by='.lastTimestamp' | tail -n 30
   ```
2. **Kiểm tra nhanh metrics nền tảng:**
   - Keycloak management port: `:9000/health/ready`, `:9000/metrics`
   - Management API: `:8081/actuator/health`, `:8081/actuator/prometheus`
   - SSO Worker: `:8082/actuator/health`, `:8082/actuator/prometheus`
   - Demo CRM: `:8083/actuator/health`, `:8083/actuator/prometheus`
3. **Xác nhận không có bảo trì hạ tầng hoặc Helm upgrade đang diễn ra (`helm -n enterprise-sso history enterprise-sso`).**

---

## 4. Step-by-Step Procedure with Exact Commands

### 4A. Keycloak Pod Loss / `KeycloakInstanceDown` / `HighTokenEndpointLatencyP95`

Keycloak chạy 3 replicas (`start --optimized`, `KC_CACHE=ispn`, `KC_CACHE_STACK=jdbc-ping`, `PDB minAvailable: 2`).

1. **Kiểm tra trạng thái từng pod Keycloak và Infinispan JGroups cluster (`:7800`):**
   ```bash
   kubectl -n enterprise-sso get pods -l app.kubernetes.io/component=keycloak -o wide
   kubectl -n enterprise-sso describe pod -l app.kubernetes.io/component=keycloak | grep -E 'Name:|Node:|Status:|Restart Count|Unhealthy'
   kubectl -n enterprise-sso logs deploy/enterprise-sso-keycloak --tail=100 | grep -E 'ISPN|JGROUPS|JDBC_PING|ERROR'
   ```
2. **Xác minh 2 pod còn lại vẫn phục vụ bình thường và các ứng dụng API vẫn trả `200 OK` nhờ JWKS cache (H21):**
   ```bash
   # Keycloak 26 (UBI9-micro) không cài sẵn curl; kiểm tra qua port-forward (hoặc bash /dev/tcp)
   kubectl -n enterprise-sso port-forward svc/enterprise-sso-keycloak 9000:9000 &
   PF_PID=$!
   curl -sf http://127.0.0.1:9000/health/ready
   kill "$PF_PID"

   # Hoặc kiểm tra nội bộ không cần port-forward bằng bash /dev/tcp:
   kubectl -n enterprise-sso exec deploy/enterprise-sso-keycloak -- \
     bash -c 'exec 3<>/dev/tcp/127.0.0.1/9000; printf "GET /health/ready HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n" >&3; cat <&3'
   ```
3. **Nếu 1 pod kẹt `CrashLoopBackOff` / OOMKilled / không thể join `jdbc-ping`:**
   - Kiểm tra kết nối PostgreSQL `keycloak` DB và bảng `JGROUPSPING`.
   - Kiểm tra xem `HighTokenEndpointLatencyP95` có đi kèm `HighAuth5xxErrorRate` do DB lock hay spike traffic không (xem [Runbook 04](./04-security-incident-response.md) nếu đang bị tấn công).
   - Xóa pod bị kẹt (an toàn nhờ `PDB minAvailable: 2`):
     ```bash
     kubectl -n enterprise-sso delete pod <stuck-keycloak-pod>
     kubectl -n enterprise-sso rollout status deploy/enterprise-sso-keycloak --timeout=180s
     ```
4. **Nếu cả `ManagementApiDown`, `SsoWorkerDown`, hoặc `DemoCrmDown` cùng kích hoạt:** ưu tiên kiểm tra tầng dữ liệu (`sso-postgres`, `sso-rabbitmq`, `sso-redis`, `vault`) trước khi restart ứng dụng.

---

### 4B. CloudNativePG Primary Failover & WAL Point-In-Time Recovery (PITR)

Cluster `sso-postgres` trong namespace `sso-data` gồm 3 node (`instances: 3`, `minSyncReplicas: 1`), 4 database tách biệt (`keycloak`, `management`, `demo_erp`, `demo_crm`) với `REVOKE CONNECT ... FROM PUBLIC`.

#### Kịch bản 1 — Kiểm tra & Chuyển đổi Primary chủ động / sự cố (Failover)
```bash
# 1. Xem trạng thái cluster, replication lag và WAL archiving
kubectl cnpg status sso-postgres -n sso-data

# 2. Nếu primary bị suy giảm hiệu năng (HighTokenEndpointLatencyP95 / HighAuth5xxErrorRate), promote standby khỏe nhất:
kubectl cnpg promote sso-postgres sso-postgres-2 -n sso-data

# 3. Xác nhận service sso-postgres-rw đã trỏ sang primary mới và replication xanh trở lại
kubectl cnpg status sso-postgres -n sso-data
kubectl -n sso-data get endpoints sso-postgres-rw
```

#### Kịch bản 2 — Khôi phục Point-In-Time Recovery (WAL PITR) khi hỏng/xóa nhầm dữ liệu
> **Cảnh báo:** PITR luôn khôi phục sang **Cluster mới** (`sso-postgres-pitr`) để kiểm chứng dữ liệu trước khi cutover — KHÔNG ghi đè trực tiếp lên cluster gốc khi chưa xác minh.

1. **Liệt kê danh sách backup và mốc thời gian khả dụng trên S3 (`s3://sso-pg-backups/cnpg-pitr`):**
   ```bash
   kubectl -n sso-data get backups.postgresql.cnpg.io
   kubectl cnpg status sso-postgres -n sso-data | grep -A 10 "Continuous Backup"
   ```
2. **Tạo Cluster khôi phục PITR tới đúng mốc `recoveryTarget.targetTime` (UTC RFC3339):**
   ```yaml
   # Lưu thành /tmp/sso-postgres-pitr.yaml rồi chạy: kubectl apply -f /tmp/sso-postgres-pitr.yaml
   apiVersion: postgresql.cnpg.io/v1
   kind: Cluster
   metadata:
     name: sso-postgres-pitr
     namespace: sso-data
   spec:
     instances: 3
     imageName: ghcr.io/cloudnative-pg/postgresql:16.4
     storage:
       size: 50Gi
       storageClass: standard-rwo
     walStorage:
       size: 10Gi
       storageClass: standard-rwo
     bootstrap:
       recovery:
         source: sso-postgres-backup
         recoveryTarget:
           targetTime: "2026-12-23T08:00:00.000000+00:00"
     externalClusters:
       - name: sso-postgres-backup
         barmanObjectStore:
           destinationPath: "s3://sso-pg-backups/cnpg-pitr"
           endpointURL: "https://s3.internal.example.com"
           serverName: sso-postgres
           s3Credentials:
             accessKeyId:
               name: sso-pg-backup-s3-creds
               key: ACCESS_KEY_ID
             secretAccessKey:
               name: sso-pg-backup-s3-creds
               key: SECRET_ACCESS_KEY
   ```
3. **Kiểm chứng dữ liệu trên `sso-postgres-pitr`** (kiểm tra đủ 4 DB `keycloak`, `management`, `demo_erp`, `demo_crm`, kiểm tra `outbox_events`, `tenants`, `applications`), tạm dừng ghi (`scale --replicas=0` trên `management-api`, `sso-worker`, `keycloak`), thực hiện cutover DB URL hoặc rename cluster, rồi scale lên lại và chạy đối soát outbox theo [Runbook 02](./02-dlq-and-outbox-recovery.md).

---

### 4C. RabbitMQ 3-Node Quorum Recovery

Cluster `sso-rabbitmq` (`namespace: sso-data`, `replicas: 3`, `default_queue_type = quorum`, `cluster_partition_handling = pause_minority`, `PDB minAvailable: 2`).

1. **Kiểm tra trạng thái cụm & phân vùng mạng:**
   ```bash
   kubectl -n sso-data exec sso-rabbitmq-server-0 -- rabbitmq-diagnostics cluster_status
   kubectl -n sso-data exec sso-rabbitmq-server-0 -- rabbitmq-diagnostics check_running
   kubectl -n sso-data exec sso-rabbitmq-server-0 -- rabbitmqctl list_queues name type leader members online messages
   ```
2. **Nếu 1 node bị tách hoặc kẹt `pause_minority`:**
   - 2 node đa số vẫn giữ quorum và phục vụ bình thường `sso.lifecycle.exchange`, `sso.ack.queue`, `sso.lifecycle.dlq`.
   - Khôi phục kết nối mạng hoặc xóa pod đơn lẻ bị lỗi để tự tái gia nhập quorum:
     ```bash
     kubectl -n sso-data delete pod sso-rabbitmq-server-2
     ```
3. **Sau khi broker phục hồi:** kiểm tra `sso-worker` và ứng dụng tự kết nối lại (`consumers >= 1`) và xác nhận `sso.lifecycle.dlq == 0` theo [Runbook 02](./02-dlq-and-outbox-recovery.md).

---

### 4D. Redis Sentinel Outage & Fail-Closed `503` Behavior

Cluster `sso-redis` (`namespace: sso-data`, 3 node + Sentinel `quorum: 2`, `failover-timeout: 15000ms`, `PDB minAvailable: 2`).

> **Hành vi Fail-Closed bắt buộc (Proposal v2.3 §2 Anti-Goals):**  
> Khi Redis không khả dụng hoàn toàn, các kiểm tra bảo mật dựa trên Redis (ví dụ `sid` denylist, Back-Channel Logout `jti` replay protection, OIDC `state`/`nonce` trên **QSystem** và BFF) **BẮT BUỘC fail-closed trả `HTTP 503 Service Unavailable`** — tuyệt đối **không** bỏ qua kiểm tra thu hồi phiên hay cho phép truy cập!

1. **Kiểm tra trạng thái master & Sentinel quorum:**
   ```bash
   REDIS_PASS=$(kubectl -n sso-data get secret sso-redis-auth-secret -o jsonpath='{.data.password}' | base64 -d)
   kubectl -n sso-data exec sso-redis-0 -c sentinel -- \
     redis-cli -p 26379 -a "$REDIS_PASS" --no-auth-warning SENTINEL master sso-redis
   kubectl -n sso-data exec sso-redis-0 -c sentinel -- \
     redis-cli -p 26379 -a "$REDIS_PASS" --no-auth-warning SENTINEL replicas sso-redis
   ```
2. **Nếu Sentinel chưa tự failover do master treo nửa vời:**
   ```bash
   kubectl -n sso-data exec sso-redis-0 -c sentinel -- \
     redis-cli -p 26379 -a "$REDIS_PASS" --no-auth-warning SENTINEL failover sso-redis
   ```
3. **Nếu mất toàn bộ quorum (2/3 node chết):** khôi phục lại tối thiểu 2 pod `sso-redis-*` lên trạng thái `Ready`; ngay khi master mới hoạt động, QSystem và BFF sẽ tự kết nối lại và hết `503`.

---

### 4E. Vault Raft HA Unseal & Standby Promotion

Cluster `vault` (`namespace: vault`, `replicas: 3`, Raft integrated storage, TLS `tls_disable = 0`, `PDB minAvailable: 2`).

1. **Kiểm tra trạng thái seal & Raft peers trên cả 3 node:**
   ```bash
   for i in 0 1 2; do
     echo "=== vault-$i ==="
     kubectl -n vault exec "vault-$i" -- vault status || true
   done
   kubectl -n vault exec vault-0 -- vault operator raft list-peers
   ```
2. **Nếu leader gặp sự cố:** một node standby đã unseal sẽ tự động thắng bầu cử Raft và nhận label `vault-active=true` (Service `vault-active.vault.svc.cluster.local:8200` tự chuyển lưu lượng).
   - Nếu cần step-down leader hiện tại một cách chủ động:
     ```bash
     kubectl -n vault exec vault-0 -- vault operator step-down
     ```
3. **Nếu 1 hoặc nhiều node ở trạng thái `Sealed: true`** (`readinessProbe` `/v1/sys/health?standbyok=true` giữ pod NotReady nhưng `livenessProbe` giữ pod sống để unseal):
   - Triệu tập đủ ngưỡng **Key Custodians** (ví dụ `3-of-5` Shamir unseal keys) để thực hiện unseal lần lượt trên các pod bị seal:
     ```bash
     kubectl -n vault exec -it vault-1 -- vault operator unseal
     # Nhập từng unseal key từ từng Key Custodian riêng biệt (không lưu key vào shell history)
     ```
   - Xác minh `management-api` đọc lại được secret và External Secrets Operator (`SecretStore`) ở trạng thái `Ready`. **Nhắc lại:** `sso-worker` không có quyền và không phụ thuộc Vault.

---

## 5. Rollback Procedure

- **Keycloak / Management API / Worker deployment bị lỗi sau upgrade:**
  ```bash
  helm -n enterprise-sso rollback enterprise-sso <PREVIOUS_REVISION>
  kubectl -n enterprise-sso rollout status deploy/enterprise-sso-keycloak deploy/enterprise-sso-management-api deploy/enterprise-sso-sso-worker
  ```
- **CNPG PITR cutover không đạt kiểm chứng:** giữ nguyên cluster gốc `sso-postgres`, xóa cluster tạm `sso-postgres-pitr` và chọn mốc `targetTime` khác trước khi chuyển lưu lượng.
- **CNPG manual promote sai standby:** chạy lại `kubectl cnpg promote sso-postgres <preferred-instance> -n sso-data` sau khi xác nhận replication đồng bộ (`Streaming`).

---

## 6. Verification Criteria

- [ ] Tất cả 6 cảnh báo availability/SLO (`KeycloakInstanceDown`, `ManagementApiDown`, `SsoWorkerDown`, `DemoCrmDown`, `HighAuth5xxErrorRate`, `HighTokenEndpointLatencyP95`) đã trở về trạng thái `resolved`.
- [ ] Toàn bộ Pod ở `enterprise-sso`, `sso-data`, `vault` đều `Running` & `Ready`, PDB không bị vi phạm (`ALLOWED DISRUPTIONS >= 1` ở trạng thái ổn định).
- [ ] `kubectl cnpg status sso-postgres -n sso-data` báo `Cluster in healthy state`, `Continuous Backup` xanh, không có lag replication bất thường.
- [ ] RabbitMQ báo đủ 3 node online, `sso.lifecycle.dlq == 0`, và mọi sự kiện phát sinh trong lúc failover đã `100% ACKED`.
- [ ] Kiểm chứng lại baseline Helm HA & Chaos Drills trước khi đóng sự cố / sau mỗi lần thay đổi hạ tầng:
  ```powershell
  powershell -ExecutionPolicy Bypass -File infra/k8s/tests/verify-helm-ha.ps1
  powershell -ExecutionPolicy Bypass -File infra/docker/tests/verify-phase4-load-failover.ps1 -Profile smoke
  ```

---

## 7. Audit / Escalation Notes

- **Audit Trail:** Lưu log failover, mốc thời gian outage/recovery (đo thực tế RTO/RPO), và phiên bản PITR/Helm vào báo cáo Post-Incident Review (PIR) trong vòng 48 giờ.
- **Escalation:**
  - Mất đồng thời `>= 2` Availability Zones (mất quorum PostgreSQL/RabbitMQ/Vault/Redis trong cụm Single-Cluster 3-Node) → Kích hoạt ngay **Infrastructure Director & DR Committee** để dựng lại cụm mới từ S3 CNPG PITR + Vault Raft Snapshot (nhấn mạnh: không tự động failover sang site khác vì Active-Active Multi-Site DR nằm ngoài phạm vi kiến trúc hiện tại).
