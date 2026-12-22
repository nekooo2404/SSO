# Phase 3: `sso-java-sdk`, `demo-crm` & Real `QSystem` Integration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the reusable `libs/sso-java-sdk` and second pilot app `apps/demo-crm` in `d:\Projects\SSO`, upgrade `D:\Projects\QSystem` (`apps/api` + `@qsystem/sso-client`) to strictly comply with Proposal v2.3 (immutable `(iss, sub)` mapping, RFC 8962 Back-Channel Logout with `jti` replay protection, RabbitMQ lifecycle consumer + ACK, and offline RS256 JWKS verification), and verify the complete Acceptance Matrix (Figures 11–21, pp. 67–68) live across Enterprise SSO + QSystem + Demo CRM.

**Architecture:** Dual-app pilot architecture validating heterogeneous technology integration (Java/Spring Boot `demo-crm` + Node/NestJS/Next.js `QSystem`) behind the same Enterprise SSO (`https://login.sso.local`, `https://admin.sso.local`, `https://qsystem.sso.local`, `https://crm.sso.local`). Each app owns its own confidential OIDC client (`aud` isolated), local user/grant database, offline JWKS cache, Back-Channel Logout receiver, and RabbitMQ consumer bound to `sso.lifecycle.exchange` returning ACKs to `sso.ack.queue`. `QSystem` edits are made on a dedicated feature branch `feat/enterprise-sso-keycloak-integration` in `D:\Projects\QSystem`; `SSO` edits are made on `feat/phase-3-qsystem-and-sdk` in `d:\Projects\SSO`.

**Tech Stack:** Java 21, Spring Boot 3.4.3, Nimbus JOSE + JWT, Spring AMQP, Redis, PostgreSQL 16 (in `d:\Projects\SSO`); TypeScript, NestJS 12, Prisma 5, `panva/jose`, `amqplib`, Redis, Next.js 15, Vitest (in `D:\Projects\QSystem`); Docker Compose, Nginx TLS.

**Spec:** [docs/superpowers/specs/2026-12-22-enterprise-sso-design.md](../specs/2026-12-22-enterprise-sso-design.md) (and Proposal v2.3 Figures 11–21, Acceptance Matrix pp. 67–68).

## Global Constraints

- NEVER call SSO introspection, UserInfo, or Keycloak Admin API on normal application API requests (offline JWT verification via cached JWKS only).
- NEVER use `email` as an immutable identity key — always map local users by `(iss, sub)` and verified tenant.
- NEVER auto-grant application roles/permissions on user creation, JIT login, HRM sync, or user unlock (`403` + grant request flow if missing/expired).
- Client & `aud` isolation strictly enforced: a valid JWT minted for `QSystem` MUST return `401` at `demo-crm`, and vice versa; ID Tokens MUST return `401` on API endpoints (`alg=none` rejected).
- Refreshing an Access Token MUST NOT extend an expired business grant (`valid_until`), and extending/revoking a grant MUST take effect immediately without minting a new JWT.
- Permission cache TTL MUST NOT exceed grant `valid_until` and MUST invalidate immediately on commit/event; if the permission store is unavailable and cache is stale/missing, fail closed with `503`.
- Back-Channel Logout MUST accept `application/x-www-form-urlencoded` `logout_token`, verify RS256 signature + `iss` + `aud` + `events` + absence of `nonce` + `sub`/`sid`, enforce `jti` replay protection, revoke sessions, and NOT delete business roles/permissions.
- RabbitMQ lifecycle consumers MUST enforce idempotency (`eventId`) and monotonic `eventVersion` per `(iss, sub)`, ignore stale/duplicate events safely with ACK, and publish `DeliveryAckMessage` (`{ eventId, applicationId }`) to `sso.ack.queue` only after local DB commit.
- `QSystem` local infra runs on non-conflicting host ports (`POSTGRES_PORT=55432`, `REDIS_PORT=56379`, `S3_PORT=59000`, `S3_CONSOLE_PORT=59001`, API `4000`, Web `3000`) alongside the running Enterprise SSO Docker stack.

## Review Focus

