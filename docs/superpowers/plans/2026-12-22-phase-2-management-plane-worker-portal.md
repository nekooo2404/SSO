# Phase 2: Management Plane, HRM Sync, Worker & Admin Portal Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build and integrate the Management Plane (`services/management-api`, `services/sso-worker`, and `frontend/admin-portal`) implementing multi-tenant logical realm CRUD, 3-role Maker-Checker (SoD) with step-up MFA, HRM authoritative inbound identity sync, App Registry with anti-SSRF IP/CIDR probing and staged cutover/rollback, Transactional Outbox + RabbitMQ Event Bridge, and full audit logging per Proposal v2.3 Figures 02–10 and 20.

**Architecture:** Two strictly separated Java 21 / Spring Boot 3.4.3 backend services (`management-api` holding Vault + Keycloak Admin REST access and scheduled Keycloak reconciliation; `sso-worker` running in an isolated boundary with zero Vault/Keycloak credentials to execute anti-SSRF IP/CIDR probes, Outbox → RabbitMQ relay, and ACK/DLQ convergence), backed by PostgreSQL (`management` DB via Flyway), RabbitMQ, HashiCorp Vault, and a React + TypeScript Admin Portal served behind Nginx at `https://admin.sso.local`.

**Tech Stack:** Java 21, Spring Boot 3.4.3, Spring Security (Multi-Issuer JWT + OAuth2 Resource Server + BFF Session/CSRF), Spring Data JPA, Flyway, PostgreSQL 16, Spring AMQP (RabbitMQ), HashiCorp Vault KV v2, Keycloak Admin REST API, React 18, TypeScript, Tailwind CSS, Vite, Vitest, JUnit 5, Testcontainers.

**Spec:** [docs/superpowers/specs/2026-12-22-enterprise-sso-design.md](../specs/2026-12-22-enterprise-sso-design.md) (and Proposal v2.3 Figures 02–10, 19–20, and Acceptance Matrix pp. 67–68).

## Global Constraints

- `management-api` is the ONLY service permitted to hold Vault credentials or call Keycloak Admin REST API; `sso-worker` must have ZERO Vault or Keycloak Admin dependencies/credentials.
- NEVER read/write Keycloak's internal PostgreSQL database; NEVER proxy user passwords or use Password Grant for user login; NEVER store client secrets in plaintext in Management DB or logs.
- `tenant_id` scope for Admin APIs MUST be derived strictly from verified JWT `iss` + `admin_bindings` in Management DB — NEVER trust `tenant_id` from request payload/headers.
- Maker-Checker SoD: `approver_sub != requester_sub`, enforced by 3-role matrix (`GLOBAL_ADMIN`, `SECURITY_APPROVER`, `TENANT_ADMIN`), requiring step-up MFA (`now - auth_time <= 900s`, returning `403 STEP_UP_REQUIRED` when stale).
- `sso.governance.auto-approve-enabled=true` MUST cause `management-api` to refuse startup if Spring profile `prod` is active.
- HRM is the mandatory Source of Truth for employee accounts (`identity_source=HRM`): direct profile edits via Admin Portal are rejected; monotonic `sourceVersion` prevents out-of-order overwrites; `(iss, sub)` is immutable across edits; unlocking/creating a user NEVER auto-grants app permissions.
- Every newly provisioned Keycloak OIDC client starts `disabled` (`REGISTERED`), enforces `PKCE S256`, uses exact `redirectUris`, attaches a dedicated per-app `aud` mapper, and strips `roles` (`realm_access`/`resource_access`).
- Anti-SSRF IP Probe Worker MUST resolve DNS first, validate every resolved IP against approved CIDRs, block loopback (`127.0.0.0/8`, `::1`), link-local/cloud metadata (`169.254.0.0/16`, `fe80::/10`), multicast, disable arbitrary HTTP redirects, verify TLS SNI/certificate hostname, and bound timeouts/retries.
- Audit logs MUST record `correlation_id` and `operation_id` and redact passwords, tokens, and secrets.

## Review Focus

1. **Cross-tenant privilege escalation & `tenant_id` spoofing (H02, H03, H08):** A `TENANT_ADMIN` for `cty-b` sending `tenantId=cty-a` in path/body MUST get `403` before any Keycloak Admin API call occurs, and audit the denied attempt. Pinned by Task 2 & Task 4 tests.
2. **Last-admin & Legal Hold deletion guards (H08, H09):** Attempting to delete the last active `TENANT_ADMIN` of a tenant or a user/tenant under `legal_hold=true` MUST be rejected without locking or deleting them in Keycloak. Pinned by Task 3 & Task 4 tests.
3. **SSRF via DNS rebinding / metadata IP / open HTTP redirect (H04, H06):** A malicious FQDN resolving to `169.254.169.254` or `127.0.0.1`, or an approved endpoint returning `302 Location: http://169.254.169.254/...`, MUST be blocked by `AntiSsrfIpProbeService`. Pinned by Task 6 unit tests.
4. **Out-of-order / duplicate HRM events & partial Keycloak timeout (H07, H08, H20):** An older `sourceVersion` arriving after `USER_DISABLED` MUST NOT re-enable the user; a Keycloak `5xx`/timeout during provisioning MUST transition the operation to `PENDING_RECONCILE` (never blindly creating duplicates on retry). Pinned by Task 3 & Task 4 tests.
5. **Secret leakage in logs / Management DB / `sso-worker` boundary (H02, H04):** `applications`, `approval_requests`, and `audit_logs` MUST NEVER contain plaintext client secrets; `sso-worker/pom.xml` and Docker env MUST contain zero Vault/Keycloak Admin config. Pinned by Task 1, Task 5, and Task 6 tests.

