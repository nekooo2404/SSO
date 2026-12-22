# Enterprise SSO Platform — Architecture & Implementation Design

**Date:** 2026-12-22  
**Status:** Draft (Pending Review & Approval)  
**Reference:** Báo cáo đề xuất giải pháp SSO doanh nghiệp v2.3 (17/12/2026)

---

## 1. Intent & Why

Doanh nghiệp cần xây dựng một nền tảng **Single Sign-On (SSO) tập trung, tự lưu trữ (self-hosted)** trên nền **Keycloak**, cho phép:
- Nhân viên đăng nhập một lần với **MFA bắt buộc** trên giao diện mang thương hiệu riêng (Keycloakify) và truy cập liền mạch nhiều ứng dụng nghiệp vụ (ERP, HRM, CRM, WMS...) mà không cần đăng nhập lại.
- Quản trị viên vận hành đa công ty (multi-tenant), khai báo ứng dụng/IP/CIDR, phê duyệt tác vụ nhạy cảm và theo dõi audit trên **Admin Portal tự phát triển** thay vì dùng màn hình mặc định của Keycloak.
- **Tách biệt hoàn toàn Xác thực (Authentication tại SSO) và Phân quyền nghiệp vụ (Authorization tại từng ứng dụng):** mỗi ứng dụng xác thực JWT cục bộ bằng JWKS cache và tự quyết định RBAC/ABAC/data scope trong App DB, không gọi SSO trên từng API request.
- Đảm bảo **HRM là nguồn danh tính gốc (Source of Truth)** và đồng bộ trạng thái vòng đời (tạo/sửa/khóa/nghỉ việc, global logout) bất đồng bộ có độ tin cậy cao tới các ứng dụng.

Workspace `d:\Projects\SSO` hiện đang trống (khởi tạo mới hoàn toàn). Thiết kế này định nghĩa kiến trúc tổng thể sẵn sàng mở rộng lên HA/Kubernetes và lộ trình triển khai cuốn chiếu từ bản chạy hoàn chỉnh trên Docker Compose.

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
- Triển khai đầy đủ các nguyên tắc và 22 luồng nghiệp vụ cốt lõi trong tài liệu đề xuất v2.3 theo lộ trình từng phase (bắt đầu từ Phase 1–3 chạy hoàn chỉnh trên Docker Compose, kèm manifest K8s/Helm HA 3 node).
- Đa công ty (multi-tenant) với cô lập danh tính theo **Realm riêng cho từng công ty (`LOGICAL_REALM`)**, sẵn sàng mở rộng sang **hạ tầng vật lý riêng (`PHYSICAL_INSTANCE`)** qua adapter.
- **HRM là nguồn danh tính gốc bắt buộc** cho nhân viên; Admin Portal quản lý metadata, thu hồi phiên, hỗ trợ MFA và tài khoản ngoại lệ (`LOCAL`).
- **Maker-Checker (Separation of Duties)** cho tác vụ nhạy cảm (kèm cờ `auto-approve` chỉ dành cho môi trường dev) và **IP/CIDR Probe Worker** thực tế có chống SSRF.
- **Bắt buộc MFA (TOTP/WebAuthn Passkey)** cho toàn bộ người dùng (cả Admin và nhân viên thường) ngay từ lần đăng nhập đầu tiên.
- Tích hợp **HashiCorp Vault** ngay từ đầu cho secret quản trị và client secret.
- Cung cấp **Java SDK tái sử dụng (`sso-java-sdk`)** và **2 ứng dụng mẫu (`demo-erp`, `demo-crm`)** để kiểm chứng thực tế toàn bộ ma trận nghiệm thu (SSO 2 app, cô lập audience, hết hạn grant độc lập JWT, global logout, app offline `PENDING`).

### Non-Goals (Giai đoạn đầu)
- Tích hợp giao thức SAML / ứng dụng legacy không hỗ trợ OIDC (để mở làm nhánh mở rộng riêng theo tài liệu).
- Tự động hóa provision cụm Kubernetes/PostgreSQL vật lý thật (Terraform/Crossplane) cho `PHYSICAL_INSTANCE` — chỉ thiết kế sẵn DB schema, API contract và `TenantProvisioner` interface.
- Triển khai Active-Active Multi-Site DR (tài liệu quy định không cam kết multi-site HA khi chưa đo latency/replication thực tế; chỉ cung cấp Single-Cluster HA 3 node + runbook backup/PITR).
- Lưu trữ hay quản lý role/permission nghiệp vụ của ERP/HRM/CRM trong Keycloak hoặc Management DB.

### Anti-Goals (Nguyên tắc bất biến — Tuyệt đối cấm)
- **Không fork Keycloak** và **không tự viết giao thức OAuth2/OIDC**.
- **Không dùng Password Grant** và **không truyền mật khẩu người dùng qua Management API / Admin Portal**.
- **Không đọc/ghi trực tiếp vào Database nội bộ của Keycloak** — mọi thao tác phải đi qua Keycloak Admin REST API bằng service account tối thiểu.
- **Không gọi Introspection, UserInfo hoặc Keycloak Admin API** trên đường xử lý API nghiệp vụ thông thường.
- **Không tự động cấp quyền ứng dụng** khi tạo user, đồng bộ HRM, đăng nhập thành công hoặc mở khóa tài khoản. Thiếu quyền → `403`.
- **Không tin `tenant_id` do trình duyệt gửi lên** và **không dùng email làm khóa cố định** — luôn định danh user theo `(iss, sub)` và tenant từ cấu hình/phiên tin cậy.
- **Không fail-open** khi JWKS, DB quyền hoặc phụ thuộc lỗi — luôn từ chối an toàn (`401`/`403`/`503`), không bỏ qua chữ ký, hạn token hoặc kiểm tra quyền.