1. **Cross-app `aud` & token substitution isolation (H16):** A valid RS256 Access Token for `QSystem` sent to `demo-crm` (or vice versa), or an ID Token sent as Bearer, MUST return `401`. Pinned by Task 1, Task 3, and Task 5 tests.
2. **JWKS negative cache, cooldown & outage fail-closed (H21):** Flood of unknown `kid` tokens MUST NOT trigger unbounded JWKS fetches (single-flight + cooldown + negative cache -> `401`); JWKS outage with uncached `kid` or expired stale window MUST return `503` (never skip signature verification). Pinned by Task 1 tests.
3. **Grant TTL independence & fail-closed permission store (H17):** Expired business grant with valid/refreshed JWT MUST return `403`; unavailable permission DB/cache MUST return `503`; cache TTL capped at `min(defaultTtl, valid_until - now)`. Pinned by Task 2 & Task 3 tests.
4. **QSystem `(iss, sub)` immutability & RFC 8962 Back-Channel Logout without `email` (H08, H13, H19):** Changing user email via HRM `USER_UPDATED` MUST keep QSystem linked to the same local user; Keycloak form-urlencoded `logout_token` containing only `(iss, sub, sid, jti)` MUST revoke QSystem sessions and reject replayed `jti`. Pinned by Task 4 tests.
5. **Offline app convergence & `GLOBAL_LOGOUT_PENDING` (H19, H20):** When `demo-crm` is simulated offline, HRM `USER_DISABLED` leaves `demo-crm`'s delivery `PENDING` while `QSystem` is `ACKED`; once `demo-crm` resumes, it processes the queued event, locks the local user, and ACKs `sso.ack.queue` so delivery converges to `ACKED`. Pinned by Task 3 & Task 5 E2E tests.

---

## File Structure (Phase 3)

```text
# Inside d:\Projects\SSO (branch: feat/phase-3-qsystem-and-sdk)
libs/sso-java-sdk/
├── pom.xml
└── src/
    ├── main/java/vn/company/sso/sdk/
    │   ├── config/ (SsoSdkProperties, SsoSdkAutoConfiguration)
    │   ├── jwt/ (JwksCacheService, OfflineJwtValidator, VerifiedPrincipal, JwtValidationException)
    │   ├── bff/ (SsoSessionRecord, SingleFlightRefreshCoordinator, RealActivityTracker, OidcBffService)
    │   ├── authz/ (LocalUserRecord, LocalGrantRecord, LocalGrantStore, LocalAuthorizationService, GrantDecision)
    │   └── lifecycle/ (BackchannelLogoutVerifier, ReplayGuard, LifecycleEventEnvelope, LifecycleEventProcessor, DeliveryAckPublisher)
    └── test/java/vn/company/sso/sdk/ (OfflineJwtValidatorTest, SingleFlightRefreshTest, LocalAuthorizationTest, BackchannelAndLifecycleTest)

apps/demo-crm/
├── pom.xml, Dockerfile
└── src/
    ├── main/java/vn/company/sso/crm/
    │   ├── DemoCrmApplication.java
    │   ├── config/ (CrmSecurityConfig, CrmRabbitConfig, CrmAuthFilter)
    │   ├── domain/ (CrmLocalUserEntity, CrmGrantEntity, CrmGrantRequestEntity, CrmCustomerEntity, CrmProcessedEventEntity, repositories)
    │   ├── service/ (CrmGrantStoreAdapter, CrmCustomerService, CrmLifecycleListener, CrmOfflineSimulator)
    │   └── web/ (CrmCustomerController, CrmGrantController, CrmBackchannelLogoutController, CrmBffController, CrmDevSimulationController)
    ├── main/resources/ (application.yml, db/migration/V1__init_demo_crm.sql)
    └── test/java/vn/company/sso/crm/ (DemoCrmIntegrationTest)

infra/docker/
├── docker-compose.yml (add demo-crm; keep qsystem reachable via host.docker.internal / nginx)
├── nginx/nginx.conf (route crm.sso.local -> sso-demo-crm:8083; qsystem.sso.local -> QSystem API/Web)
└── tests/verify-phase3.ps1 (full 2-app QSystem + Demo CRM Acceptance Matrix E2E script)

# Inside D:\Projects\QSystem (branch: feat/enterprise-sso-keycloak-integration)
qsystem-packages/
├── packages/sso-client/src/ (client.ts, jwt-verify.ts — verify offline access token + kid/negative cache/cooldown + form-urlencoded logout helper)
└── apps/api/
    ├── prisma/schema.prisma & migrations/ (add SsoIdentityLink + SsoProcessedEvent models)
    └── src/iam/
        ├── iam.controller.ts (update callback to link (iss,sub) + no default role on JIT when ungranted; update backchannel-logout to accept form-urlencoded + sub/sid + jti replay guard)
        ├── iam.service.ts (completeSsoLoginBySubject, revokeSessionsByIdentity, applyLifecycleEvent)
        ├── sso-lifecycle.consumer.ts (RabbitMQ consumer on sso.app.qsystem.events -> ACK sso.ack.queue)
        └── __tests__/enterprise-sso.spec.ts (Vitest integration tests for (iss,sub), BCL jti replay, RabbitMQ lifecycle & offline JWT)
```