---

## File Structure (Phase 2)

```text
services/management-api/
├── pom.xml
├── Dockerfile
└── src/
    ├── main/
    │   ├── java/vn/company/sso/management/
    │   │   ├── ManagementApiApplication.java
    │   │   ├── config/ (SecurityConfig, GovernanceStartupGuard, VaultConfig, KeycloakAdminConfig, DynamicClientConfig)
    │   │   ├── secret/ (SecretStore, VaultSecretStore, SecretRedactor)
    │   │   ├── security/ (AdminPrincipal, AdminPrincipalResolver, StepUpMfaGuard, HrmHmacFilter)
    │   │   ├── audit/ (AuditLogEntity, AuditLogRepository, AuditService)
    │   │   ├── governance/ (ApprovalRequestEntity, OperationEntity, ApprovalService, ApprovalController, ActionType)
    │   │   ├── keycloak/ (KeycloakAdminGateway, KeycloakReconciliationScheduler)
    │   │   ├── tenant/ (TenantEntity, TenantProvisioner, LogicalRealmProvisioner, PhysicalInstanceProvisioner, TenantService, TenantController)
    │   │   ├── identity/ (IdentityRecordEntity, HrmSyncService, HrmSyncController, UserAdminService, UserAdminController)
    │   │   ├── app/ (ApplicationEntity, AppIpConfigEntity, AppRegistryService, AppController)
    │   │   └── outbox/ (OutboxEventEntity, EventDeliveryEntity, OutboxService, OutboxController)
    │   └── resources/
    │       ├── application.yml
    │       └── db/migration/V1__init_management_schema.sql
    └── test/java/vn/company/sso/management/ (unit + integration tests per module)

services/sso-worker/
├── pom.xml
├── Dockerfile
└── src/
    ├── main/
    │   ├── java/vn/company/sso/worker/
    │   │   ├── SsoWorkerApplication.java
    │   │   ├── config/ (RabbitTopologyConfig, WorkerProperties)
    │   │   ├── probe/ (AntiSsrfIpProbeService, CidrMatcher, IpProbeScheduler)
    │   │   ├── outbox/ (OutboxRelayScheduler, DeliveryAckConsumer)
    │   │   └── persistence/ (WorkerAppIpConfigRepository, WorkerOutboxRepository, WorkerDeliveryRepository)
    │   └── resources/application.yml
    └── test/java/vn/company/sso/worker/ (AntiSsrfIpProbeServiceTest, OutboxRelayTest, WorkerIsolationTest)

frontend/admin-portal/
├── package.json, tsconfig.json, vite.config.ts, Dockerfile
└── src/
    ├── api/ (client.ts, types.ts)
    ├── pages/ (DashboardPage, TenantsPage, AppsPage, UsersPage, ApprovalsPage, AuditDlqPage, HrmSimulatorPage)
    └── __tests__/ (AdminPortal.test.tsx)

infra/docker/
├── docker-compose.yml (updated with management-api, sso-worker, admin-portal)
├── nginx/nginx.conf (updated with admin.sso.local upstream)
└── tests/verify-phase2.ps1 (end-to-end Phase 2 verification suite)
```

---

### Task 1: `management-api` Foundation, Flyway Schema & Vault `SecretStore`

**Files:**
- Modify: `services/management-api/pom.xml`
- Create: `services/management-api/src/main/java/vn/company/sso/management/ManagementApiApplication.java`
- Create: `services/management-api/src/main/resources/application.yml`
- Create: `services/management-api/src/main/resources/db/migration/V1__init_management_schema.sql`
- Create: `services/management-api/src/main/java/vn/company/sso/management/config/GovernanceStartupGuard.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/secret/SecretStore.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/secret/VaultSecretStore.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/secret/SecretRedactor.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/audit/AuditLogEntity.java`, `AuditLogRepository.java`, `AuditService.java`
- Test: `services/management-api/src/test/java/vn/company/sso/management/FoundationTest.java`