---

## 3. Technical Constraints & Baseline Policies

Áp dụng nguyên bộ baseline trang 66 của tài liệu đề xuất (đã được xác nhận):

| Thông số | Giá trị áp dụng |
|---|---|
| **Access Token** | TTL **5 phút**; thuật toán **RS256** (cho phép mở rộng ES256); `aud` riêng cho từng ứng dụng/API; loại bỏ toàn bộ business roles khỏi token claims (`iss`, `sub`, `aud`, `exp`, `iat`, `jti`, `sid`, scope kỹ thuật tối thiểu). |
| **Session Idle / Max** | **App Idle:** 30 phút (tính theo hoạt động thật, không tính polling nền). **Client Session:** Idle 45 phút / Max 12 giờ. **SSO Session:** Idle 60 phút / Max 24 giờ. |
| **Refresh Token** | Refresh Token Rotation bật; phía BFF bắt buộc dùng **single-flight theo session** + **jitter** (cửa sổ refresh trước hạn 30–60 giây) + exponential backoff + circuit breaker. |
| **MFA Policy** | **Bắt buộc cho toàn bộ người dùng** (Admin + nhân viên thường) ngay từ lần đăng nhập đầu tiên. Hỗ trợ **TOTP** và **WebAuthn/Passkey** (ưu tiên Passkey). Yêu cầu **step-up MFA** (`max_age` / `acr`) cho các thao tác quản trị nhạy cảm. |
| **JWKS & Permission Cache** | JWKS cache TTL **15–60 phút** (single-flight fetch, cooldown, negative cache ngắn cho `kid` lạ, stale window có giới hạn khi SSO outage). Permission cache **1–5 phút**, tuyệt đối không sống lâu hơn `valid_until` của grant và invalidate ngay khi commit/nhận event. |
| **Secrets & Logging** | Secrets lưu tại **HashiCorp Vault**; log cấu trúc kèm `correlation_id` và `operation_id`, bắt buộc che (redact) token, password, secret và PII nhạy cảm. |

---

## 4. Architectural Approaches Considered

Ba phương án tổ chức backend trên cùng cấu trúc Monorepo đã được đánh giá:

| Phương án | Mô tả | Đánh đổi |
|---|---|---|
| **Phương án A (Đã chọn)** | **Monorepo + 2 dịch vụ Backend tách ranh giới bảo mật:** `management-api` (Admin BFF/API, Maker-Checker, HRM Sync, Outbox writer, Keycloak/Vault client) và `sso-worker` (IP/CIDR Probe Worker, Outbox Relay → RabbitMQ, ACK/DLQ reconciliation, bulk throttling). | Tách ranh giới mạng an toàn cho IP Probe Worker (không nắm giữ secret Keycloak/Vault để chặn blast-radius nếu xảy ra SSRF), tách tải nền khỏi API quản trị, nhưng vẫn đủ gọn (chỉ 2 service Java lõi) để phát triển và debug nhanh. |
| **Phương án B** | **Single Modular Monolith** (`sso-platform` gộp cả Management API và IP Probe Worker). | Khởi tạo nhanh nhất, nhưng đặt thành phần gọi mạng ra ngoài (IP probe) chung process/network namespace với thành phần giữ admin secret Keycloak/Vault — kém an toàn trên production. |
| **Phương án C** | **Full Microservices** (tách 5+ service: tenant, app-registry, hrm-sync, event-bridge, ip-probe, approval). | Scale độc lập từng module, nhưng phát sinh lớn boilerplate, độ phức tạp triển khai và giao dịch phân tán không cần thiết ở Phase 1–2. |

**Lựa chọn:** **Phương án A** — cân bằng tốt nhất giữa an toàn kiến trúc (defense-in-depth) và tốc độ triển khai thực tế.

---

## 5. System Architecture & Monorepo Layout

### 5.1 High-Level Component & Trust Boundaries

```text
[Browser: Employee / Admin]
       │ HTTPS (TLS)
       ▼
[Nginx / WAF / LB]
  ├── login.sso.local ──────────► [Keycloak Cluster (HA)] ──► [PostgreSQL (keycloak DB)]
  │                                  ▲   │ (Keycloakify JAR)
  │                    Admin API     │   │ Back-Channel Logout
  ├── admin.sso.local ──► [Admin UI] │   ▼
  │                         │ OIDC/BFF   [demo-erp / demo-crm (BFF + API + App DB + Redis)]
  │                         ▼                ▲
  │                  [management-api]        │ RabbitMQ (Per-App Queues + DLQ)
  │                    ├── [PostgreSQL (management DB + Outbox)]
  │                    ├── [HashiCorp Vault] (Service Account & Client Secrets)
  │                    └── HRM Inbound Sync API ◄── [HRM System / Dev Simulator]
  │
  │   (Isolated Network Zone — NO Vault/Keycloak Admin Secrets)
  └── [sso-worker] ──► Reads Outbox/Jobs from [management DB]
                   ──► Publishes/Monitors [RabbitMQ]
                   ──► Controlled Outbound DNS/TCP/TLS Probe (Anti-SSRF)
```