---

### Task 1: `libs/sso-java-sdk` — Offline JWT/JWKS Cache & Single-Flight Refresh BFF (H11, H13, H16, H18, H21)

**Files:**
- Modify: `libs/sso-java-sdk/pom.xml`
- Create: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/config/SsoSdkProperties.java`
- Create: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/jwt/JwksProvider.java`, `JwksCacheService.java`, `OfflineJwtValidator.java`, `VerifiedPrincipal.java`, `JwtValidationException.java`
- Create: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/bff/SsoSessionRecord.java`, `TokenRefresher.java`, `SingleFlightRefreshCoordinator.java`, `RealActivityTracker.java`
- Test: `libs/sso-java-sdk/src/test/java/vn/company/sso/sdk/OfflineJwtValidatorTest.java`
- Test: `libs/sso-java-sdk/src/test/java/vn/company/sso/sdk/SingleFlightRefreshTest.java`

**Interfaces:**
- Produces:
  - `OfflineJwtValidator.validateAccessToken(String bearerToken) -> VerifiedPrincipal(String issuer, String subject, String sessionId, List<String> audiences, Instant issuedAt, Instant expiresAt, String jti)`
    - Rejects missing/malformed token, `alg=none`, non-RS256/ES256, ID Token (`typ=ID` or `nonce` claim present without API `aud`), untrusted `iss`, wrong `aud`, expired `exp`, future `nbf` -> `JwtValidationException(401)`.
    - On unknown `kid`: triggers single-flight refresh with cooldown (e.g. 30s) + negative cache (60s) -> returns `401` if endpoint succeeds without `kid`; returns `503` if JWKS endpoint fails and no valid cached key exists within `staleWindow`.
    - Supports key rotation (old key remains usable during overlap until retired; new `kid` fetched once via single-flight).
  - `SingleFlightRefreshCoordinator.refreshIfNeeded(SsoSessionRecord session, Instant now) -> RefreshOutcome`:
    - Enforces App Idle (`30m`) using `RealActivityTracker` (`recordUserActivity` ignores background polling).
    - Uses per-session `CompletableFuture` single-flight so N concurrent requests/tabs trigger ONLY ONE `/token` refresh call with jitter in the 30–60s pre-expiry window.
    - Handles permanent `invalid_grant` (invalidates session, no blind retry) vs transient `429`/`5xx`/timeout (keeps valid old token if unexpired, else `503`, with backoff + circuit breaker).

- [ ] **Step 1: Configure `libs/sso-java-sdk/pom.xml` (Nimbus JOSE + JWT, Jackson, Spring Context/Web/AMQP optional, JUnit 5) and write failing tests `OfflineJwtValidatorTest` + `SingleFlightRefreshTest`**

Assert:
1. Valid RS256 Access Token with trusted `iss` + expected `aud` passes offline (zero extra JWKS calls after initial cache warm).
2. Wrong `aud` (ERP/QSystem token sent to CRM), untrusted `iss`, `alg=none`, forged signature, expired token, and ID Token substitution ALL throw `JwtValidationException(401)`.
3. Key rotation (`K1 -> K2`): encountering `K2` performs single-flight JWKS refresh and validates cleanly; flooding 20 concurrent requests with unknown `kid=K99` triggers at most 1 JWKS fetch (negative cache + cooldown) and returns `401`.
4. JWKS outage: cached `K1` works within `staleWindow` (still rejecting expired tokens!), while uncached `K2` or expired `staleWindow` fails closed with `503`.
5. `SingleFlightRefreshCoordinator`: 10 concurrent threads near expiry call `TokenRefresher` **exactly once**; idle session beyond 30m refuses background refresh and locks session; `invalid_grant` revokes local session without retry; transient `503` keeps unexpired access token usable and opens circuit breaker after threshold.

- [ ] **Step 2: Run `.\mvnw.cmd -pl libs/sso-java-sdk test` and verify RED failure**

- [ ] **Step 3: Implement all JWT/JWKS and BFF single-flight refresh classes cleanly**

- [ ] **Step 4: Run `.\mvnw.cmd -pl libs/sso-java-sdk test` and verify GREEN**

- [ ] **Step 5: Commit** (`feat(sso-java-sdk): implement offline JWT/JWKS cache with negative cache/stale window and single-flight refresh`)

---

### Task 2: `libs/sso-java-sdk` — Local RBAC/ABAC Grant Engine, Back-Channel Logout & RabbitMQ Lifecycle Processor (H15, H16, H17, H19, H20)

**Files:**
- Create: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/authz/LocalUserRecord.java`, `LocalGrantRecord.java`, `LocalGrantStore.java`, `GrantDecision.java`, `LocalAuthorizationService.java`
- Create: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/lifecycle/ReplayGuard.java`, `InMemoryReplayGuard.java`, `BackchannelLogoutVerifier.java`, `BackchannelLogoutClaims.java`, `LifecycleEventEnvelope.java`, `LifecycleEventHandler.java`, `LifecycleEventProcessor.java`, `DeliveryAckPayload.java`
- Test: `libs/sso-java-sdk/src/test/java/vn/company/sso/sdk/LocalAuthorizationTest.java`
- Test: `libs/sso-java-sdk/src/test/java/vn/company/sso/sdk/BackchannelAndLifecycleTest.java`

**Interfaces:**
- Consumes: `JwksCacheService`, `VerifiedPrincipal`
- Produces:
  - `LocalAuthorizationService.authorize(VerifiedPrincipal principal, String permission, Map<String, Object> resourceAttributes) -> GrantDecision`:
    - Maps `(issuer, subject)` via `LocalGrantStore`.
    - Fails closed with `503` if `LocalGrantStore` throws (store unavailable) and cache is absent/expired.
    - Returns `403` if local user missing, disabled/locked, tenant disabled, permission missing, grant expired (`now > validUntil`), grant revoked, or ABAC scope mismatch (e.g., branch/amount limit).
    - Caches decisions with TTL capped at `min(configuredTtl, validUntil - now)` and exposes `invalidateUser(issuer, subject)` / `invalidateTenant(tenantSlug)`.
  - `BackchannelLogoutVerifier.verify(String logoutToken) -> BackchannelLogoutClaims`:
    - Verifies RS256 signature via `JwksCacheService`, `iss`, `aud`, `events` containing `http://schemas.openid.net/event/backchannel-logout`, NO `nonce`, present `sub` or `sid`, and rejects replayed `jti` via `ReplayGuard`.
  - `LifecycleEventProcessor.process(LifecycleEventEnvelope event) -> ProcessOutcome`:
    - Deduplicates by `eventId` and enforces monotonic `eventVersion` per `(iss, sub)` (duplicate/stale -> `IGNORED_DUPLICATE_OR_STALE` with ACK).
    - Dispatches valid events (`USER_CREATED`, `USER_UPDATED`, `USER_DISABLED`, `USER_ENABLED`, `SESSION_REVOKED`, `TENANT_DISABLED`, `APP_DETACHED`) to `LifecycleEventHandler`, invalidates authorization cache, and signals caller to ACK RabbitMQ + publish `DeliveryAckPayload` to `sso.ack.queue`.