**Interfaces:**
- Produces:
  - `SecretStore`: `void putSecret(String path, Map<String, String> data)`, `Optional<Map<String, String>> getSecret(String path)`, `void deleteSecret(String path)`
  - `SecretRedactor`: `String redactJson(String rawJson)` (replaces values of keys matching `password|secret|token|authorization|privateKey` with `"[REDACTED]"`)
  - `AuditService`: `void record(AuditRecordCmd cmd)` (auto-redacts `detailsJson`, stores `correlationId`, `operationId`, actor, tenant, outcome)
  - Flyway schema `V1__init_management_schema.sql` with all 10 tables (`tenants`, `admin_bindings`, `applications`, `app_ip_configs`, `identity_records`, `approval_requests`, `operations`, `outbox_events`, `event_deliveries`, `audit_logs`) and optimistic lock `version` columns.

- [ ] **Step 1: Configure `services/management-api/pom.xml` and write failing `FoundationTest.java`**

Assert:
1. `GovernanceStartupGuard` throws `IllegalStateException` when `autoApproveEnabled=true` and active profile contains `prod`, and succeeds in `dev`.
2. `SecretRedactor.redactJson(...)` masks `client_secret`, `password`, `access_token`, and nested secret keys while keeping non-secret metadata intact.
3. Flyway migration `V1__init_management_schema.sql` executes cleanly and creates all 10 tables (tested against PostgreSQL or H2 PostgreSQL-compatibility mode).

- [ ] **Step 2: Run test to verify RED**

Run: `.\mvnw.cmd -pl services/management-api test -Dtest=FoundationTest`
Expected: FAIL (classes not implemented).

- [ ] **Step 3: Implement `ManagementApiApplication`, `V1__init_management_schema.sql`, `GovernanceStartupGuard`, `VaultSecretStore`, `SecretRedactor`, and `AuditService`**

