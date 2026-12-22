# Phase 1: Infrastructure & SSO Core Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Stand up the local Enterprise SSO Core infrastructure (Docker Compose with PostgreSQL, Keycloak 26+, HashiCorp Vault, RabbitMQ, Redis, Mailpit, Nginx HTTPS), build and mount the branded Keycloakify Login Theme JAR (VI/EN + mandatory MFA + neutral forgot password), and bootstrap the `platform` realm and reusable tenant realm template matching Proposal v2.3.

**Architecture:** Monorepo layout at `d:\Projects\SSO` managed by Maven Wrapper (`mvnw` / `mvnw.cmd`) for Java 21 / Spring Boot 3.4+ and npm/Vite for React + TypeScript frontends. Keycloak runs behind Nginx TLS termination (`https://login.sso.local`) with isolated PostgreSQL databases (`keycloak`, `management`, `demo_erp`, `demo_crm`), Vault KV v2 secret storage, and a custom Keycloakify theme JAR mounted at `/opt/keycloak/providers/`. Realm configuration is applied exclusively via Keycloak Admin REST API (never direct Keycloak DB writes).

**Tech Stack:** Java 21, Maven Wrapper, Docker Compose, Keycloak 26, PostgreSQL 16, HashiCorp Vault, RabbitMQ 3.13, Redis 7, Mailpit, Nginx, Keycloakify (React + TypeScript + Tailwind CSS + Vitest).

**Spec:** [docs/superpowers/specs/2026-12-22-enterprise-sso-design.md](../specs/2026-12-22-enterprise-sso-design.md) (and Proposal v2.3 Figures 01, 02, 03, 11, 12, 22, and p. 66 baseline).

## Global Constraints

- Java 21 (`openjdk 21+`) and Maven Wrapper (`mvnw` / `mvnw.cmd`) required (no global `mvn` installed on host).
- Access Token TTL: `300` seconds (5 minutes), algorithm `RS256`, per-app `aud`, zero business roles (`realm_access`/`resource_access` stripped from Access Token).
- Session Timeouts: App Idle `1800s` (30m), Client Idle `2700s` (45m) / Max `43200s` (12h), SSO Idle `3600s` (60m) / Max `86400s` (24h).
- Refresh Token Rotation enabled (`revokeRefreshToken: true`, `refreshTokenMaxReuse: 0`).
- Mandatory MFA (TOTP and/or WebAuthn Passkey) for ALL users (both Admins and regular employees) from first login.
- Never use Password Grant; never proxy user passwords through Management API; never read/write Keycloak internal DB directly.
- Secrets stored in HashiCorp Vault KV v2 (`secret/sso/...`); never commit real secrets or generated private keys to Git.
- Forgot password must return neutral messages without leaking whether an account exists, and display AD read-only helpdesk guidance when applicable (Hình 12).
- Rate-limiting at Nginx ingress must separate `login`, `refresh`, and `admin` traffic quotas (Hình 22 Bước 01).

## Review Focus

1. **Keycloakify JAR form submission & theme loading (Hình 02 Bước 02–03):** If the theme JAR fails to load or drops Keycloak's `url.loginAction` / hidden fields, all logins break. Pinned by Task 4 component tests and Task 5 live Keycloak theme render check.
2. **Account enumeration on Login & Forgot Password (Hình 11 Bước 03, Hình 12 Bước 01):** Submitting an existing vs. non-existing email must return the exact same neutral UI message and enforce brute-force lockout. Pinned by Task 4 unit tests and Task 5 verification script.
3. **Realm template missing mandatory MFA or leaking business roles in JWT (Hình 03, trang 66):** A misconfigured realm template could allow password-only login or include `realm_access.roles` in Access Tokens. Pinned by Task 5 verification assertions on realm config and token payload.
4. **Nginx reverse-proxy header mismatch (`X-Forwarded-*`):** Missing or wrong forwarded headers cause Keycloak to emit `http://` issuer/redirect URLs or fail `Secure` cookies. Pinned by Task 2 OIDC discovery `issuer` assertion (`https://login.sso.local/...`).
5. **Vault secret isolation & `.gitignore` hygiene:** Generated TLS keys or Vault tokens committed to Git, or `sso-worker` being granted Vault read access, violate security boundaries. Pinned by Task 1 `.gitignore` check and Task 3 Vault policy verification.