- [ ] **Step 1: Write failing tests `LocalAuthorizationTest` and `BackchannelAndLifecycleTest`**

Assert:
1. Valid JWT + active local user + valid grant + matching ABAC scope -> `ALLOW`; wrong branch or amount > limit -> `DENY (403)`; expired `validUntil` even with fresh JWT -> `DENY (403)`.
2. Grant extended or revoked + `invalidateUser` takes effect immediately on next request without changing JWT.
3. Cache TTL never outlives `validUntil` (grant expiring in 1s is denied after expiry even if default cache TTL is 60s).
4. `LocalGrantStore` throwing exception with no fresh cache -> fail closed `503`.
5. `BackchannelLogoutVerifier` accepts valid Keycloak logout token (`sub`, `sid`, `jti`, `events`), rejects missing `events`, rejects token containing `nonce`, rejects wrong `aud`, and rejects replayed `jti` on second call.
6. `LifecycleEventProcessor` processes `USER_DISABLED v12`, ignores duplicate `E12` and stale `USER_ENABLED v11` (never re-enabling user!), invalidates authz cache, and returns ACK outcome.

- [ ] **Step 2: Run `.\mvnw.cmd -pl libs/sso-java-sdk test` and verify RED**

- [ ] **Step 3: Implement authorization, back-channel logout, and lifecycle processor classes**