### 5.2 Repository Layout (`d:\Projects\SSO`)

Công nghệ build (quyết định kỹ thuật đề xuất): **Maven multi-module** cho hệ Java 21 / Spring Boot 3, **pnpm workspace** (hoặc npm) cho Frontend React/TypeScript, **Flyway** cho quản lý migration PostgreSQL.

```text
d:\Projects\SSO/
├── pom.xml                           # Parent Maven POM (Java 21, Spring Boot 3.4+)
├── services/
│   ├── management-api/               # Admin BFF/REST API, Maker-Checker, HRM Sync, Vault, Keycloak Admin Client
│   └── sso-worker/                   # IP/CIDR Anti-SSRF Probe Worker, Outbox Relay, DLQ/ACK Reconciler
├── libs/
│   └── sso-java-sdk/                 # Reusable Spring Boot Starter (OIDC BFF, Offline JWT/JWKS, Local RBAC/ABAC, Lifecycle Consumer)
├── apps/
│   ├── demo-erp/                     # Pilot App 1: ERP (BFF + API + Local DB + ABAC order approval)
│   └── demo-crm/                     # Pilot App 2: CRM (BFF + API + Local DB + toggleable offline simulation)
├── frontend/
│   ├── keycloak-theme/               # Keycloakify (React + TypeScript -> JAR artifact)
│   └── admin-portal/                 # Custom Admin Portal (React + TypeScript + Vite)
├── infra/
│   ├── docker/                       # docker-compose.yml, Nginx config, Vault init, Keycloak realm bootstrap
│   └── k8s/                          # Helm chart / K8s manifests (Keycloak 3-node HA, PG HA, RabbitMQ, Vault)
└── docs/
    ├── superpowers/specs/            # Design specs
    └── runbooks/                     # Operational runbooks (Key rotation, DLQ, Failover, Incident)
```

---

## 6. Detailed Subsystem Design

### 6.1 Multi-Tenant & Admin Identity Model (Hình 03, 09)

- **3 tầng Realm rõ ràng:**
  1. `master`: Chỉ dùng cho break-glass và technical service account cấp quản trị (lưu credential trong Vault), không cho người dùng thông thường đăng nhập.
  2. `platform`: Chứa danh tính **Global Enterprise Admin** (tạo/sửa/xóa công ty, duyệt kiến trúc/an ninh mạng, xem audit toàn hệ thống).
  3. `<tenant-slug>` (ví dụ `cty-a`, `cty-b`): Mỗi công ty là 1 Keycloak Realm riêng (`isolation_mode = LOGICAL_REALM`), chứa danh tính **Tenant Admin** và toàn bộ nhân viên công ty đó.
- **Cô lập tenant nghiêm ngặt:**
  - `management-api` xác định phạm vi tenant của Admin từ JWT `iss` đã xác minh + bảng `admin_bindings` trong Management DB — **tuyệt đối không tin `tenant_id` từ request body/header**.
  - Tenant Admin không được gán quyền `realm-admin` toàn năng trong Keycloak; mọi thao tác đều đi qua `management-api` kiểm tra quyền theo tenant rồi mới gọi Keycloak Admin API bằng service account tối thiểu.
- **Adapter cho `PHYSICAL_INSTANCE`:**
  - Bảng `tenants` lưu `isolation_mode` (`LOGICAL_REALM` | `PHYSICAL_INSTANCE`), `issuer_url`, `keycloak_endpoint`, `vault_secret_path`, `status` (`PROVISIONING`, `ACTIVE`, `DECOMMISSIONING`, `DELETED`, `FAILED`), `version` (optimistic locking).
  - Giao diện Java `TenantProvisioner` có 2 implementation: `LogicalRealmProvisioner` (triển khai đầy đủ) và `PhysicalInstanceProvisioner` (stub/extensible hook cho phase K8s automation).
- **Template cấu hình Realm mặc định khi tạo công ty (`LogicalRealmProvisioner`):**
  - Bật bắt buộc MFA (TOTP + WebAuthn/Passkey) cho tất cả user ngay lần login đầu.
  - Cấu hình sẵn Password Policy, Brute Force Detection, Token/Session Timeout đúng baseline mục 3.
  - Gắn sẵn custom theme JAR (Keycloakify) và client scope loại bỏ business roles khỏi Access Token.
  - **Tự động tạo OIDC client `admin-portal`** trong mỗi tenant realm mới (lưu secret vào Vault) để Tenant Admin có thể đăng nhập vào `admin.sso.local`.
- **Định tuyến Multi-realm động (Our Call):**
  - Cả `management-api` (cho Admin Portal) và `sso-java-sdk` (cho các app dùng chung như `demo-erp`, `demo-crm`) đều dùng **Dynamic `ClientRegistrationRepository`** đọc cấu hình realm/client từ DB + Vault/secret store.
  - Người dùng chọn công ty/tenant tại màn hình nhập mã công ty hoặc qua path (`/t/<tenant-slug>/login`, mặc định `platform` cho Global Admin) để BFF redirect đúng realm Keycloak. Sau khi callback về, hệ thống **chỉ tin `iss` đã xác minh từ ID Token/JWT** theo allowlist tin cậy — không tin `tenant_id` từ client cho phân quyền.