---

## File Structure (Phase 1)

```text
d:\Projects\SSO/
├── .gitignore
├── pom.xml                                              # Parent Maven POM (Java 21, Spring Boot 3.4.3)
├── mvnw, mvnw.cmd, .mvn/wrapper/                        # Maven Wrapper
├── services/management-api/pom.xml                      # Module placeholder
├── services/sso-worker/pom.xml                          # Module placeholder
├── libs/sso-java-sdk/pom.xml                            # Module placeholder
├── apps/demo-erp/pom.xml                                # Module placeholder
├── apps/demo-crm/pom.xml                                # Module placeholder
├── infra/docker/
│   ├── docker-compose.yml                               # Core 7-service stack
│   ├── .env.example                                     # Non-secret dev env template
│   ├── certs/generate-certs.ps1                         # Self-signed SAN TLS cert generator
│   ├── postgres/init-databases.sql                      # 4 isolated DBs + dedicated users
│   ├── nginx/nginx.conf                                 # TLS termination + separated rate-limit zones
│   ├── vault/init-vault.sh                              # KV v2 setup + scoped policies + dev secrets
│   ├── keycloak/
│   │   ├── templates/platform-realm.json                # Global Admin + HRM Sync realm
│   │   ├── templates/tenant-realm-template.json         # Reusable company realm template
│   │   └── bootstrap-realms.ps1                         # Idempotent Admin REST API bootstrap
│   └── tests/verify-phase1.ps1                          # End-to-end Phase 1 verification suite
└── frontend/keycloak-theme/
    ├── package.json, tsconfig.json, vite.config.ts
    ├── src/login/
    │   ├── KcPage.tsx                                   # Keycloakify router
    │   ├── i18n.ts                                      # VI / EN translations
    │   ├── Template.tsx                                 # Branded enterprise layout + lang switcher
    │   └── pages/
    │       ├── Login.tsx
    │       ├── LoginOtp.tsx
    │       ├── LoginConfigTotp.tsx
    │       ├── WebauthnAuthenticate.tsx
    │       ├── WebauthnRegister.tsx
    │       ├── LoginResetPassword.tsx
    │       ├── LoginUpdatePassword.tsx
    │       └── Error.tsx
    └── src/login/__tests__/LoginPages.test.tsx          # Vitest + RTL tests
```

---

### Task 1: Monorepo Initialization, Maven Wrapper & Parent POM

**Files:**
- Create: `.gitignore`
- Create: `pom.xml`
- Create: `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`
- Create: `services/management-api/pom.xml`, `services/sso-worker/pom.xml`, `libs/sso-java-sdk/pom.xml`, `apps/demo-erp/pom.xml`, `apps/demo-crm/pom.xml`

**Interfaces:**
- Produces: Working Maven multi-module reactor (`./mvnw.cmd validate` exits 0) with Spring Boot `3.4.3`, Java `21`, Spring Cloud Vault, Spring AMQP, Flyway, and Testcontainers BOMs managed in parent `pom.xml`.

- [ ] **Step 1: Initialize Git repository and create `.gitignore`**

Initialize git in `d:\Projects\SSO` and create `.gitignore` ignoring `target/`, `node_modules/`, `dist/`, `dist_keycloak/`, `.env`, `infra/docker/certs/*.key`, `infra/docker/certs/*.crt`, `infra/docker/certs/*.pem`, `infra/docker/vault/.vault-init.json`, and IDE files (`.idea/`, `.vscode/`, `*.iml`).