- [ ] **Step 4: Run `.\mvnw.cmd -pl libs/sso-java-sdk test` and verify ALL SDK tests PASS**

- [ ] **Step 5: Commit** (`feat(sso-java-sdk): add local RBAC/ABAC grant engine, RFC 8962 backchannel logout verifier and lifecycle processor`)

---

### Task 3: `apps/demo-crm` — Second Pilot Application with Offline Simulation & Grant Workflow (H14–H20)

**Files:**
- Modify: `apps/demo-crm/pom.xml` (depends on `vn.company.sso:sso-java-sdk`, Spring Boot Web/JPA/Flyway/AMQP/PostgreSQL/Actuator + H2 test)
- Create: `apps/demo-crm/Dockerfile`
- Create: `apps/demo-crm/src/main/resources/application.yml`, `db/migration/V1__init_demo_crm.sql`
- Create: `apps/demo-crm/src/main/java/vn/company/sso/crm/DemoCrmApplication.java`
- Create: `apps/demo-crm/src/main/java/vn/company/sso/crm/domain/` (`CrmLocalUserEntity`, `CrmGrantEntity`, `CrmGrantRequestEntity`, `CrmCustomerEntity`, `CrmProcessedEventEntity`, repositories)
- Create: `apps/demo-crm/src/main/java/vn/company/sso/crm/service/` (`CrmGrantStoreAdapter`, `CrmLifecycleListener`, `CrmOfflineSimulator`)
- Create: `apps/demo-crm/src/main/java/vn/company/sso/crm/web/` (`CrmAuthFilter`, `CrmCustomerController`, `CrmGrantController`, `CrmBackchannelLogoutController`, `CrmDevSimulationController`)
- Test: `apps/demo-crm/src/test/java/vn/company/sso/crm/DemoCrmIntegrationTest.java`

**Interfaces:**
- Consumes: `libs/sso-java-sdk`, RabbitMQ (`sso.app.crm.events` bound to `sso.lifecycle.exchange` with `cty-b.*`), PostgreSQL `demo_crm` DB (`crm_user`)
- Produces:
  - `GET /api/customers` & `POST /api/customers/{id}/approve` (protected by `OfflineJwtValidator` + `LocalAuthorizationService` with `customer.read` / `customer.approve`, branch + limit ABAC scope, returning `401`/`403`/`503`).
  - `POST /api/grants/request` (self-service grant request screen/API when authenticated user has no CRM grant — H15), `POST /api/grants/{id}/approve` & `POST /api/grants/{id}/extend` & `POST /api/grants/{id}/revoke` (local CRM admin grant management — H17, immediately invalidates cache without touching SSO).
  - `POST /api/sso/backchannel-logout` (`application/x-www-form-urlencoded`, verifies `logout_token` via `BackchannelLogoutVerifier`, revokes local session/sid denylist, keeps business grants intact — H19).
  - RabbitMQ listener on `sso.app.crm.events` (durable queue + DLX `sso.lifecycle.dlx`) publishing `DeliveryAckPayload` to `sso.ack.queue` after commit — H20.
  - `POST /api/dev/simulate-offline` (`@Profile("dev")`, toggles `RabbitListenerEndpointRegistry` container stop/start + returns `503` on backchannel-logout so E2E tests can prove `GLOBAL_LOGOUT_PENDING` and offline-to-online convergence!).