- **Xóa công ty (`DECOMMISSIONING`):**
  - Chặn login/token mới ở realm mục tiêu → phát sự kiện `TENANT_DISABLED` tới các app → chờ app khóa tenant local & gửi ACK (không tác động app dùng chung của công ty khác) → kiểm tra retention/legal hold → mới xóa realm và giữ lại bản ghi `tombstone` + audit.

### 6.2 HRM as Authoritative Identity Source & User Lifecycle (Hình 07, 08, 20)

- **HRM Inbound Sync API** (trên `management-api`, `POST /api/v1/hrm/identity-events`):
  - Xác thực bằng OAuth2 Client Credentials với **HRM service client đặt tại realm `platform`** (có scope `hrm:sync`) kết hợp header `Idempotency-Key` và chữ ký HMAC (secret lưu trong Vault) *(Our Call)*.
  - Payload chuẩn: `{ operationId, tenantId, employeeCode, sourceVersion, eventType (USER_CREATED | USER_UPDATED | USER_DISABLED | USER_ENABLED | USER_DELETED), profile }`.
  - **Kiểm soát thứ tự & bất biến:** Kiểm tra `sourceVersion > currentVersion` (event cũ/trùng → ACK bỏ qua an toàn); tạo/cập nhật user trong Keycloak đúng realm; **giữ bất biến `(iss, sub)`** (sửa email không đổi khóa định danh; chuyển công ty là workflow migration riêng).
  - **Kích hoạt tài khoản mới (`USER_CREATED`):** Sau khi tạo user trong Keycloak, `management-api` gọi Keycloak `execute-actions-email` với required actions `UPDATE_PASSWORD` và `CONFIGURE_TOTP` để gửi link kích hoạt qua SMTP (Mailpit ở môi trường dev) *(Our Call)*.
  - **Legal Hold:** Kiểm tra theo cờ `legal_hold` (boolean + lý do) lưu trong Management DB cho từng user/tenant (chưa tích hợp hệ thống pháp chế bên ngoài ở Phase 1–2) *(Our Call)*.
  - Khi `USER_DISABLED` (nhân viên nghỉ việc): khóa tài khoản trong Keycloak + gọi API thu hồi toàn bộ phiên Keycloak → ghi Outbox sự kiện `USER_DISABLED` phát qua RabbitMQ tới tất cả app của tenant.
  - Khi `USER_ENABLED` (mở khóa lại): cập nhật trạng thái danh tính sang active, **không tự động khôi phục quyền/grant đã bị thu hồi tại các app**.
- **Quyền của Admin Portal đối với User:**
  - Các user có `identity_source = HRM`: thông tin định danh/trạng thái công việc ở chế độ **chỉ đọc** trên Admin Portal; Tenant Admin chỉ được xem, quản lý metadata nội bộ, hỗ trợ reset MFA (qua quy trình xác minh), và thu hồi phiên khẩn cấp.
  - Tài khoản ngoại lệ (`identity_source = LOCAL`, ví dụ nhà thầu, tài khoản kỹ thuật): Tenant Admin được phép tạo/sửa/khóa/xóa theo đúng quy trình kiểm tra trùng, legal hold và **chặn xóa admin cuối cùng của tenant**.
- **Dev HRM Simulator:** Tích hợp tab/API giả lập HRM (chỉ kích hoạt ở profile `dev`) để gửi sự kiện tạo nhân viên, đổi email, nghỉ việc và kiểm thử end-to-end.

### 6.3 Governance, Maker-Checker (SoD) & Operation Tracking (Hình 02–10)

- **Ma trận vai trò & thẩm quyền Maker-Checker (Our Call — theo 3 vai trò trong `admin_bindings`):**

  | Tác vụ nhạy cảm | Người yêu cầu (Maker) | Người phê duyệt (Checker, bắt buộc khác `sub`) |
  |---|---|---|
  | `TENANT_CREATE`, `TENANT_DELETE` | `GLOBAL_ADMIN` | `GLOBAL_ADMIN` khác hoặc `SECURITY_APPROVER` |
  | `APP_REGISTER`, `APP_IP_CHANGE`, `APP_OFFBOARD` | `TENANT_ADMIN` hoặc `GLOBAL_ADMIN` | `SECURITY_APPROVER` hoặc `GLOBAL_ADMIN` |
  | `USER_DELETE` | `TENANT_ADMIN` (đúng tenant) | `TENANT_ADMIN` khác cùng tenant hoặc `GLOBAL_ADMIN` |

- **Luật Separation of Duties (SoD) & Step-up MFA:**
  - `approver_sub` bắt buộc khác `requester_sub` (kiểm tra ở tầng backend).
  - **Step-up MFA (Our Call):** Vì mọi Admin đã bắt buộc MFA khi đăng nhập, các endpoint tạo/duyệt yêu cầu nhạy cảm kiểm tra claim `auth_time` trong phiên hiện tại (yêu cầu `now - auth_time <= 900s` — 15 phút). Nếu quá hạn, BFF trả `403 STEP_UP_REQUIRED` để Admin Portal tự động redirect OIDC kèm `max_age=900` buộc xác thực lại + MFA mà không cần tạo luồng LoA phức tạp riêng.
  - Mọi thao tác gắn `operation_id` duy nhất và `version` (optimistic locking chống ghi đè đồng thời -> trả `409 Conflict`).
  - Hỗ trợ cờ `sso.governance.auto-approve-enabled` (mặc định `false`; ứng dụng **từ chối khởi động** nếu bật `true` khi chạy profile `prod`) để tiện test ở môi trường local/dev.