- [ ] **Step 2: Create Parent `pom.xml` and 5 module placeholder POMs**

Configure `groupId=vn.company.sso`, `artifactId=enterprise-sso-parent`, `version=0.1.0-SNAPSHOT`, `packaging=pom`, parent `org.springframework.boot:spring-boot-starter-parent:3.4.3`, `<java.version>21</java.version>`, Spring Cloud BOM `2024.0.0` (for `spring-cloud-starter-vault-config`), and `<modules>` listing all 5 modules (`libs/sso-java-sdk`, `services/management-api`, `services/sso-worker`, `apps/demo-erp`, `apps/demo-crm`).

- [ ] **Step 3: Install Maven Wrapper (`mvnw` / `mvnw.cmd`)**

Add `.mvn/wrapper/maven-wrapper.properties` pinned to Apache Maven `3.9.9` and the standard Apache Maven Wrapper scripts (`mvnw`, `mvnw.cmd`).

- [ ] **Step 4: Verify Maven reactor and `.gitignore` hygiene**

Run:
```powershell
.\mvnw.cmd validate
git check-ignore -v infra/docker/certs/sso.key infra/docker/vault/.vault-init.json .env
```
Expected: `BUILD SUCCESS` for all 6 projects (parent + 5 modules), and all 3 sensitive paths matched by `.gitignore`.

- [ ] **Step 5: Commit**

```powershell
git add .gitignore pom.xml mvnw mvnw.cmd .mvn services libs apps docs/superpowers/specs/2026-12-22-enterprise-sso-design.md docs/superpowers/plans/2026-12-22-phase-1-infra-sso-core.md
git commit -m "chore: initialize monorepo, maven wrapper, design spec and phase 1 plan"
```

---

### Task 2: Local Dev TLS, Nginx Reverse Proxy & Core Docker Compose Stack

**Files:**
- Create: `infra/docker/.env.example`
- Create: `infra/docker/certs/generate-certs.ps1`
- Create: `infra/docker/postgres/init-databases.sql`
- Create: `infra/docker/nginx/nginx.conf`
- Create: `infra/docker/docker-compose.yml`

**Interfaces:**
- Produces:
  - HTTPS ingress at `https://login.sso.local` (Keycloak), `https://admin.sso.local` (Admin Portal/Management API), `https://erp.sso.local` (Demo ERP), `https://crm.sso.local` (Demo CRM) — also reachable via `https://localhost` with `Host:` header for automated tests without requiring `/etc/hosts` edits.
  - 4 isolated PostgreSQL databases with separate roles: `keycloak` (`kc_user`), `management` (`mgmt_user`), `demo_erp` (`erp_user`), `demo_crm` (`crm_user`) — `mgmt_user` has zero privileges on `keycloak` DB.
  - RabbitMQ (`5672` / `15672`), Redis (`6379`), Vault (`8200`), Mailpit (`1025` / `8025`).

- [ ] **Step 1: Create `infra/docker/certs/generate-certs.ps1` and generate local TLS certs**

Script uses Docker (`alpine/openssl` or local `openssl`) to generate `infra/docker/certs/sso.crt` and `infra/docker/certs/sso.key` with SANs: `DNS:login.sso.local,DNS:admin.sso.local,DNS:erp.sso.local,DNS:crm.sso.local,DNS:localhost,IP:127.0.0.1`.

- [ ] **Step 2: Create `infra/docker/postgres/init-databases.sql`**

Create 4 separate PostgreSQL roles and databases (`keycloak`/`kc_user`, `management`/`mgmt_user`, `demo_erp`/`erp_user`, `demo_crm`/`crm_user`), revoking `PUBLIC` connect privileges on each DB so no service can access another service's database.

- [ ] **Step 3: Create `infra/docker/nginx/nginx.conf`**