- [ ] **Step 1: Write failing `DemoCrmIntegrationTest.java`**

Assert:
1. Missing/invalid/wrong-`aud` JWT -> `401`; valid JWT with no local grant -> `403` (zero default permissions on JIT user!).
2. Granting `customer.read` + `customer.approve` (branch `B01`, limit `50_000_000`, `valid_until`) allows `B01` 20M approval (`200`), denies `B02` (`403`), denies 60M (`403`), and denies after `valid_until` expiry even with valid JWT (`403`).
3. Back-Channel Logout revokes session (`sid` denylisted -> subsequent call with same `sid` returns `401`) while preserving local grants (`CrmGrantEntity` still present), and rejects replayed `jti` (`400`).
4. RabbitMQ lifecycle `USER_DISABLED` locks `CrmLocalUserEntity` (`403` on API even while JWT unexpired) and emits ACK to `sso.ack.queue`; subsequent `USER_ENABLED` unlocks identity without granting any new roles.

- [ ] **Step 2: Run `.\mvnw.cmd -pl apps/demo-crm test` and verify RED**

- [ ] **Step 3: Implement `demo-crm` domain, Flyway schema, SDK integration, controllers, RabbitMQ listener, and dev offline simulator**

- [ ] **Step 4: Run `.\mvnw.cmd -pl apps/demo-crm test` and verify GREEN**

- [ ] **Step 5: Commit** (`feat(demo-crm): build second pilot app using sso-java-sdk with ABAC grants, backchannel logout and offline simulation`)

---

### Task 4: Upgrade `D:\Projects\QSystem` to Strictly Comply with Proposal v2.3 (H08, H13, H15, H16, H19, H20)

**Target Repo:** `D:\Projects\QSystem` — create dedicated feature branch `feat/enterprise-sso-keycloak-integration` from `main` (leave `main` untouched!).

**Files (in `D:\Projects\QSystem/qsystem-packages/`):**
- Modify: `packages/sso-client/src/client.ts` (add JWKS cooldown/negative-cache guard on `findSigningKey` to prevent fetch storms on unknown `kid`, and ensure `verifyAccessToken` checks `aud` & rejects ID token substitution cleanly)
- Modify: `apps/api/package.json` (add `amqplib` + `@types/amqplib` for RabbitMQ lifecycle consumer)
- Modify: `apps/api/prisma/schema.prisma` + new SQL migration (`add_enterprise_sso_identity_links`) adding:
  - `SsoIdentityLink` (`id`, `issuer`, `subject`, `userId`, `tenantSlug`, `lastEventVersion`, `ssoDisabled`, `createdAt`, `updatedAt`, `@@unique([issuer, subject])`)
  - `SsoProcessedEvent` (`eventId @id`, `processedAt`)