- **Đối soát lỗi gọi Keycloak Admin API (giữ đúng ranh giới bảo mật — Our Call):**
  - Lỗi `4xx` cố định → chuyển trạng thái `FAILED` kèm lý do, không retry mù.
  - Lỗi `timeout` / `429` / `5xx` → ghi trạng thái `PENDING_RECONCILE`. **Scheduled reconciler chạy ngay trong `management-api`** (nơi duy nhất giữ Keycloak Admin & Vault credentials) sẽ truy vấn trạng thái thực tế trên Keycloak trước khi retry có backoff, hết lượt đẩy vào cảnh báo vận hành. **`sso-worker` tuyệt đối không gọi Keycloak Admin API hay Vault.**

### 6.4 App Registry & Anti-SSRF IP/CIDR Probe Worker (Hình 04, 05, 06, 10)

- **Vòng đời khai báo ứng dụng:**
  - `DRAFT` (chờ phê duyệt) → `PENDING_NETWORK` (đưa job sang `sso-worker` probe) → `REGISTERED` (tạo OIDC client ở Keycloak ở trạng thái **`disabled`**, lưu secret confidential client vào **Vault**) → `PILOT` (bật client cho nhóm thử nghiệm / môi trường UAT để chạy kiểm thử Hình 05; có thể tách client riêng theo `environment = UAT | PROD`) → `ACTIVE` (go-live toàn bộ sau khi pilot đạt SLO).
- **Bàn giao Client Secret & Topology `aud` (Our Call):**
  - Mỗi ứng dụng (gồm BFF + Resource Server API của ứng dụng đó) được khai báo là **1 confidential OIDC client** theo bộ `(app, tenant, environment)` kèm Audience protocol mapper riêng (`aud = <client_id>`). Gọi API chéo giữa các app (service-to-service / token exchange) nằm ngoài phạm vi Phase 1–3.
  - Secret của confidential client được lưu tại Vault (`secret/sso/tenants/<slug>/clients/<client-id>`). Ứng dụng trên K8s/Docker đọc secret trực tiếp qua Vault / External Secrets; ngoài ra Admin Portal cung cấp chức năng **one-time audited secret handoff** (chỉ hiển thị một lần sau khi xác thực step-up MFA và ghi audit) cho đội ứng dụng khi tích hợp.
- **Mô hình IP/CIDR:**
  - Lưu theo `app_id + tenant_id + environment + version`, phân tách rõ `SERVICE_VIP` (IP/CIDR đích + port) và `EGRESS_NAT` (IP nguồn tùy chọn cho kết nối backend-to-token, không dùng để chặn trình duyệt người dùng).
  - Hỗ trợ IPv4/IPv6, nhiều IP/CIDR, VIP dùng chung (có cờ ngoại lệ đã duyệt) và trạng thái `PROBE_EXEMPT_NA` (đã duyệt miễn probe khi không có kết nối server-to-server).
- **Cơ chế Anti-SSRF trên `sso-worker`:**
  - Worker chạy ở container/network tách biệt, **không có quyền truy cập Vault hay Keycloak Admin credentials**.
  - Quy trình probe: (1) Phân giải DNS của FQDN; (2) Kiểm tra mọi IP sau phân giải nằm trong dải IP đã được phê duyệt và **chặn tuyệt đối** loopback (`127.0.0.0/8`, `::1`), link-local / cloud metadata (`169.254.0.0/16`, `fe80::/10`), multicast và dải nội bộ nhạy cảm theo allowlist; (3) Mở kết nối TCP đúng port đã duyệt; (4) Xác minh TLS handshake & chứng chỉ khớp hostname (SNI); (5) Gọi health endpoint đã duyệt với **tắt tự động follow redirect**, timeout cứng (ví dụ 5s) và giới hạn retry.
- **Luồng đổi IP đang sử dụng (Hình 06):**
  - Tạo phiên bản cấu hình `STAGED` (giữ song song IP cũ trong cửa sổ chuyển đổi) → `sso-worker` probe IP mới → nếu lỗi, rollback bản `STAGED` mà không ảnh hưởng IP cũ → nếu đạt, cutover lưu lượng → xác nhận ổn định rồi gỡ IP cũ và nâng version `ACTIVE`. **Tuyệt đối không đổi `client_id`, `issuer` hay quyền nghiệp vụ tại app.**

### 6.5 Event Bridge, RabbitMQ Topology & Global Logout (Hình 19, 20)

- **Transactional Outbox + Reconciliation:**
  - Khi `management-api` hoàn tất cập nhật danh tính/tenant/app hoặc thu hồi phiên trên Keycloak, bản ghi sự kiện được lưu vào bảng `outbox_events` trong Management DB (`event_id`, `tenant_id`, `issuer`, `subject`, `event_type`, `version`, `payload`, `status`).
  - `sso-worker` đọc `outbox_events` (dùng `SELECT ... FOR UPDATE SKIP LOCKED`), phát lên RabbitMQ exchange `sso.lifecycle.exchange` (topic exchange theo routing key `<tenant>.<event_type>`) và cập nhật bảng `event_deliveries` theo từng app đã đăng ký của tenant.