Configure:
- TLS termination using `/etc/nginx/certs/sso.crt` and `sso.key`.
- Three distinct `limit_req_zone` zones (Hình 22 Bước 01): `login_zone` (e.g., `20r/s`), `refresh_zone` (e.g., `50r/s`), `admin_zone` (e.g., `10r/s`) returning `429` with `Retry-After` header on overflow.
- `server_name login.sso.local` forwarding `Host`, `X-Real-IP`, `X-Forwarded-For`, `X-Forwarded-Proto https`, `X-Forwarded-Host $host`, `X-Forwarded-Port 443` to `keycloak:8080`, applying `login_zone` to `/realms/*/protocol/openid-connect/auth`, `refresh_zone` to `/realms/*/protocol/openid-connect/token`, and `admin_zone` to `/admin/`.
- Placeholder upstream routes for `admin.sso.local`, `erp.sso.local`, `crm.sso.local` returning `503` cleanly until Phase 2–3 services attach.

- [ ] **Step 4: Create `infra/docker/docker-compose.yml` and `infra/docker/.env.example`**

Define 2 Docker networks: `sso-edge` (Nginx, Keycloak, future BFFs) and `sso-internal` (PostgreSQL, Vault, RabbitMQ, Redis, Mailpit, Keycloak) — preparing the network boundary for `sso-worker` in Phase 2.
Configure Keycloak `quay.io/keycloak/keycloak:26.0` with:
- `KC_DB=postgres`, `KC_DB_URL=jdbc:postgresql://postgres:5432/keycloak`, `KC_DB_USERNAME=kc_user`
- `KC_HOSTNAME=https://login.sso.local`, `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`, `KC_PROXY_HEADERS=xforwarded`, `KC_HTTP_ENABLED=true`
- `KC_HEALTH_ENABLED=true`, `KC_METRICS_ENABLED=true`
- Mount `./keycloak/providers:/opt/keycloak/providers` for the Keycloakify theme JAR.
- Healthchecks on all 7 services (`postgres`, `keycloak`, `vault`, `rabbitmq`, `redis`, `mailpit`, `nginx`).

- [ ] **Step 5: Bring up the stack and verify all healthchecks + HTTPS issuer**

Run:
```powershell
.\infra\docker\certs\generate-certs.ps1
docker compose -f infra/docker/docker-compose.yml up -d
docker compose -f infra/docker/docker-compose.yml ps
curl.exe -sk -H "Host: login.sso.local" https://localhost/realms/master/.well-known/openid-configuration | ConvertFrom-Json | Select-Object issuer
```
Expected: All 7 containers `healthy`/`running`, and `issuer` equals `https://login.sso.local/realms/master` (confirming `X-Forwarded-Proto: https` works). Also verify `mgmt_user` cannot connect to `keycloak` DB:
```powershell
docker exec sso-postgres psql -U mgmt_user -d keycloak -c "SELECT 1"
```
Expected: FAIL with `permission denied for database keycloak`.

- [ ] **Step 6: Commit**

```powershell
git add infra/docker/.env.example infra/docker/certs/generate-certs.ps1 infra/docker/postgres/init-databases.sql infra/docker/nginx/nginx.conf infra/docker/docker-compose.yml
git commit -m "feat(infra): add docker compose core stack, isolated postgres dbs and nginx tls ingress"
```

---

### Task 3: HashiCorp Vault KV v2 Bootstrap & Scoped Policies

**Files:**
- Create: `infra/docker/vault/init-vault.sh`
- Create: `infra/docker/vault/policies/management-api-policy.hcl`

**Interfaces:**
- Produces:
  - Vault KV v2 mount at `secret/` with dev secrets seeded at:
    - `secret/sso/keycloak/admin` (`client_id`, `client_secret`, `username`, `password`)
    - `secret/sso/hrm/hmac` (`signing_key`)
    - `secret/sso/platform/admin-portal` (`client_id`, `client_secret`)
  - Scoped Vault policy `management-api-policy` granting `read, create, update, delete, list` ONLY on `secret/data/sso/*` and `secret/metadata/sso/*`.
  - AppRole `management-api` (no role/policy created for `sso-worker`).