`VaultSecretStore` talks to Vault KV v2 (`/v1/secret/data/{path}`) using Spring `RestClient` with Vault AppRole or token auth (reads `sso.vault.uri`, `sso.vault.token` or `sso.vault.role-id` + `sso.vault.secret-id`). Seed initial `platform` admin bindings (`global-admin-1`, `global-admin-2`, `sec-approver-1`) via Flyway or dev seeder.

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\mvnw.cmd -pl services/management-api test -Dtest=FoundationTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add services/management-api
git commit -m "feat(management-api): add Flyway schema, Vault SecretStore, redacting AuditService and prod startup guard"
```

---

### Task 2: Admin Auth, Tenant Scope Isolation, Step-Up MFA & Maker-Checker Governance (Hình 02, 03)

**Files:**
- Create: `services/management-api/src/main/java/vn/company/sso/management/security/AdminRole.java` (`GLOBAL_ADMIN`, `SECURITY_APPROVER`, `TENANT_ADMIN`)
- Create: `services/management-api/src/main/java/vn/company/sso/management/security/AdminBindingEntity.java`, `AdminBindingRepository.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/security/AdminPrincipal.java`, `AdminPrincipalResolver.java`, `StepUpMfaGuard.java`, `HrmHmacVerifier.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/config/SecurityConfig.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/governance/ActionType.java`, `ApprovalStatus.java`, `ApprovalRequestEntity.java`, `ApprovalRequestRepository.java`, `OperationEntity.java`, `OperationRepository.java`, `ApprovalService.java`, `ApprovalController.java`
- Test: `services/management-api/src/test/java/vn/company/sso/management/governance/GovernanceSecurityTest.java`

**Interfaces:**
- Consumes: `AuditService`, `SecretStore`
- Produces:
  - `AdminPrincipal(String issuer, String subject, String email, AdminRole role, UUID tenantId, Instant authTime)`
  - `AdminPrincipalResolver.resolve(Jwt jwt)` (maps `(iss, sub)` -> `admin_bindings`, rejects unbound users with `403`, enforces `principal.assertCanAccessTenant(targetTenantId)`)
  - `StepUpMfaGuard.requireFreshMfa(AdminPrincipal principal)` (throws `StepUpRequiredException` -> HTTP `403 {"error":"STEP_UP_REQUIRED","maxAge":900}` if `now - authTime > 900s`)
  - `ApprovalService`: `submitRequest(...)`, `approve(UUID id, AdminPrincipal approver, long expectedVersion, String reason)`, `reject(...)` enforcing the 3-role Maker-Checker matrix & `approver.subject() != requesterSub` & `409 Conflict` on stale `version`.

- [ ] **Step 1: Write failing `GovernanceSecurityTest.java`**

Assert:
1. `TENANT_ADMIN` bound to `cty-b` calling `assertCanAccessTenant(ctyAId)` throws `403` and writes an audit record.
2. `StepUpMfaGuard` allows `authTime = now - 5m` and rejects `authTime = now - 20m` with `STEP_UP_REQUIRED`.
3. `ApprovalService.approve(...)` rejects same actor (`approverSub == requesterSub`) with `403` (SoD violation).
4. `ApprovalService.approve(...)` rejects `TENANT_ADMIN` trying to approve `APP_REGISTER` (requires `SECURITY_APPROVER` or `GLOBAL_ADMIN`).
5. `ApprovalService.approve(...)` rejects stale `expectedVersion` with `409 Conflict`.
6. When `autoApproveEnabled=true` (dev profile), `submitRequest` transitions directly to `APPROVED` and records audit.

- [ ] **Step 2: Run test to verify RED**

Run: `.\mvnw.cmd -pl services/management-api test -Dtest=GovernanceSecurityTest`
Expected: FAIL.

- [ ] **Step 3: Implement SecurityConfig (multi-issuer JWT decoder + BFF cookie/CSRF + HRM chain), `AdminPrincipalResolver`, `StepUpMfaGuard`, `HrmHmacVerifier`, `ApprovalService`, and `ApprovalController`**

Configure `/api/v1/hrm/**` to validate JWT (`iss=platform`, `aud=management-api`, `scope=hrm:sync`) + `X-HRM-Signature` (HMAC-SHA256 from Vault `secret/sso/hrm/hmac`) + `Idempotency-Key`. Configure `/api/v1/admin/**` to authenticate via multi-issuer JWT (trusted issuer allowlist from `tenants` + `platform`) or BFF session cookie + CSRF token.

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\mvnw.cmd -pl services/management-api test -Dtest=GovernanceSecurityTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add services/management-api
git commit -m "feat(management-api): add multi-issuer admin auth, tenant isolation, step-up MFA and Maker-Checker SoD"
```

---

### Task 3: Multi-Tenant Lifecycle, `LogicalRealmProvisioner` & Keycloak Reconciliation (Hình 03, 09)

**Files:**
- Create: `services/management-api/src/main/java/vn/company/sso/management/keycloak/KeycloakAdminGateway.java`, `KeycloakAdminHttpGateway.java`, `KeycloakOperationException.java`, `KeycloakReconciliationScheduler.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/outbox/OutboxEventEntity.java`, `OutboxEventRepository.java`, `EventDeliveryEntity.java`, `EventDeliveryRepository.java`, `OutboxService.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/tenant/IsolationMode.java`, `TenantStatus.java`, `TenantEntity.java`, `TenantRepository.java`, `TenantProvisioner.java`, `LogicalRealmProvisioner.java`, `PhysicalInstanceProvisioner.java`, `TenantService.java`, `TenantController.java`
- Test: `services/management-api/src/test/java/vn/company/sso/management/tenant/TenantLifecycleTest.java`

**Interfaces:**
- Consumes: `SecretStore`, `AuditService`, `ApprovalService`, `StepUpMfaGuard`
- Produces:
  - `KeycloakAdminGateway`: `realmExists`, `createRealmFromTemplate`, `detachDefaultRolesScope`, `setRealmEnabled`, `deleteRealm`, `createUser`, `updateUser`, `setUserEnabled`, `revokeUserSessions`, `sendExecuteActionsEmail`, `createClient`, `setClientEnabled`, `deleteClient`, `clientExists`
  - `OutboxService`: `enqueueEvent(UUID tenantId, String issuer, String subject, String eventType, long eventVersion, Map<String, Object> payload)` (transactional with business DB write + creates `event_deliveries` for active tenant apps)
  - REST endpoints: `GET/POST /api/v1/admin/tenants`, `PATCH /api/v1/admin/tenants/{id}`, `POST /api/v1/admin/tenants/{id}/decommission`

- [ ] **Step 1: Write failing `TenantLifecycleTest.java`**

Assert:
1. Creating duplicate tenant `slug` returns `409 Conflict` without calling `KeycloakAdminGateway`.
2. Approved `TENANT_CREATE` calls `LogicalRealmProvisioner` -> creates realm, detaches `roles` scope, stores `admin-portal` secret in `SecretStore`, transitions `PROVISIONING -> ACTIVE`.
3. Transient `5xx`/timeout from `KeycloakAdminGateway` marks `OperationEntity` as `PENDING_RECONCILE` and leaves tenant in `PROVISIONING` (never prematurely `ACTIVE`); `KeycloakReconciliationScheduler` checks `realmExists` before retrying (no duplicate creation).
4. Updating tenant `displayName` preserves immutable `slug` and `issuerUrl`; stale `version` returns `409`.
5. Decommissioning tenant with `legalHold=true` returns `409` without disabling realm.
6. Approved `TENANT_DELETE` transitions `ACTIVE -> DECOMMISSIONING`, disables realm login, enqueues `TENANT_DISABLED` outbox event, and keeps tenant in `DECOMMISSIONING` until all required `event_deliveries` are `ACKED`, then deletes realm and writes `tombstone_at`.

- [ ] **Step 2: Run test to verify RED**

Run: `.\mvnw.cmd -pl services/management-api test -Dtest=TenantLifecycleTest`
Expected: FAIL.

- [ ] **Step 3: Implement `KeycloakAdminHttpGateway`, `KeycloakReconciliationScheduler`, `OutboxService`, `LogicalRealmProvisioner`, `PhysicalInstanceProvisioner`, `TenantService`, and `TenantController`**

`KeycloakAdminHttpGateway` authenticates to Keycloak Admin REST API using credentials loaded from `SecretStore` (`secret/sso/keycloak/admin`), classifies HTTP `4xx` as permanent (`FAILED`) vs `timeout/429/5xx` as retryable (`PENDING_RECONCILE`).

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\mvnw.cmd -pl services/management-api test -Dtest=TenantLifecycleTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add services/management-api
git commit -m "feat(management-api): implement multi-tenant logical realm lifecycle, outbox and Keycloak reconciler"
```

---

### Task 4: HRM Authoritative Inbound Sync API & User Lifecycle (Hình 07, 08, 20)

**Files:**
- Create: `services/management-api/src/main/java/vn/company/sso/management/identity/IdentitySource.java` (`HRM`, `LOCAL`, `AD_LDAP`)
- Create: `services/management-api/src/main/java/vn/company/sso/management/identity/IdentityStatus.java` (`ACTIVE`, `DISABLED`, `DELETING`, `DELETED`)
- Create: `services/management-api/src/main/java/vn/company/sso/management/identity/IdentityRecordEntity.java`, `IdentityRecordRepository.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/identity/HrmIdentityEventRequest.java`, `HrmSyncService.java`, `HrmSyncController.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/identity/UserAdminService.java`, `UserAdminController.java`
- Test: `services/management-api/src/test/java/vn/company/sso/management/identity/IdentityLifecycleTest.java`

**Interfaces:**
- Consumes: `KeycloakAdminGateway`, `OutboxService`, `ApprovalService`, `AuditService`, `TenantRepository`, `AdminBindingRepository`
- Produces:
  - `POST /api/v1/hrm/identity-events` (authoritative HRM inbound sync)
  - `GET /api/v1/admin/users`, `POST /api/v1/admin/users/local`, `PATCH /api/v1/admin/users/{id}`, `POST /api/v1/admin/users/{id}/revoke-sessions`, `POST /api/v1/admin/users/{id}/reset-mfa`, `POST /api/v1/admin/users/{id}/delete-request`
  - `POST /api/v1/admin/dev/hrm-simulate` (registered ONLY under `@Profile("dev")`)

- [ ] **Step 1: Write failing `IdentityLifecycleTest.java`**

Assert:
1. HRM `USER_CREATED` creates Keycloak user in tenant realm, triggers `sendExecuteActionsEmail` (`UPDATE_PASSWORD`, `CONFIGURE_TOTP`), saves `IdentityRecordEntity` with `identitySource=HRM`, and enqueues `USER_CREATED` outbox event (zero app roles assigned).
2. HRM `USER_UPDATED` with `sourceVersion <= currentVersion` returns idempotent `IGNORED_STALE` without overwriting DB or calling Keycloak.
3. HRM `USER_UPDATED` changing email preserves immutable `(issuer, subject)`.
4. HRM `USER_DISABLED` disables Keycloak user, calls `revokeUserSessions`, enqueues `USER_DISABLED` outbox event; subsequent `USER_ENABLED` re-enables identity without granting any app roles.
5. Admin Portal `PATCH /api/v1/admin/users/{id}` attempting to edit profile fields of an `HRM` user is rejected with `403` (`HRM_SOURCE_READ_ONLY`).
6. Admin Portal `delete-request` rejects deleting the last active `TENANT_ADMIN` of a tenant (`409 LAST_ADMIN`) and rejects users under `legalHold=true` (`409 LEGAL_HOLD`).
7. Approved `USER_DELETE` soft-locks Keycloak user, revokes sessions, sets `DELETING`, enqueues `USER_DISABLED`, and waits for app ACKs before final purge/anonymize.

- [ ] **Step 2: Run test to verify RED**

Run: `.\mvnw.cmd -pl services/management-api test -Dtest=IdentityLifecycleTest`
Expected: FAIL.

- [ ] **Step 3: Implement `HrmSyncService`, `HrmSyncController`, `UserAdminService`, and `UserAdminController`**

Enforce strict tenant scope (`principal.assertCanAccessTenant`) on every admin endpoint.

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\mvnw.cmd -pl services/management-api test -Dtest=IdentityLifecycleTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add services/management-api
git commit -m "feat(management-api): implement HRM authoritative inbound sync and user lifecycle with SoD/legal-hold guards"
```

---

### Task 5: App Registry, Client Lifecycle, One-Time Secret Handoff & IP/CIDR Cutover (Hình 04, 05, 06, 10)

**Files:**
- Create: `services/management-api/src/main/java/vn/company/sso/management/app/AppStatus.java`, `IpConfigStatus.java`, `ApplicationEntity.java`, `ApplicationRepository.java`, `AppIpConfigEntity.java`, `AppIpConfigRepository.java`, `AppRegistryService.java`, `AppController.java`
- Test: `services/management-api/src/test/java/vn/company/sso/management/app/AppRegistryTest.java`

**Interfaces:**
- Consumes: `KeycloakAdminGateway`, `SecretStore`, `ApprovalService`, `OutboxService`, `AuditService`, `StepUpMfaGuard`
- Produces:
  - REST endpoints:
    - `GET /api/v1/admin/apps`, `POST /api/v1/admin/apps` (submits `APP_REGISTER` approval)
    - `POST /api/v1/admin/apps/{id}/promote-pilot`, `POST /api/v1/admin/apps/{id}/activate`
    - `POST /api/v1/admin/apps/{id}/secret-handoff` (one-time audited secret reveal from Vault, requires step-up MFA)
    - `POST /api/v1/admin/apps/{id}/ip-changes` (submits `APP_IP_CHANGE` -> creates `STAGED` `AppIpConfigEntity`)
    - `POST /api/v1/admin/apps/{id}/ip-changes/{configId}/cutover`, `.../rollback`
    - `POST /api/v1/admin/apps/{id}/offboard` (submits `APP_OFFBOARD`, per-tenant detach vs full app disable)
  - Database contract consumed by `sso-worker` (Task 6): `app_ip_configs` rows with `probe_status = 'PENDING'` and `applications.status = 'PENDING_NETWORK'` or `app_ip_configs.status = 'STAGED'`.

- [ ] **Step 1: Write failing `AppRegistryTest.java`**

Assert:
1. Registering app validates CIDR syntax, rejects invalid IP/HTTP redirect URI (`400`) and duplicate `clientId` (`409`).
2. Approved `APP_REGISTER` with `probeExemptNa=true` immediately creates confidential Keycloak client in **`enabled=false` (`REGISTERED`)** state with `PKCE S256` + dedicated `aud` mapper + zero `roles` scope, stores secret ONLY in `SecretStore` (not in `ApplicationEntity`).
3. Approved `APP_REGISTER` with `probeExemptNa=false` sets status `PENDING_NETWORK` and marks `app_ip_configs.probe_status='PENDING'` for `sso-worker`; once worker sets `probe_status='PASSED'`, `finalizeRegistration` creates the `disabled` client.
4. `secret-handoff` requires fresh step-up MFA, returns secret once, marks `secret_handed_off=true`, and rejects a second call with `409`.
5. `APP_IP_CHANGE` creates `STAGED` version without modifying current `ACTIVE` IP or `clientId`; `cutover` promotes `STAGED -> ACTIVE` and retires old version; `rollback` marks `STAGED -> ROLLED_BACK` leaving old `ACTIVE` intact.
6. Approved `APP_OFFBOARD` disables only target tenant client (not other tenants), enqueues `APP_DETACHED`/`APP_DISABLED`, and waits for ACK before deleting client + revoking Vault secret.

- [ ] **Step 2: Run test to verify RED**

Run: `.\mvnw.cmd -pl services/management-api test -Dtest=AppRegistryTest`
Expected: FAIL.

- [ ] **Step 3: Implement `ApplicationEntity`, `AppIpConfigEntity`, `AppRegistryService`, and `AppController`**

Wire `ApprovalService` execution callbacks so approving `TENANT_CREATE`, `TENANT_DELETE`, `APP_REGISTER`, `APP_IP_CHANGE`, `APP_OFFBOARD`, and `USER_DELETE` executes the corresponding service handler atomically with audit trail.

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\mvnw.cmd -pl services/management-api test`
Expected: ALL `management-api` tests PASS.

- [ ] **Step 5: Commit**

```powershell
git add services/management-api
git commit -m "feat(management-api): implement App Registry, disabled client provisioning, one-time secret handoff and IP cutover/rollback"
```

---

### Task 6: `sso-worker` — Anti-SSRF IP/CIDR Probe Worker, Outbox Relay & ACK/DLQ Monitor (Hình 04, 06, 19, 20)

**Files:**
- Modify: `services/sso-worker/pom.xml`
- Create: `services/sso-worker/src/main/java/vn/company/sso/worker/SsoWorkerApplication.java`
- Create: `services/sso-worker/src/main/resources/application.yml`
- Create: `services/sso-worker/src/main/java/vn/company/sso/worker/config/RabbitTopologyConfig.java`, `WorkerProperties.java`
- Create: `services/sso-worker/src/main/java/vn/company/sso/worker/probe/CidrMatcher.java`, `DnsResolver.java`, `AntiSsrfIpProbeService.java`, `IpProbeScheduler.java`
- Create: `services/sso-worker/src/main/java/vn/company/sso/worker/outbox/OutboxRelayScheduler.java`, `DeliveryAckConsumer.java`
- Create: `services/sso-worker/src/main/java/vn/company/sso/worker/persistence/WorkerJdbcRepository.java`
- Test: `services/sso-worker/src/test/java/vn/company/sso/worker/AntiSsrfIpProbeServiceTest.java`
- Test: `services/sso-worker/src/test/java/vn/company/sso/worker/OutboxRelayAndIsolationTest.java`

**Interfaces:**
- Consumes: `management` DB tables `app_ip_configs`, `applications`, `outbox_events`, `event_deliveries`
- Produces:
  - RabbitMQ topology: topic exchange `sso.lifecycle.exchange`, DLX `sso.lifecycle.dlx`, ACK reply queue `sso.ack.queue`, routing key `<tenantSlug>.<eventType>`.
  - `AntiSsrfIpProbeService.probe(ProbeTarget target) -> ProbeResult`

- [ ] **Step 1: Configure `services/sso-worker/pom.xml` (ZERO Vault / Keycloak dependencies) and write failing tests**

`AntiSsrfIpProbeServiceTest` asserts:
1. Blocks loopback (`127.0.0.1`, `::1`), link-local/cloud metadata (`169.254.169.254`, `fe80::1`), and multicast (`224.0.0.1`) even if FQDN DNS resolves to them.
2. Blocks resolved IP that is outside the approved `serviceCidrs` list.
3. Blocks HTTP `302` redirect to `http://169.254.169.254/latest/meta-data/` (redirects disabled).
4. Supports IPv4 and IPv6 CIDR matching (`CidrMatcher`) and rejects over-broad CIDRs (e.g. `/0`, `/8`).

`OutboxRelayAndIsolationTest` asserts:
1. `OutboxRelayScheduler` publishes `PENDING` outbox event to `sso.lifecycle.exchange` with routing key `<tenantSlug>.<eventType>` and updates status to `PUBLISHED`; on broker error increments `attempts` with backoff and marks `FAILED` after max attempts.
2. `DeliveryAckConsumer` updates `event_deliveries` to `ACKED` on valid ACK message and ignores duplicate ACKs idempotently.
3. Arch/classpath guard test verifies `services/sso-worker/pom.xml` has NO `vault` and NO `keycloak-admin-client` dependency!

- [ ] **Step 2: Run tests to verify RED**

Run: `.\mvnw.cmd -pl services/sso-worker test`
Expected: FAIL.

- [ ] **Step 3: Implement `CidrMatcher`, `AntiSsrfIpProbeService`, `IpProbeScheduler`, `RabbitTopologyConfig`, `OutboxRelayScheduler`, `DeliveryAckConsumer`, and `WorkerJdbcRepository`**

Use `SELECT ... FOR UPDATE SKIP LOCKED` in `WorkerJdbcRepository` so multiple `sso-worker` replicas never double-publish or double-probe.

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\mvnw.cmd -pl services/sso-worker test`
Expected: ALL `sso-worker` tests PASS.

- [ ] **Step 5: Commit**

```powershell
git add services/sso-worker
git commit -m "feat(sso-worker): implement isolated anti-SSRF IP probe worker and RabbitMQ outbox relay/ACK consumer"
```

---

### Task 7: Custom Admin Portal (`frontend/admin-portal` React + TypeScript + Vite)

**Files:**
- Create: `frontend/admin-portal/package.json`, `tsconfig.json`, `vite.config.ts`, `index.html`, `src/index.css`, `src/main.tsx`, `src/App.tsx`
- Create: `frontend/admin-portal/src/api/client.ts`, `src/api/types.ts`
- Create: `frontend/admin-portal/src/pages/DashboardPage.tsx`, `TenantsPage.tsx`, `AppsPage.tsx`, `UsersPage.tsx`, `ApprovalsPage.tsx`, `AuditDlqPage.tsx`, `HrmSimulatorPage.tsx`
- Test: `frontend/admin-portal/src/__tests__/AdminPortal.test.tsx`

**Interfaces:**
- Consumes: `management-api` REST endpoints (`/api/v1/admin/**`)
- Produces: Production static bundle served at `https://admin.sso.local` (proxying `/api/**` to `management-api`).

- [ ] **Step 1: Scaffold `frontend/admin-portal` (React 18 + TS + Tailwind + Vite + Vitest) and write failing `AdminPortal.test.tsx`**

Assert:
1. `UsersPage` marks `HRM` users with a read-only badge and disables direct profile edit controls, while allowing edit/create for `LOCAL` exception accounts.
2. `ApprovalsPage` disables the "Duyệt" (Approve) button when `request.requesterSub === currentUser.subject` (SoD UI guard matching backend SoD).
3. API client intercepts `403 {"error":"STEP_UP_REQUIRED","maxAge":900}` and triggers step-up re-authentication callback/banner.
4. `AppsPage` renders IP/CIDR `STAGED` cutover & rollback actions and one-time secret handoff button.

- [ ] **Step 2: Run test to verify RED**

Run: `npm --prefix frontend/admin-portal install; npm --prefix frontend/admin-portal test`
Expected: FAIL.

- [ ] **Step 3: Implement `api/client.ts` and all 7 Admin Portal pages (`Dashboard`, `Tenants`, `Apps & IP/CIDR`, `Users`, `Approvals`, `Audit & DLQ`, `Dev HRM Simulator`)**

Keep UI clean, enterprise-grade, bilingual VI/EN, and never store access tokens in `localStorage` (use BFF `credentials: "include"` + CSRF header).

- [ ] **Step 4: Run Vitest and production Vite build**

Run: `npm --prefix frontend/admin-portal test; npm --prefix frontend/admin-portal run build`
Expected: All tests PASS and `dist/` builds with zero TypeScript errors.

- [ ] **Step 5: Commit**

```powershell
git add frontend/admin-portal
git commit -m "feat(admin-portal): build React/TypeScript custom Admin Portal with Maker-Checker, IP/CIDR and HRM Simulator"
```

---

### Task 8: Docker Compose Wiring, Nginx `admin.sso.local` & Phase 2 End-to-End Verification

**Files:**
- Create: `services/management-api/Dockerfile`, `services/sso-worker/Dockerfile`, `frontend/admin-portal/Dockerfile`
- Modify: `infra/docker/docker-compose.yml` (add `management-api`, `sso-worker`, `admin-portal`; keep `sso-worker` with ZERO Vault/Keycloak env vars)
- Modify: `infra/docker/nginx/nginx.conf` (route `https://admin.sso.local/api/` -> `management-api:8081`, `/` -> `admin-portal:80`)
- Create: `infra/docker/tests/verify-phase2.ps1`

**Interfaces:**
- Produces: Full Phase 1 + Phase 2 live Docker stack verified end-to-end by `verify-phase2.ps1`.

- [ ] **Step 1: Add Dockerfiles and update `docker-compose.yml` + `nginx.conf`**

Ensure `sso-worker` container receives ONLY `SPRING_DATASOURCE_*` (`mgmt_user` -> `management` DB) and `SPRING_RABBITMQ_*` — ZERO Vault tokens, ZERO Keycloak Admin credentials!

- [ ] **Step 2: Write `infra/docker/tests/verify-phase2.ps1` covering Phase 2 acceptance flows**

Automated live verification against the running Docker stack:
1. Health check `management-api`, `sso-worker`, `admin-portal` (via `https://admin.sso.local`).
2. `sso-worker` container env audit: assert ZERO Vault/Keycloak secret env vars present.
3. HRM Inbound Sync API (`POST /api/v1/hrm/identity-events` using real `hrm-sync-client` token + HMAC): creates employee `NV-B001` in `cty-b` Keycloak realm, ignores stale `sourceVersion`, preserves `(iss, sub)` on email update, locks & revokes on `USER_DISABLED` and publishes RabbitMQ message on `sso.lifecycle.exchange`.
4. Maker-Checker SoD & Tenant Creation: `global-admin-1` submits `TENANT_CREATE` (`cty-c`), self-approval returns `403`, `global-admin-2` approves -> real `cty-c` realm created in Keycloak with mandatory MFA + no `roles` default scope + secret stored in Vault.
5. App Registry & IP/CIDR: register `demo-erp-uat` (`probeExemptNa=true`) -> client created `disabled` in Keycloak + secret in Vault + one-time secret handoff succeeds once and fails on second call; `STAGED` IP change + rollback preserves `clientId`.
6. Phase 1 regression check: `.\infra\docker\tests\verify-phase1.ps1` still passes 100%.

- [ ] **Step 3: Build images, bring up stack, and run full verification (`mvnw test`, both frontend tests, `verify-phase1.ps1`, `verify-phase2.ps1`)**

Run:
```powershell
.\mvnw.cmd test
npm --prefix frontend/keycloak-theme test
npm --prefix frontend/admin-portal test
docker compose -f infra/docker/docker-compose.yml up -d --build --wait
.\infra\docker\tests\verify-phase1.ps1
.\infra\docker\tests\verify-phase2.ps1
```
Expected: ALL unit tests, builds, Phase 1 checks, and Phase 2 live checks PASS (exit code 0).

- [ ] **Step 4: Commit**

```powershell
git add services/management-api/Dockerfile services/sso-worker/Dockerfile frontend/admin-portal/Dockerfile infra/docker/docker-compose.yml infra/docker/nginx/nginx.conf infra/docker/tests/verify-phase2.ps1
git commit -m "feat(phase2): wire management-api, sso-worker and admin-portal into Docker Compose with E2E verification"
```