- **RabbitMQ Topology:**
  - Mỗi ứng dụng có durable queue riêng (ví dụ `sso.app.erp.events`, `sso.app.crm.events`), binding theo danh sách tenant mà app phục vụ.
  - Cấu hình retry queue có TTL tăng dần (backoff) và **Dead-Letter Exchange / Queue (`*.dlq`)** sau khi hết số lần thử.
  - App consumer xử lý idempotent theo `event_id` + `version`, commit DB local rồi gửi ACK về RabbitMQ và báo trạng thái ACK về `management-api` (hoặc qua reply queue `sso.ack.queue`) để cập nhật hội tụ (`CONVERGED` vs `PENDING`).
- **Global Logout (Hình 19):**
  - **Local Logout:** Chỉ hủy session server của app hiện tại và xóa cookie local; phiên SSO vẫn còn.
  - **Global Logout:** App hủy session local → gọi Keycloak RP-Initiated Logout (hoặc Admin gọi revoke phiên theo `realm/sid/sub`) → Keycloak gửi **OIDC Back-Channel Logout** (`logout_token` có chữ ký) tới các app + `management-api` phát bổ sung sự kiện `SESSION_REVOKED` qua RabbitMQ cho các app offline.
  - Nếu bất kỳ app nào đang offline chưa ACK, trạng thái trả về là **`GLOBAL_LOGOUT_PENDING`** (không báo hoàn tất toàn bộ), tiếp tục retry/đối soát cho đến khi hội tụ; JWT đã cấp còn hạn bị chặn tại app nhờ kiểm tra trạng thái local / `sid` denylist trên Redis.

### 6.6 Frontend: Keycloakify Login Theme & Custom Admin Portal (Hình 02, 11, 12)

- **Keycloakify Login Theme (`frontend/keycloak-theme`):**
  - React + TypeScript đóng gói thành file `.jar` mount vào Keycloak (`/opt/keycloak/providers/`).
  - Hỗ trợ song ngữ **Tiếng Việt / Tiếng Anh**, giao diện mang nhận diện doanh nghiệp: Login, TOTP Setup/Verify, WebAuthn/Passkey Setup/Verify, Quên mật khẩu (phản hồi trung tính chống lộ tài khoản, hướng dẫn quy trình riêng nếu tài khoản thuộc AD read-only), Đổi mật khẩu bắt buộc (Required Actions), màn hình Lỗi có mã tra cứu.
  - Giữ nguyên `action URL` và context bảo mật của Keycloak; không gọi trực tiếp Management API.
- **Custom Admin Portal (`frontend/admin-portal`):**
  - React + TypeScript + Vite, giao tiếp với `management-api` qua cơ chế **BFF + Session Cookie (`Secure`, `HttpOnly`, `SameSite=Lax/Strict`) + CSRF token**.
  - Các phân hệ chính:
    1. **Dashboard:** Tổng quan tenant, app đang hoạt động, hàng đợi chờ duyệt, độ trễ đồng bộ (event lag) & số lượng bản ghi DLQ.
    2. **Quản lý Công ty (Global Admin):** Tạo/sửa/xóa tenant, cấu hình policy, theo dõi tiến trình provisioning/decommissioning.
    3. **Quản lý Ứng dụng & IP/CIDR:** Khai báo app mới, theo dõi trạng thái probe mạng, quy trình đổi IP (`STAGED`/cutover/rollback), gỡ tích hợp theo tenant hoặc toàn app.
    4. **Quản lý Người dùng:** Danh sách user theo tenant (phân biệt rõ `HRM` chỉ đọc và `LOCAL` ngoại lệ), thu hồi phiên, đặt lại MFA, yêu cầu xóa có kiểm tra legal hold / admin cuối.
    5. **Trung tâm Phê duyệt (Approvals):** Danh sách yêu cầu Maker-Checker chờ duyệt, so sánh thay đổi (diff), nút Duyệt / Từ chối (yêu cầu step-up MFA).
    6. **Nhật ký Audit & Đối soát (Audit & DLQ):** Tra cứu theo `operation_id`, `correlation_id`, tenant, actor; nút retry thủ công cho bản ghi `PENDING`/`DLQ`.
    7. **HRM Sync Simulator (chỉ hiển thị ở `dev`):** Gửi nhanh sự kiện HRM (tạo/sửa/nghỉ việc/mở khóa) để kiểm thử luồng đồng bộ.

### 6.7 Reusable Java SDK (`sso-java-sdk`) & Pilot Apps (`demo-erp`, `demo-crm`) (Hình 11–21)