- [ ] **Step 1: Create `infra/docker/vault/policies/management-api-policy.hcl`**

Grant least-privilege CRUD on `secret/data/sso/*` and `secret/metadata/sso/*` only.

- [ ] **Step 2: Create `infra/docker/vault/init-vault.sh`**

Idempotent script running against the local Vault container (`VAULT_ADDR=http://127.0.0.1:8200`) to:
1. Ensure KV v2 is enabled at `secret/`.
2. Write `management-api-policy`.
3. Enable AppRole auth and configure role `management-api` bound to `management-api-policy`.
4. Seed `secret/sso/keycloak/admin`, `secret/sso/hrm/hmac`, and `secret/sso/platform/admin-portal` (preserving existing values if already populated).

- [ ] **Step 3: Execute bootstrap and verify policy isolation**

Run:
```powershell
docker exec -i sso-vault sh < infra/docker/vault/init-vault.sh
docker exec sso-vault vault kv get -format=json secret/sso/keycloak/admin
```
Expected: JSON output contains `client_id` and `username`; an AppRole login token for `management-api` succeeds on `secret/sso/keycloak/admin` and returns `403 permission denied` on `secret/other/forbidden`.

- [ ] **Step 4: Commit**

```powershell
git add infra/docker/vault/init-vault.sh infra/docker/vault/policies/management-api-policy.hcl
git commit -m "feat(vault): add KV v2 bootstrap script and least-privilege management-api policy"
```

---

### Task 4: Keycloakify Custom Login Theme JAR (React + TypeScript)

**Files:**
- Create: `frontend/keycloak-theme/package.json`, `tsconfig.json`, `vite.config.ts`, `tailwind.config.js`, `index.html`
- Create: `frontend/keycloak-theme/src/login/i18n.ts`
- Create: `frontend/keycloak-theme/src/login/Template.tsx`
- Create: `frontend/keycloak-theme/src/login/KcPage.tsx`
- Create: `frontend/keycloak-theme/src/login/pages/Login.tsx`
- Create: `frontend/keycloak-theme/src/login/pages/LoginOtp.tsx`
- Create: `frontend/keycloak-theme/src/login/pages/LoginConfigTotp.tsx`
- Create: `frontend/keycloak-theme/src/login/pages/WebauthnAuthenticate.tsx`
- Create: `frontend/keycloak-theme/src/login/pages/WebauthnRegister.tsx`
- Create: `frontend/keycloak-theme/src/login/pages/LoginResetPassword.tsx`
- Create: `frontend/keycloak-theme/src/login/pages/LoginUpdatePassword.tsx`
- Create: `frontend/keycloak-theme/src/login/pages/Error.tsx`
- Test: `frontend/keycloak-theme/src/login/__tests__/LoginPages.test.tsx`

**Interfaces:**
- Produces: Deployable JAR `infra/docker/keycloak/providers/enterprise-sso-theme.jar` registering Keycloak login theme named `enterprise-sso` supporting `vi` (default) and `en`.

- [ ] **Step 1: Scaffold `frontend/keycloak-theme` with Keycloakify, React, TypeScript, Tailwind CSS, and Vitest**

Configure `vite.config.ts` with `keycloakify({ themeName: "enterprise-sso", accountThemeImplementation: "none" })` and test script `vitest run`.

- [ ] **Step 2: Write failing component tests in `src/login/__tests__/LoginPages.test.tsx`**