- Modify: `apps/api/src/iam/sso-oidc.ts` (default `OIDC_SCOPES` configurable without forcing non-Keycloak `groups`; support `SSO_TRUSTED_ISSUER` / `SSO_APP_ID` / `SSO_RABBITMQ_URL`)
- Modify: `apps/api/src/iam/iam.service.ts`:
  - Add `completeSsoLoginByIdentity({ issuer, subject, email, name, avatarUrl, ssoSid }, res, ...)` resolving user by **`(issuer, subject)` FIRST** via `SsoIdentityLink` (one-time safe link by verified email only for pre-provisioned active local QSystem users if `SsoIdentityLink` doesn't exist yet; **NEVER** auto-create active privileged user when `SSO_JIT_PROVISIONING=false` -> `403 SSO_USER_NOT_GRANTED`; reject immediately with `403` if `ssoDisabled=true` or user `SUSPENDED`/`DEACTIVATED`).
  - Add `revokeSessionsBySsoIdentity(issuer, subject, sid?)` revoking all QSystem refresh tokens + Redis sessions for the linked user without deleting local roles/permissions.
  - Add `applySsoLifecycleEvent(event)` handling `USER_CREATED`, `USER_UPDATED` (updates email/name preserving `(iss, sub)` link), `USER_DISABLED` / `TENANT_DISABLED` / `APP_DETACHED` (sets `ssoDisabled=true` + revokes sessions immediately), `USER_ENABLED` (clears `ssoDisabled` without granting new permissions), and `SESSION_REVOKED`, strictly idempotent via `SsoProcessedEvent` + monotonic `lastEventVersion`.
- Modify: `apps/api/src/iam/iam.controller.ts`:
  - Update `handleSsoCallback` to pass `(claims.iss, claims.sub, claims.sid)` from verified ID Token to `completeSsoLoginByIdentity`.
  - Update `POST /api/v1/auth/sso/backchannel-logout` to accept `application/x-www-form-urlencoded` (and JSON) `logout_token`, verify via `client.verifyBackchannelLogoutToken`, enforce **`jti` replay protection** in Redis (rejecting replayed `jti` with `400`), and revoke via `revokeSessionsBySsoIdentity(claims.iss, claims.sub, claims.sid)` (no `email` required!).
  - Add `GET /api/v1/auth/sso/verify-bearer` (or guard integration) verifying Keycloak RS256 Bearer Access Token offline via `QSystemSsoClient.verifyAccessToken` (checking `aud == OIDC_CLIENT_ID`, rejecting wrong `aud`/ID token with `401`, checking local `SsoIdentityLink` active + grant -> `200` or `403`!).
- Create: `apps/api/src/iam/sso-lifecycle.consumer.ts` (NestJS module provider connecting to `SSO_RABBITMQ_URL` when set, declaring durable queue `sso.app.qsystem.events` with DLX `sso.lifecycle.dlx` bound to `sso.lifecycle.exchange` routing key `${SSO_TENANT_SLUG}.#`, calling `iam.applySsoLifecycleEvent`, and publishing `{ eventId, applicationId: SSO_APP_ID }` to `sso.ack.queue` only after DB commit).
- Test: `apps/api/src/iam/__tests__/enterprise-sso.spec.ts`

- [ ] **Step 1: Create branch `feat/enterprise-sso-keycloak-integration` in `D:\Projects\QSystem`, inspect existing `apps/api` tests, and write failing `enterprise-sso.spec.ts`**

Assert:
1. `(iss, sub)` login resolves linked user even after email changes; ungranted user with `SSO_JIT_PROVISIONING=false` returns `403` (zero default permissions).
2. Keycloak-style RFC 8962 Back-Channel Logout (`logout_token` with `iss`, `sub`, `sid`, `jti`, NO `email`) revokes sessions, preserves user role, and rejects replayed `jti` (`400`).
3. Lifecycle `USER_DISABLED v12` marks `ssoDisabled=true` + revokes sessions; stale `USER_ENABLED v11` and duplicate `eventId` are ignored idempotently; newer `USER_ENABLED v13` clears `ssoDisabled` without elevating role.
4. Offline Bearer Access Token verification accepts valid `QSystem` `aud`, rejects `demo-crm` `aud` (`401`), rejects ID token (`401`), and rejects `ssoDisabled` user (`403`).

- [ ] **Step 2: Run Vitest in `D:\Projects\QSystem/qsystem-packages` (`@qsystem/sso-client` + `api`) and verify RED**

- [ ] **Step 3: Implement Prisma migration + `@qsystem/sso-client` hardening + `iam.service.ts` / `iam.controller.ts` / `sso-lifecycle.consumer.ts`**

- [ ] **Step 4: Run `corepack pnpm --filter @qsystem/sso-client test`, `corepack pnpm --filter api test` (targeting `enterprise-sso.spec.ts` and existing IAM tests), and `corepack pnpm --filter api typecheck` — verify GREEN**

- [ ] **Step 5: Commit in `D:\Projects\QSystem` on branch `feat/enterprise-sso-keycloak-integration`** (`feat(sso): align QSystem OIDC integration with Enterprise SSO v2.3 (iss+sub, RFC 8962 BCL, RabbitMQ lifecycle)`)

---

### Task 5: Wire Live Topology (`QSystem` + `demo-crm` + `Enterprise SSO`) & Full Acceptance Matrix E2E (`verify-phase3.ps1`)

**Files (in `d:\Projects\SSO`):**
- Modify: `infra/docker/certs/generate-certs.ps1` (add `DNS:qsystem.sso.local` to SAN list)
- Modify: `infra/docker/nginx/nginx.conf` (route `https://crm.sso.local` -> `sso-demo-crm:8083`, `https://qsystem.sso.local/api/` -> `host.docker.internal:4000`, `https://qsystem.sso.local/` -> `host.docker.internal:3000`)
- Modify: `infra/docker/docker-compose.yml` (add `demo-crm` service connected to `sso-edge` + `sso-internal`, importing `sso.crt`, connecting to `demo_crm` DB and `sso-rabbitmq`; add `extra_hosts: ["host.docker.internal:host-gateway"]` on `sso-nginx` and `sso-keycloak` so Keycloak can deliver Back-Channel Logout directly to QSystem!)
- Create: `infra/docker/scripts/start-qsystem-pilot.ps1` (starts QSystem Postgres/Redis on `55432`/`56379`, runs Prisma migrate, configures QSystem env pointing to `https://login.sso.local/realms/cty-b` + RabbitMQ `sso-rabbitmq`, and starts QSystem API on port `4000`)
- Create: `infra/docker/tests/verify-phase3.ps1`

**Acceptance Matrix Verified Live by `verify-phase3.ps1`:**
1. Register BOTH `qsystem` (`https://qsystem.sso.local`) and `demo-crm` (`https://crm.sso.local`) in `cty-b` via `management-api` Maker-Checker -> `REGISTERED` (disabled) -> Vault secret handoff -> `PILOT` -> `ACTIVE` (with Back-Channel Logout URIs configured on both clients!).
2. Create employee `NV-P3-001` via HRM Inbound Sync API -> verify created in Keycloak `cty-b` realm with zero default app grants on BOTH QSystem and `demo-crm`.
3. Cross-app `aud` isolation (H16): mint real RS256 tokens for QSystem and `demo-crm` clients -> QSystem accepts QSystem token & rejects `demo-crm` token (`401`); `demo-crm` accepts `demo-crm` token & rejects QSystem token (`401`).
4. Local RBAC/ABAC & Grant TTL independence (H15, H17): without grant -> `403` on both apps; grant `customer.approve` (branch `B01`, limit 50M, short `valid_until`) on `demo-crm` -> `B01`/20M returns `200`, `B02` returns `403`, 60M returns `403`, expired grant returns `403` even while JWT is still valid, extending grant takes effect immediately (`200`) without changing JWT.
5. Offline Simulation & Lifecycle Convergence (H20): simulate `demo-crm` offline (`POST /api/dev/simulate-offline`) -> send HRM `USER_DISABLED` for `NV-P3-001` -> verify **QSystem immediately locks user & ACKs `sso.ack.queue`** while `demo-crm` delivery stays `PENDING` -> bring `demo-crm` back online -> verify `demo-crm` consumes queued `USER_DISABLED`, locks local user (`403` even with unexpired JWT), and ACKs so ALL deliveries converge to `ACKED`!
6. Back-Channel Logout RFC 8962 (H19): verify QSystem and `demo-crm` Back-Channel Logout endpoints revoke sessions using Keycloak-signed `logout_token` `(iss, sub, sid, jti)` (NO `email`), reject replayed `jti` (`400`), and preserve local grants.
7. Regression checks: `.\mvnw.cmd test`, `keycloak-theme`, `admin-portal`, `verify-phase1.ps1`, and `verify-phase2.ps1` ALL PASS 100%!

- [ ] **Step 1: Update TLS SAN (`qsystem.sso.local`), `nginx.conf`, `docker-compose.yml`, and write `start-qsystem-pilot.ps1` + `verify-phase3.ps1`**
- [ ] **Step 2: Regenerate local TLS cert (if `qsystem.sso.local` SAN missing), rebuild & start SSO stack + QSystem Pilot API**
- [ ] **Step 3: Run full test suites across BOTH repos + `verify-phase1.ps1`, `verify-phase2.ps1`, `verify-phase3.ps1` until 100% PASS**
- [ ] **Step 4: Commit in `d:\Projects\SSO` on `feat/phase-3-qsystem-and-sdk`** (`feat(phase3): wire demo-crm and live QSystem OIDC/RabbitMQ integration with full Acceptance Matrix E2E`)