- **`libs/sso-java-sdk` (Spring Boot Starter):**
  - **OIDC BFF Module:** Authorization Code + **PKCE S256**, `state`/`nonce` lưu server-side dùng một lần, đổi code tại `/token` (không retry mù khi `invalid_grant`/timeout), xác minh ID Token đầy đủ, lưu Access/Refresh Token phía server (Redis), phát session cookie an toàn + rotate session ID + CSRF.
  - **Activity & Controlled Refresh Module:** Endpoint nhận tín hiệu hoạt động thật gộp từ UI (ví dụ mỗi 60 giây, bỏ qua polling nền) cập nhật `last_activity` theo giờ server; cơ chế **single-flight theo session + jitter** gọi refresh trong cửa sổ 30–60 giây trước hạn; xử lý rotation/replay, backoff & circuit breaker khi SSO trả `429/5xx`.
  - **Offline JWT Validator Module:** Xác minh chữ ký cục bộ bằng JWKS cache (TTL 15–60p, single-flight fetch, cooldown, negative cache ngắn cho `kid` lạ, stale window có giới hạn khi SSO outage). Chặn `alg=none`, chặn ID Token dùng làm Bearer, kiểm tra chặt `iss` (allowlist), `aud` (đúng app), `exp`/`nbf`. Trả chuẩn `401` (token lỗi/hết hạn) hoặc `503` (lỗi hạ tầng không thể xác minh).
  - **Local Authorization & Lifecycle Module:** Ánh xạ `(iss, sub, tenant_id)` sang `local_users` (hỗ trợ JIT tạo hồ sơ không quyền); kiểm tra `grants` (`role`, `permission`, `data_scope`, `valid_from`, `valid_until`, `version`) và trạng thái user/tenant local; cache quyền TTL 1–5p không vượt quá `valid_until` và invalidate ngay khi có thay đổi; nhận OIDC Back-Channel Logout (`logout_token` + chống replay `jti`) và consume RabbitMQ lifecycle events (idempotent theo `event_id` + `version`, ACK).
- **2 Pilot Apps (`apps/demo-erp` & `apps/demo-crm`):**
  - **`demo-erp`:** Quản lý đơn hàng có RBAC + ABAC thực tế (`order.read`, `order.approve` giới hạn theo chi nhánh `B01` và hạn mức `≤ 50 triệu đồng`, có thời hạn grant `valid_until` và màn hình xin cấp/gia hạn quyền tại app — đúng tình huống Hình 15, 16, 17).
  - **`demo-crm`:** Quản lý khách hàng cơ bản, dùng để kiểm chứng: (1) SSO sang app thứ 2 không phải nhập lại mật khẩu (Hình 14); (2) Token ERP gửi sang CRM bị chặn `401` do sai `aud` (Hình 16); (3) Nút/API giả lập **CRM offline** để kiểm chứng trạng thái `GLOBAL_LOGOUT_PENDING` và đồng bộ khóa tài khoản khi CRM online trở lại (Hình 19, 20).

### 6.8 Secrets (HashiCorp Vault) & Infrastructure (Docker + K8s HA)

- **HashiCorp Vault:**
  - `SecretStore` interface trong `management-api` dùng `VaultSecretStore` (Spring Vault KV v2).
  - Cấu trúc đường dẫn: `secret/sso/keycloak/admin` (service account), `secret/sso/tenants/<slug>/clients/<client-id>` (confidential client secrets), `secret/sso/hrm/hmac` (signing secret cho HRM sync).
  - Trong Docker Compose dev: chạy Vault server kèm script bootstrap tự động enable KV v2 và nạp initial secrets (không commit production secrets vào Git).
- **Docker Compose (`infra/docker/docker-compose.yml`):**
  - Chạy trọn bộ cục bộ bằng một lệnh: PostgreSQL (init 4 DB tách biệt: `keycloak`, `management`, `demo_erp`, `demo_crm`), Keycloak 26+ (mount Keycloakify theme JAR + cấu hình reverse proxy), RabbitMQ (kèm management UI), HashiCorp Vault, Redis, Mailpit (SMTP server cục bộ để test email quên mật khẩu Hình 12), Nginx (TLS self-signed + routing domain `login.sso.local`, `admin.sso.local`, `erp.sso.local`, `crm.sso.local`), cùng các service `management-api`, `sso-worker`, `admin-portal`, `demo-erp`, `demo-crm`.
- **Kubernetes / Helm HA Baseline (`infra/k8s/`):**
  - Manifests tham khảo cho production: Keycloak Deployment 3 replicas (Infinispan clustering qua JDBC_PING/DNS_PING, readiness/liveness probes, PDB), tham khảo PostgreSQL HA (Patroni/CloudNativePG), RabbitMQ Cluster, Vault / External Secrets Operator, Ingress/WAF rate-limiting (phân loại quota riêng cho login/refresh/admin).

---

## 7. Phased Delivery Roadmap & Acceptance Verification

1. **Phase 1 — Infrastructure & SSO Core:**
   - Dựng Docker Compose đầy đủ (PostgreSQL, Keycloak, Vault, RabbitMQ, Redis, Mailpit, Nginx).
   - Xây dựng & đóng gói **Keycloakify Login Theme JAR** (Login, bắt buộc MFA TOTP/Passkey, Forgot Password trung tính, đa ngôn ngữ VI/EN).
   - Bootstrap realm `platform` và template realm chuẩn (baseline token/session/MFA).
2. **Phase 2 — Management Plane, HRM Sync & Worker:**
   - Xây dựng `management-api` (Flyway schema, Vault `SecretStore`, Keycloak Admin API client, Multi-tenant Logical Realm CRUD, Maker-Checker SoD, HRM Inbound Sync API, App Registry, Outbox, Audit).
   - Xây dựng `sso-worker` (IP/CIDR Anti-SSRF Probe Worker, Outbox Relay → RabbitMQ, ACK/DLQ monitor).
   - Xây dựng **Admin Portal** (React/TS) kết nối BFF `management-api` kèm Dev HRM Simulator.