Write Vitest + React Testing Library tests asserting:
1. `Login.tsx` submits form directly to `kcContext.url.loginAction` (never to an external/Management API URL), renders VI/EN language switcher, and displays generic auth error without revealing account existence.
2. `LoginResetPassword.tsx` renders the neutral Vietnamese/English helper text (*"Nếu tài khoản hợp lệ, hướng dẫn đặt lại mật khẩu sẽ được gửi qua email đã xác minh"*) and the AD read-only helpdesk notice (Hình 12 Bước 01–02).
3. `LoginConfigTotp.tsx` and `LoginOtp.tsx` render QR code / secret key / OTP input bound to `kcContext.url.loginAction`.
4. `Error.tsx` renders friendly error message and hides raw technical details.

- [ ] **Step 3: Run tests to verify they fail**

Run: `npm --prefix frontend/keycloak-theme test`
Expected: FAIL because page components do not exist yet.

- [ ] **Step 4: Implement `Template.tsx`, `i18n.ts`, `KcPage.tsx`, and all 8 login/MFA/reset/error pages**

Implement clean, accessible enterprise-branded components using Keycloakify's `kcContext` and `i18n` hooks. Keep all form `action`, `method="post"`, and hidden inputs strictly compliant with Keycloak's server-side flow.

- [ ] **Step 5: Run Vitest suite and build Keycloakify JAR**

Run:
```powershell
npm --prefix frontend/keycloak-theme test
npm --prefix frontend/keycloak-theme run build-keycloak-theme
Copy-Item frontend/keycloak-theme/dist_keycloak/keycloak-theme-for-kc-all-other-versions.jar infra/docker/keycloak/providers/enterprise-sso-theme.jar -Force
docker compose -f infra/docker/docker-compose.yml restart keycloak
```
Expected: All Vitest tests PASS, JAR builds cleanly and is copied to `infra/docker/keycloak/providers/enterprise-sso-theme.jar`, and Keycloak restarts healthy with zero provider errors in logs.

- [ ] **Step 6: Commit**

```powershell
git add frontend/keycloak-theme
git commit -m "feat(theme): build Keycloakify enterprise-sso login theme with mandatory MFA and VI/EN i18n"
```

---

### Task 5: Keycloak `platform` Realm & Tenant Realm Template Bootstrap + Phase 1 Verification

**Files:**
- Create: `infra/docker/keycloak/templates/platform-realm.json`
- Create: `infra/docker/keycloak/templates/tenant-realm-template.json`
- Create: `infra/docker/keycloak/bootstrap-realms.ps1`
- Test: `infra/docker/tests/verify-phase1.ps1`

**Interfaces:**
- Produces:
  - Active `platform` realm (`https://login.sso.local/realms/platform`) with:
    - `admin-portal` confidential OIDC client (PKCE `S256`, secret synced with Vault `secret/sso/platform/admin-portal`).
    - `hrm-sync-client` confidential Client Credentials client with scope `hrm:sync`.
    - Seeded dev Global Admin (`global-admin-1`, `global-admin-2` for Maker-Checker SoD testing) and Security Approver (`sec-approver-1`).
  - Reusable `tenant-realm-template.json` + seeded dev tenant realm `cty-b` (`https://login.sso.local/realms/cty-b`) with:
    - Exact PDF p.66 baseline timeouts (`accessTokenLifespan: 300`, `ssoSessionIdleTimeout: 3600`, `ssoSessionMaxLifespan: 86400`, `clientSessionIdleTimeout: 2700`, `clientSessionMaxLifespan: 43200`, `revokeRefreshToken: true`, `refreshTokenMaxReuse: 0`).
    - Brute-force protection enabled (`bruteForceProtected: true`, `failureFactor: 5`).
    - Mandatory MFA browser authentication flow requiring TOTP or WebAuthn for ALL users + `CONFIGURE_TOTP` enabled as default required action.
    - `loginTheme: "enterprise-sso"`, `internationalizationEnabled: true`, `defaultLocale: "vi"`, `supportedLocales: ["vi", "en"]`.
    - SMTP pointed to `mailpit:1025`.
    - Default client scope `roles` detached/configured so Access Tokens do NOT include `realm_access` or `resource_access` business roles.