3. **Phase 3 — Java SDK, Pilot Apps & Acceptance Matrix:**
   - Xây dựng `libs/sso-java-sdk` (OIDC BFF, single-flight/jitter refresh, offline JWT/JWKS cache, local RBAC/ABAC grant engine, Back-Channel Logout + RabbitMQ consumer).
   - Xây dựng `apps/demo-erp` và `apps/demo-crm`.
   - Chạy kiểm thử tự động & thủ công phủ toàn bộ Ma trận nghiệm thu trang 67–68 (Hình 02–21).
4. **Phase 4 — Hardening, K8s HA & Load/Failover Verification:**
   - Hoàn thiện manifest K8s/Helm HA 3 node, bộ kịch bản load test (k6) mô phỏng login spike + refresh đồng thời + bulk import, kịch bản failover & runbook vận hành (key rotation, DLQ recovery).

### Ma trận Nghiệm thu Tối thiểu (trích từ Tài liệu Đề xuất v2.3, trang 67–68)

| Nhóm / Luồng | Ca kiểm thử tối thiểu bắt buộc đạt | Kỳ vọng |
|---|---|---|
| **Admin (H02)** | Thiếu quyền, thiếu step-up MFA, stale version (`409`), bulk import, timeout sau commit, lỗi theme JAR | Không gọi Keycloak Admin API trái phép; audit, đối soát, không tạo trùng; rollback theme an toàn. |
| **Tạo/Xóa công ty (H03, H09)** | Trùng mã, lỗi tạo realm, admin sai scope, cross-tenant, xóa tenant dùng chung app, mất ACK | Không kích hoạt một phần; cô lập tenant; không ảnh hưởng tenant khác; giữ khóa khi chưa đủ ACK. |
| **App & IP/CIDR (H04–06, H10)** | Trùng mã, IP/CIDR sai/quá rộng, VIP chung, DNS/TLS lỗi, SSRF bị chặn, đổi IP cutover/rollback, gỡ 1 tenant khi JWT còn hạn | Client giữ `disabled` đến khi duyệt `PILOT`/`ACTIVE`; đổi IP không đổi Client ID/grant; chặn local và không xóa dữ liệu nghiệp vụ khi offboard. |
| **User Lifecycle (H07, H08, H20)** | Nguồn HRM/LOCAL, user trùng, app từ chối grant, xóa admin cuối, legal hold, khóa/mở user, event trùng/sai thứ tự/DLQ, app offline | SSO user độc lập grant; không tự cấp quyền khi tạo hoặc mở khóa; hội tụ trạng thái và đo event lag. |
| **Login, MFA & Reset (H11–12)** | Đúng/sai mật khẩu, brute-force lock, MFA sai/hủy, required action, SMTP lỗi, link reset hết hạn/replay | Không cấp code nếu chưa hoàn tất xác thực + MFA; phản hồi trung tính không lộ tài khoản. |
| **Callback & SSO 2 App (H13–15)** | Sai `state`/`nonce`, replay `code`, token exchange lỗi, vào app thứ 2 không phải nhập lại mật khẩu, app thứ 2 thiếu quyền | Không tạo phiên sai; `403` và màn xin quyền tại app nếu thiếu grant. |
| **API & Quyền Local (H16–17)** | Thiếu JWT, giả chữ ký, sai `aud`/`iss` (dùng token ERP gọi CRM), hết hạn, user khóa, vượt hạn mức ABAC, grant hết hạn khi JWT còn hạn, DB/cache lỗi | Trả đúng `401`/`403`/`503`; refresh JWT không gia hạn grant nghiệp vụ; fail-closed khi kho quyền lỗi. |
| **Refresh & Logout (H18–19)** | Nhập form lâu, idle/max, đa tab (single-flight), rotation/replay, `429`/`5xx`, local vs global logout, CRM offline, replay logout token | Active không bị logout khi refresh thành công; giữ nháp an toàn; global logout trả `PENDING` khi CRM offline. |
| **JWKS & HA (H21–22)** | Xoay key, `kid` lạ hàng loạt (negative cache), JWKS outage (stale window), node/DB failover, login spike + bulk import | Fail-closed; không gây fetch bão lên SSO; đo được RTO/RPO và SLO trên môi trường test. |

---

## 8. Decisions Left to the Builder

Các chi tiết kỹ thuật sau được để mở cho quá trình lập kế hoạch chi tiết (implementation plan) mà không làm thay đổi kiến trúc đã thống nhất:
- Thư viện UI component cụ thể cho `admin-portal` và `keycloak-theme` (khuyến nghị Tailwind CSS + shadcn/ui hoặc Ant Design).
- Chi tiết bảng DB phụ trợ (chỉ mục, tên cột cụ thể) và cấu trúc package nội bộ trong từng module Spring Boot.
- Cách sinh chứng chỉ TLS local cho môi trường Docker dev (mkcert hoặc OpenSSL script trong `infra/docker/certs/`).
- Chi tiết kịch bản test cụ thể (JUnit 5 / Testcontainers / Playwright / k6) miễn đáp ứng đủ các ca kiểm thử tối thiểu tại trang 67–68 của tài liệu đề xuất.