- [ ] **Step 1: Create `platform-realm.json` and `tenant-realm-template.json`**

Author both JSON templates with exact baseline numbers from Global Constraints, custom browser flow enforcing MFA (Password -> Conditional/Required OTP or WebAuthn), and protocol mapper configuration stripping business roles from Access Tokens.

- [ ] **Step 2: Create `infra/docker/keycloak/bootstrap-realms.ps1`**

Idempotent PowerShell script (avoids missing `curl`/`jq` inside minimal Keycloak UBI container) that authenticates to Keycloak Admin REST API (`https://localhost/realms/master/protocol/openid-connect/token` with `Host: login.sso.local`), creates/updates `platform` and `cty-b` realms via REST API (never touching Keycloak DB), and syncs generated client secrets into Vault via `docker exec sso-vault`.

- [ ] **Step 3: Write `infra/docker/tests/verify-phase1.ps1` (Phase 1 Acceptance Script)**

Automated PowerShell verification script checking all 5 Review Focus items:
1. OIDC discovery for `platform` and `cty-b` returns `https://login.sso.local/realms/{realm}` issuer.
2. Keycloak Admin API read-back confirms exact p.66 baseline values (`accessTokenLifespan == 300`, `ssoSessionIdleTimeout == 3600`, `ssoSessionMaxLifespan == 86400`, `clientSessionIdleTimeout == 2700`, `clientSessionMaxLifespan == 43200`, `revokeRefreshToken == true`, `bruteForceProtected == true`, `loginTheme == "enterprise-sso"`).
3. Login page HTML at `https://login.sso.local/realms/cty-b/protocol/openid-connect/auth?...` loads the `enterprise-sso` Keycloakify bundle (no fallback to default Keycloak theme).
4. Client Credentials token from `hrm-sync-client` decodes cleanly with `alg == "RS256"`, `iss == "https://login.sso.local/realms/platform"`, and contains NO `realm_access` / `resource_access` business roles.
5. `mgmt_user` cannot connect to `keycloak` DB and Vault `management-api` policy enforces least privilege.

- [ ] **Step 4: Run bootstrap and Phase 1 verification suite**

Run:
```powershell
.\infra\docker\keycloak\bootstrap-realms.ps1
.\infra\docker\tests\verify-phase1.ps1
```
Expected: All assertions in `verify-phase1.ps1` report `PASS` (exit code 0).

- [ ] **Step 5: Commit**

```powershell
git add infra/docker/keycloak infra/docker/tests/verify-phase1.ps1
git commit -m "feat(keycloak): add platform and tenant realm templates, REST bootstrap and phase 1 verification"
```

---

## Next Plans (After Phase 1 Completes)

- **Phase 2 Plan:** `management-api` (Flyway schema, Vault `SecretStore`, Logical Realm CRUD, Maker-Checker SoD + Step-up MFA `max_age=900`, HRM Inbound Sync API, App Registry, Outbox, Audit) + `sso-worker` (Anti-SSRF IP/CIDR Probe Worker, Outbox Relay → RabbitMQ, ACK/DLQ monitor) + `admin-portal` (React/TS + Dev HRM Simulator).
- **Phase 3 Plan:** `libs/sso-java-sdk` (OIDC BFF + PKCE S256, single-flight/jitter refresh, offline JWT/JWKS cache with negative cache & stale window, local RBAC/ABAC grant engine, Back-Channel Logout + RabbitMQ consumer) + `apps/demo-erp` + `apps/demo-crm` + full Acceptance Matrix verification (pp. 67–68).
- **Phase 4 Plan:** K8s/Helm 3-node Keycloak HA manifests, PostgreSQL/RabbitMQ HA references, k6 load/failover test suite, and operational runbooks.
