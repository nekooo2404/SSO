# Phase 4 — Security Hardening, Attack Verification, Overload/Chaos Drills, K8s HA & Runbooks Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Harden the Enterprise SSO Platform (`d:\Projects\SSO`) for production readiness by closing residual security/concurrency edge cases, adding edge WAF/rate-limiting and Prometheus/Grafana observability, proving resilience against every OWASP/OIDC/multi-tenant/SSRF/fail-closed attack class and k6 overload/chaos/failover scenario (including live `QSystem` + `demo-crm`), delivering a validated 3-node HA Kubernetes/Helm chart, and authoring actionable operational runbooks.

**Architecture:** Builds cleanly on Phases 1–3 (`main` @ `2a4cf0b` in `d:\Projects\SSO`, live `QSystem` `main` @ `f1b5d94` in `D:\Projects\QSystem`) without altering core trust boundaries (`sso-worker` retains ZERO Vault/Keycloak credentials). Hardening spans 6 independent deliverables: (1) SDK/`management-api`/`demo-crm` DoS & state-flag hardening, (2) Nginx multi-zone edge protection + Micrometer/Prometheus telemetry & alert rules, (3) automated adversarial unit + live penetration test suite covering 30+ attack vectors, (4) Dockerized `grafana/k6` overload suite + 4 live chaos/failover drills measuring RTO/RPO, (5) lint/template-verified 3-node HA Helm chart + Zero-Trust `NetworkPolicy` + HA dependency manifests, and (6) 4 operational runbooks + unified `verify-phase4.ps1` acceptance gate.

**Tech Stack:** Java 21 / Spring Boot 3.4.3 / Micrometer Prometheus, Nginx 1.27, Docker Compose, `grafana/k6:0.55.0` (Docker), `prom/prometheus:v2.55.1` (`promtool`, Docker), `alpine/helm:3.17.0` (Docker), Kubernetes 1.30+ manifests (CloudNativePG, RabbitMQ Cluster Operator, External Secrets, NGINX Ingress, NetworkPolicy), PowerShell 5.1 verification scripts.

**Spec:** [docs/superpowers/specs/2026-12-22-enterprise-sso-design.md](file:///d:/Projects/SSO/docs/superpowers/specs/2026-12-22-enterprise-sso-design.md) & *Báo cáo đề xuất giải pháp SSO doanh nghiệp v2.3* (Figures 02–22, Baseline p.66, Acceptance Matrix pp.67–68).

---

## Global Constraints

- **Windows / PowerShell 5.1:** Never use `&&` in PowerShell scripts; use `$ErrorActionPreference = 'Stop'`, `;`, and explicit `$LASTEXITCODE` checks. Always invoke `.\mvnw.cmd` from `d:\Projects\SSO` (no global `mvn`).
- **Docker-first CLI portability:** Host Windows lacks native `k6`, `helm`, `openssl`, and `promtool`; all Phase 4 scripts MUST run those tools via pinned container images (`grafana/k6:0.55.0`, `alpine/helm:3.17.0`, `prom/prometheus:v2.55.1`) so every check is 100% reproducible.
- **Proposal v2.3 Hard Invariants:** No Password Grant on user/application clients; no direct Keycloak DB access; no Introspection/UserInfo on API hot path; zero default permissions on JIT/HRM/unlock; immutable `(iss, sub)` binding; strict fail-closed (`401`/`403`/`503`) on JWKS/DB/Redis outage; `sso-worker` strictly isolated with ZERO Vault/Keycloak Admin credentials or network access.
- **Public Exposure Hygiene:** `/actuator/prometheus`, `/metrics` (Keycloak `:9000`), and RabbitMQ management (`:15672`) MUST NEVER be routed publicly through Nginx TLS (`:443`); internal scrape networks only.
- **Non-Destructive Repeatability:** Every security, load, and chaos script MUST restore mutated state in `finally` (unpause containers, restore Keycloak realm signing keys, delete temporary test clients/users/DB rows, stop temporary QSystem API process) and remain repeatable across consecutive runs without breaking `verify-phase1/2/3.ps1`.
- **QSystem Workspace Hygiene:** `D:\Projects\QSystem` is tested live as-is; never touch its pre-existing untracked files.

---

## Review Focus

The 5 highest-impact failure modes implied by the spec that could silently break production under real attacks or overload — each explicitly pinned to a test in its owning task:

1. **Unbounded unknown-`kid` memory exhaustion (`JwksCacheService`):** An attacker sending 100,000 random bogus `kid` values during a forced-refresh window could fill `negativeCache` without bound and trigger JVM OOM. *Pinned in Task 1 & Task 3 (`SecurityAttackVectorsTest.unknownKidFloodCapsNegativeCacheSize`).*
2. **Half-open circuit breaker thundering herd (`SingleFlightRefreshCoordinator`):** When `circuitOpenUntil` expires after a Keycloak outage, hundreds of concurrent sessions could simultaneously pass `isCircuitOpen` and slam Keycloak `/token` at once instead of probing with 1 request. *Pinned in Task 1 & Task 4 (`OverloadConcurrencyStressTest.halfOpenCircuitBreakerAllowsSingleProbe`).*
3. **Oversized body OOM before HMAC verification (`CachedBodyHttpServletRequest`):** Because `HrmHmacFilter` buffers the request body into a `byte[]` to compute HMAC, an unauthenticated or spoofed multi-hundred-MB POST to `/api/v1/hrm/identity-events` could exhaust heap unless capped before reading. *Pinned in Task 1 & Task 3 (`GovernanceAndHrmAttackTest.oversizedHrmPayloadRejectedWith413`).*
4. **Noisy-neighbor starvation across Nginx ingress routes (PDF Fig. 22 Step 01):** A credential-stuffing or login-page flood hitting `/protocol/openid-connect/auth` MUST hit `login_zone` (`429`) without degrading `/protocol/openid-connect/token` (`refresh_zone`) or `/certs` (`jwks_zone`). *Pinned in Task 2 & Task 4 (`k6/03-quota-isolation-and-refresh-storm.js`).*
5. **Chaos/Failover leaving orphaned state or silent RPO > 0:** Pausing Keycloak, restarting RabbitMQ mid-publish, killing `sso-worker` mid-relay, or rotating Keycloak RSA keys live MUST converge to 100% `ACKED` with `0` DLQ and cleanly restore live stack health so `verify-phase1/2/3.ps1` still pass immediately afterward. *Pinned in Task 4 & Task 6 (`verify-phase4-load-failover.ps1` + `verify-phase4.ps1`).*

---

## File Structure Map

```text
d:\Projects\SSO/
├── pom.xml                                                                  # (Modify) Pin micrometer-registry-prometheus if needed
├── libs/sso-java-sdk/
│   ├── src/main/java/vn/company/sso/sdk/jwt/JwksCacheService.java           # (Modify) Bounded negativeCache (1000) + JWK alg check + metrics hooks
│   ├── src/main/java/vn/company/sso/sdk/jwt/OfflineJwtValidator.java        # (Modify) Verify JWK alg match + metrics callback
│   ├── src/main/java/vn/company/sso/sdk/bff/SingleFlightRefreshCoordinator.java # (Modify) Single half-open probe gate + null exp guard
│   ├── src/main/java/vn/company/sso/sdk/authz/LocalAuthorizationService.java# (Modify) Two-arg cache.remove(key, entry)
│   ├── src/main/java/vn/company/sso/sdk/lifecycle/BackchannelLogoutVerifier.java # (Modify) !now.isBefore + containsKey("nonce")
│   └── src/test/java/vn/company/sso/sdk/
│       ├── SecurityAttackVectorsTest.java                                   # (Create) Adversarial JWT/JWKS/BCL attack suite
│       └── OverloadConcurrencyStressTest.java                               # (Create) 100-thread single-flight, half-open CB & kid-storm stress
├── services/management-api/
│   ├── pom.xml                                                              # (Modify) Add micrometer-registry-prometheus
│   ├── src/main/resources/application.yml                                   # (Modify) Expose prometheus + HRM throttle/body-cap config
│   ├── src/main/java/vn/company/sso/management/
│   │   ├── security/CachedBodyHttpServletRequest.java                       # (Modify) Enforce 1 MiB max body size -> PayloadTooLargeException (413)
│   │   ├── security/HrmHmacFilter.java                                      # (Modify) Return 413 JSON on oversized payload before HMAC
│   │   ├── identity/HrmBulkThrottleGuard.java                               # (Create) Per-tenant sliding-window rate limiter + batch cap (500)
│   │   ├── identity/HrmSyncController.java                                  # (Modify) Wire throttle + POST /api/v1/hrm/identity-events/batch
│   │   └── observability/SsoPlatformMetrics.java                            # (Create) Custom Prometheus gauges/counters
│   └── src/test/java/vn/company/sso/management/
│       └── GovernanceAndHrmAttackTest.java                                  # (Create) IDOR, SoD, step-up, HMAC, 413, 429, prod guard, redaction
├── services/sso-worker/
│   ├── pom.xml                                                              # (Modify) Add micrometer-registry-prometheus
│   ├── src/main/resources/application.yml                                   # (Modify) Expose prometheus
│   ├── src/main/java/vn/company/sso/worker/observability/WorkerMetrics.java # (Create) Outbox/DLQ/SSRF-blocked Prometheus metrics
│   └── src/test/java/vn/company/sso/worker/
│       └── SsrfAttackVectorsTest.java                                       # (Create) Comprehensive SSRF / DNS rebinding / redirect / SNI / body-cap matrix
├── apps/demo-crm/
│   ├── pom.xml                                                              # (Modify) Add micrometer-registry-prometheus
│   ├── src/main/resources/application.yml                                   # (Modify) Expose prometheus
│   ├── src/main/resources/db/migration/V2__add_app_detached_column.sql      # (Create) Separate app_detached boolean from tenant_active
│   ├── src/main/java/vn/company/sso/crm/
│   │   ├── domain/CrmLocalUserEntity.java                                   # (Modify) Add appDetached field
│   │   ├── service/CrmLifecycleService.java                                 # (Modify) Use appDetached on APP_DETACHED (not reversed by TENANT_ENABLED)
│   │   ├── service/CrmGrantStoreAdapter.java                                # (Modify) Deny when appDetached == true
│   │   ├── web/CrmGrantController.java                                      # (Modify) maxAmount >= 0, validUntil > validFrom, block self-admin-lockout
│   │   ├── web/CrmBackchannelLogoutController.java                          # (Modify) Add Cache-Control: no-store header
│   │   └── observability/CrmSsoMetrics.java                                 # (Create) JWT reject / JWKS / BCL Prometheus counters
│   └── src/test/java/vn/company/sso/crm/DemoCrmHardeningTest.java           # (Create) appDetached vs TENANT_ENABLED, ABAC validation, BCL no-store
├── infra/
│   ├── docker/
│   │   ├── nginx/nginx.conf                                                 # (Modify) Multi-zone RL, limit_conn, body cap, security headers, exact /health
│   │   ├── docker-compose.observability.yml                                 # (Create) Optional Prometheus + Grafana overlay
│   │   └── tests/
│   │       ├── verify-phase4-security.ps1                                   # (Create) Live penetration & attack matrix (A1–A5)
│   │       ├── verify-phase4-load-failover.ps1                              # (Create) k6 load suite (L1–L4) + chaos/failover drills (F1–F4)
│   │       └── verify-phase4.ps1                                            # (Create) Master Phase 4 acceptance gate
│   ├── observability/
│   │   ├── prometheus.yml                                                   # (Create) Scrape config for Keycloak, mgmt-api, worker, crm
│   │   ├── prometheus-alerts.yaml                                           # (Create) 14 SLO & attack Prometheus alert rules
│   │   └── grafana-dashboard-sso.json                                       # (Create) Ready-to-import Grafana dashboard
│   ├── load/k6/
│   │   ├── 01-login-token-spike.js                                          # (Create) Morning login/token spike SLO & 429 shedding
│   │   ├── 02-api-jwt-and-kid-storm.js                                      # (Create) Offline JWT flood + 500+ unknown-kid DoS storm
│   │   ├── 03-quota-isolation-and-refresh-storm.js                          # (Create) Proves login_zone flood doesn't starve refresh/jwks zones
│   │   └── 04-hrm-bulk-storm.js                                             # (Create) Concurrent HRM burst + outbox convergence
│   └── k8s/
│       ├── helm/enterprise-sso/                                             # (Create) Full 3-node HA Helm chart + Zero-Trust NetworkPolicies
│       ├── dependencies/                                                    # (Create) CloudNativePG 3-node, RabbitMQ 3-node, Redis Sentinel, Vault Raft
│       └── tests/verify-helm-ha.ps1                                         # (Create) Strict helm lint + rendered HA/Zero-Trust policy verifier
└── docs/runbooks/
    ├── 01-key-rotation.md                                                   # (Create) Routine & emergency key rotation runbook
    ├── 02-dlq-and-outbox-recovery.md                                        # (Create) DLQ, PENDING deliveries & PENDING_RECONCILE recovery
    ├── 03-ha-failover-and-pitr.md                                           # (Create) Keycloak/PG/RabbitMQ/Redis failover & PITR RTO/RPO
    └── 04-security-incident-response.md                                     # (Create) Brute-force, kid-DoS, SSRF, secret leak & break-glass runbook
```

---

### Task 1: Core Security Hardening & Residual Minor Fixes (SDK, `management-api`, `demo-crm`)

**Files:**
- Modify: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/jwt/JwksCacheService.java`
- Modify: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/jwt/OfflineJwtValidator.java`
- Modify: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/bff/SingleFlightRefreshCoordinator.java`
- Modify: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/bff/TokenRefreshResult.java`
- Modify: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/authz/LocalAuthorizationService.java`
- Modify: `libs/sso-java-sdk/src/main/java/vn/company/sso/sdk/lifecycle/BackchannelLogoutVerifier.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/security/CachedBodyHttpServletRequest.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/security/HrmHmacFilter.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/identity/HrmBulkThrottleGuard.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/identity/HrmSyncController.java`
- Modify: `services/management-api/src/main/resources/application.yml`
- Create: `apps/demo-crm/src/main/resources/db/migration/V2__add_app_detached_column.sql`
- Modify: `apps/demo-crm/src/main/java/vn/company/sso/crm/domain/CrmLocalUserEntity.java`
- Modify: `apps/demo-crm/src/main/java/vn/company/sso/crm/service/CrmLifecycleService.java`
- Modify: `apps/demo-crm/src/main/java/vn/company/sso/crm/service/CrmGrantStoreAdapter.java`
- Modify: `apps/demo-crm/src/main/java/vn/company/sso/crm/web/CrmGrantController.java`
- Modify: `apps/demo-crm/src/main/java/vn/company/sso/crm/web/CrmBackchannelLogoutController.java`
- Create: `apps/demo-crm/src/test/java/vn/company/sso/crm/DemoCrmHardeningTest.java`

**Interfaces:**
- Consumes: Existing `JwksCacheService`, `OfflineJwtValidator`, `SingleFlightRefreshCoordinator`, `HrmHmacFilter`, `HrmSyncService`, `CrmLifecycleService`.
- Produces:
  - `JwksCacheService.getNegativeCacheSize(String issuer)` (package/public diagnostic getter for tests & metrics; hard cap `MAX_NEGATIVE_CACHE_ENTRIES = 1_000`)
  - `HrmBulkThrottleGuard.tryAcquire(String tenantSlug, int permits)` returning `ThrottleDecision(boolean allowed, long retryAfterSeconds)`
  - `POST /api/v1/hrm/identity-events/batch` (max `500` events per request; returns `400` if >500, `429` + `Retry-After` if throttled, `413` if body > `1 MiB`)
  - `CrmLocalUserEntity.isAppDetached()` / `setAppDetached(boolean)` backed by `crm_local_users.app_detached BOOLEAN NOT NULL DEFAULT FALSE`.

- [ ] **Step 1: Write failing hardening tests across SDK, `management-api`, and `demo-crm`**
  - In `libs/sso-java-sdk`: add tests in `OfflineJwtValidatorTest` & `SingleFlightRefreshTest` asserting:
    1. `unknownKidNegativeCacheBoundedAt1000Entries` — 1,500 distinct bogus `kid`s keep `jwksCacheService.getNegativeCacheSize(issuer) <= 1000`.
    2. `jwkAlgMismatchRejectedWith401` — an RSA JWK explicitly declaring `"alg": "RS384"` rejects a JWT claiming `"alg": "RS256"` (`401 ALG_MISMATCH`).
    3. `halfOpenCircuitBreakerPermitsOnlyOneConcurrentProbe` — after circuit breaker trips and `circuitOpenDuration` elapses, 20 concurrent threads calling `ensureFreshSession` issue **strictly 1** call to `tokenRefresher.refresh(...)` while the other 19 degrade gracefully (`DEGRADED_KEEP_CURRENT`).
    4. `nullAccessTokenExpiresAtRejectedInTokenRefreshResult` — constructing `TokenRefreshResult` with `null` `accessTokenExpiresAt` throws `NullPointerException`/`IllegalArgumentException`.
  - In `apps/demo-crm`: create `DemoCrmHardeningTest.java` asserting:
    1. `appDetachedCannotBeReversedByTenantEnabled` — `APP_DETACHED` targeting `demo-crm` followed by `TENANT_ENABLED` still returns `403` (`APP_DETACHED`).
    2. `directGrantRejectsNegativeMaxAmountInvalidDatesAndSelfAdminLockout` — negative `maxAmount` (`-1`), `validUntil <= validFrom`, and CRM admin removing own `crmAdmin` flag all return `400`/`409`.
    3. `backchannelLogoutResponseSetsCacheControlNoStore` — `POST /api/sso/backchannel-logout` returns header `Cache-Control: no-store`.

- [ ] **Step 2: Run targeted tests to verify they fail**
  - Run: `.\mvnw.cmd test -pl libs/sso-java-sdk,apps/demo-crm -Dtest=OfflineJwtValidatorTest,SingleFlightRefreshTest,DemoCrmHardeningTest`
  - Expected: FAIL (compile error / missing `getNegativeCacheSize`, `appDetached`, `Cache-Control: no-store`, half-open gate).

- [ ] **Step 3: Implement SDK hardening in `libs/sso-java-sdk`**
  - `JwksCacheService.java`: Add `MAX_NEGATIVE_CACHE_ENTRIES = 1_000` inside `IssuerCacheState.recordNegativeCache`: prune expired entries first; if still `>= MAX_NEGATIVE_CACHE_ENTRIES`, evict oldest expiry entry (or skip insert when saturated) so memory is strictly bounded; expose `public int getNegativeCacheSize(String issuer)`.
  - `OfflineJwtValidator.java`: After resolving `JWK`, if `jwk.getAlgorithm() != null && !jwk.getAlgorithm().equals(header.getAlgorithm())`, throw `JwtValidationException(401, "ALG_MISMATCH", ...)`.
  - `SingleFlightRefreshCoordinator.java`: Add `private boolean halfOpenProbeInFlight;` guarded by `circuitLock`. When `circuitOpenUntil != null && !now.isBefore(circuitOpenUntil)`, allow strictly the first caller to flip `halfOpenProbeInFlight = true` and proceed; concurrent callers see `halfOpenProbeInFlight == true` and immediately return `handleTransientDegradation(...)`; clear `halfOpenProbeInFlight = false` in `finally` (and reset `consecutiveTransientFailures = 0; circuitOpenUntil = null` on success, or extend `circuitOpenUntil` on failure).
  - `TokenRefreshResult.java`: Add `Objects.requireNonNull(accessTokenExpiresAt, "accessTokenExpiresAt must not be null")` in compact constructor.
  - `LocalAuthorizationService.java`: Change `enforceCap` eviction to two-arg `cache.remove(earliestKey, earliestEntry)`.
  - `BackchannelLogoutVerifier.java`: Change `iat` boundary to `!now.isBefore(...)` and nonce check to `claims.getClaims().containsKey("nonce")`.

- [ ] **Step 4: Implement `management-api` oversized body 413 cap & `HrmBulkThrottleGuard`**
  - `CachedBodyHttpServletRequest.java`: Accept `int maxBytes` (default `1_048_576` = `1 MiB`). Read from `request.getInputStream()` in chunks with a running byte counter; if bytes read exceed `maxBytes`, throw `PayloadTooLargeException` BEFORE allocating unbounded buffer.
  - `HrmHmacFilter.java`: Catch `PayloadTooLargeException` and immediately write HTTP `413` JSON `{"error":"PAYLOAD_TOO_LARGE","message":"Request body exceeds maximum allowed size of 1048576 bytes"}`.
  - `HrmBulkThrottleGuard.java`: `@Component` backed by per-tenant `ConcurrentHashMap<String, SlidingWindowCounter>` configurable via `sso.hrm.throttle.max-events-per-minute` (default `300`), `sso.hrm.throttle.max-batch-size` (default `500`), `sso.hrm.throttle.enabled` (default `true`).
  - `HrmSyncController.java`: Call `hrmBulkThrottleGuard.tryAcquire(tenantSlug, 1)` on single event endpoint and add `POST /api/v1/hrm/identity-events/batch` accepting `List<HrmIdentityEventRequest>` (reject empty or `> maxBatchSize` with `400`, check `tryAcquire(tenantSlug, batch.size())` returning `429` + `Retry-After` header if exceeded, else process each item via `hrmSyncService`).

- [ ] **Step 5: Implement `demo-crm` `app_detached` separation & grant validation**
  - Create `V2__add_app_detached_column.sql`: `ALTER TABLE crm_local_users ADD COLUMN IF NOT EXISTS app_detached BOOLEAN NOT NULL DEFAULT FALSE;`
  - Update `CrmLocalUserEntity`, `CrmLifecycleService` (`APP_DETACHED` sets `appDetached = true` and `sessionsRevokedBefore = now`; `TENANT_ENABLED` only restores `tenantActive = true`, NEVER clears `appDetached`), and `CrmGrantStoreAdapter` (reject access if `appDetached == true`).
  - Update `CrmGrantController`: validate `maxAmount == null || maxAmount.signum() >= 0`, `validFrom == null || validUntil == null || validUntil.isAfter(validFrom)`, and reject an admin setting `crmAdmin = false` on their own `(issuer, subject)` with `409 Conflict`.
  - Update `CrmBackchannelLogoutController`: include `Cache-Control: no-store` header on responses.

- [ ] **Step 6: Run full Java test suite to verify green**
  - Run: `.\mvnw.cmd test`
  - Expected: 100% PASS (all existing 120 + new hardening tests pass, 0 failures).

- [ ] **Step 7: Commit Task 1**
  - `git add libs/sso-java-sdk services/management-api apps/demo-crm`
  - `git commit -m "feat(phase4): harden JWKS negative-cache cap, single half-open CB probe, HRM body/rate throttle, and demo-crm app_detached"`

---

### Task 2: Edge Security Hardening (Nginx Multi-Zone Rate-Limit/WAF Headers) & Prometheus/Grafana Observability

**Files:**
- Modify: `infra/docker/nginx/nginx.conf`
- Modify: `services/management-api/pom.xml`, `services/management-api/src/main/resources/application.yml`
- Create: `services/management-api/src/main/java/vn/company/sso/management/observability/SsoPlatformMetrics.java`
- Modify: `services/sso-worker/pom.xml`, `services/sso-worker/src/main/resources/application.yml`
- Create: `services/sso-worker/src/main/java/vn/company/sso/worker/observability/WorkerMetrics.java`
- Modify: `services/sso-worker/src/main/java/vn/company/sso/worker/probe/AntiSsrfIpProbeService.java` (increment SSRF-blocked counter via optional `WorkerMetrics`)
- Modify: `apps/demo-crm/pom.xml`, `apps/demo-crm/src/main/resources/application.yml`
- Create: `apps/demo-crm/src/main/java/vn/company/sso/crm/observability/CrmSsoMetrics.java`
- Create: `infra/observability/prometheus.yml`
- Create: `infra/observability/prometheus-alerts.yaml`
- Create: `infra/observability/grafana-dashboard-sso.json`
- Create: `infra/docker/docker-compose.observability.yml`

**Interfaces:**
- Consumes: Existing `OutboxEventRepository`, `EventDeliveryRepository`, `AntiSsrfIpProbeService`, `CrmBearerAuthFilter`, `CrmBackchannelLogoutController`.
- Produces:
  - Internal-only Prometheus scrape endpoints:
    - `http://127.0.0.1:8081/actuator/prometheus` (`sso_outbox_pending_count`, `sso_outbox_dlq_count`, `sso_delivery_pending_count`, `sso_delivery_max_lag_seconds`, `sso_hrm_bulk_throttled_total`)
    - `http://127.0.0.1:8082/actuator/prometheus` (`sso_probe_ssrf_blocked_total`, `sso_worker_outbox_published_total`, `sso_worker_ack_processed_total`)
    - `http://127.0.0.1:8083/actuator/prometheus` (`sso_jwt_rejected_total{reason}`, `sso_bcl_received_total{outcome}`)
    - `http://127.0.0.1:9000/metrics` (Keycloak built-in metrics)
  - Hardened Nginx zones: `login_zone` (`20r/s`, burst 40), `refresh_zone` (`50r/s`, burst 100), `jwks_zone` (`30r/s`, burst 60), `admin_zone` (`10r/s`, burst 20), `mgmt_api_zone` (`30r/s`, burst 60), `hrm_sync_zone` (`20r/s`, burst 40), `bcl_zone` (`20r/s`, burst 40), `addr_conn` (`limit_conn addr_conn 50`), `client_max_body_size 1m`.

- [ ] **Step 1: Add `micrometer-registry-prometheus` & custom metrics beans to `management-api`, `sso-worker`, `demo-crm`**
  - Add `<dependency><groupId>io.micrometer</groupId><artifactId>micrometer-registry-prometheus</artifactId></dependency>` to all 3 service POMs.
  - Update `management.endpoints.web.exposure.include: health,info,metrics,prometheus` in all 3 `application.yml` files.
  - Implement `SsoPlatformMetrics`, `WorkerMetrics`, and `CrmSsoMetrics` registering Micrometer gauges/counters with exact metric names listed in `Interfaces`. Wire `HrmBulkThrottleGuard` -> `sso_hrm_bulk_throttled_total`, `AntiSsrfIpProbeService` -> `sso_probe_ssrf_blocked_total`, `CrmBearerAuthFilter` -> `sso_jwt_rejected_total{reason}`, `CrmBackchannelLogoutController` -> `sso_bcl_received_total{outcome}`.
  - Add Spring Boot test assertions confirming `/actuator/prometheus` returns `200` and contains the custom metric names.

- [ ] **Step 2: Harden `infra/docker/nginx/nginx.conf`**
  - Add `limit_conn_zone $binary_remote_addr zone=addr_conn:10m;`, `limit_conn_status 429;`, `client_max_body_size 1m;`, `client_body_timeout 10s;`, `client_header_timeout 10s;`, `send_timeout 15s;`, `keepalive_timeout 30s;`.
  - Add separated `limit_req_zone` definitions: `jwks_zone` (`30r/s`), `mgmt_api_zone` (`30r/s`), `hrm_sync_zone` (`20r/s`), `bcl_zone` (`20r/s`) alongside existing `login_zone`, `refresh_zone`, `admin_zone`.
  - Add dedicated location `~ ^/realms/[^/]+/protocol/openid-connect/certs$` using `limit_req zone=jwks_zone burst=60 nodelay;`.
  - On `admin.sso.local`: apply `hrm_sync_zone` on `location /api/v1/hrm/`, `mgmt_api_zone` on `location /api/`, explicitly return `403` on `/actuator/` so metrics/actuator are NEVER reachable via Nginx!
  - On `crm.sso.local`: apply `bcl_zone` on `location = /api/sso/backchannel-logout`, allow `/actuator/health` (used by existing health check) while denying `/actuator/prometheus` and `/actuator/metrics` with `403`!
  - On `qsystem.sso.local`: add `location = /health` alongside `location /health/` and apply `bcl_zone` on `location = /api/v1/auth/sso/backchannel-logout`.
  - Add security headers on every HTTPS server block (`Strict-Transport-Security "max-age=31536000; includeSubDomains" always;`, `X-Content-Type-Options "nosniff" always;`, `Referrer-Policy "no-referrer" always;`, `Permissions-Policy "geolocation=(), microphone=(), camera=()" always;`, `X-Frame-Options "SAMEORIGIN" always;` on `login.sso.local` and `"DENY" always;` on API/admin blocks). Preserve `X-Forwarded-For $remote_addr` everywhere!

- [ ] **Step 3: Create Prometheus config, 14 alert rules, Grafana dashboard & observability overlay**
  - Write `infra/observability/prometheus.yml` scraping `sso-keycloak:9000/metrics`, `sso-management-api:8081/actuator/prometheus`, `sso-worker:8082/actuator/prometheus`, `sso-demo-crm:8083/actuator/prometheus`.
  - Write `infra/observability/prometheus-alerts.yaml` with 14 alerting rules (valid standard Prometheus rule groups so `promtool check rules` validates 100%):
    1. `KeycloakInstanceDown`, 2. `ManagementApiDown`, 3. `SsoWorkerDown`, 4. `DemoCrmDown`, 5. `HighAuth5xxErrorRate`, 6. `HighTokenEndpointLatencyP95`, 7. `BruteForceOrRateLimitSpike`, 8. `JwtUnknownKidAttackStorm`, 9. `JwksRefreshFailureOrStaleActive`, 10. `OutboxPendingBacklogHigh`, 11. `OutboxDeliveryLagOver60s`, 12. `LifecycleDlqNonZero`, 13. `SsrfProbeAttemptsDetected`, 14. `HrmBulkThrottleTriggered`.
  - Write `infra/observability/grafana-dashboard-sso.json` (valid JSON, 5 rows covering Auth SLO, Edge 429 & Security Attacks, JWKS/JWT Rejections, Outbox/DLQ Event Lag, Service Health).
  - Write `infra/docker/docker-compose.observability.yml` (Prometheus on `127.0.0.1:9090`, Grafana on `127.0.0.1:3001`, attached to `sso-internal` & `sso-edge`).

- [ ] **Step 4: Validate Nginx config, `promtool check rules`, Grafana JSON, and Maven tests**
  - Run: `.\mvnw.cmd test` (all modules PASS)
  - Rebuild/restart `management-api`, `sso-worker`, `demo-crm`, `nginx`: `docker compose -f infra/docker/docker-compose.yml up -d --build management-api sso-worker demo-crm nginx`
  - Validate rules via Docker `promtool`:
    `docker run --rm --entrypoint promtool -v d:\Projects\SSO\infra\observability:/etc/obs:ro prom/prometheus:v2.55.1 check rules /etc/obs/prometheus-alerts.yaml`
    Expected: `SUCCESS: 14 rules found`
  - Validate `prometheus.yml`: `promtool check config /etc/obs/prometheus.yml` (or syntax check) and `python -m json.tool infra/observability/grafana-dashboard-sso.json > $null`.
  - Verify `curl.exe -s http://127.0.0.1:8081/actuator/prometheus` (and `:8082`, `:8083`) returns `200` with custom metrics, while `https://admin.sso.local/actuator/prometheus` and `https://crm.sso.local/actuator/prometheus` return `403`!

- [ ] **Step 5: Commit Task 2**
  - `git commit -m "feat(phase4): harden Nginx multi-zone rate-limits/headers and add Prometheus/Grafana observability"`

---

### Task 3: Comprehensive Adversarial Security & Attack Test Suite (Unit + Live Penetration E2E)

**Files:**
- Create: `libs/sso-java-sdk/src/test/java/vn/company/sso/sdk/SecurityAttackVectorsTest.java`
- Create: `services/sso-worker/src/test/java/vn/company/sso/worker/SsrfAttackVectorsTest.java`
- Create: `services/management-api/src/test/java/vn/company/sso/management/GovernanceAndHrmAttackTest.java`
- Create: `infra/docker/tests/verify-phase4-security.ps1`

**Interfaces:**
- Consumes: All hardened components from Tasks 1–2, plus live Docker stack (`docker-compose.yml`) and live QSystem (`start-qsystem-pilot.ps1`).
- Produces:
  - 3 dedicated JUnit 5 adversarial test classes covering **35+ distinct attack vectors**.
  - Repeatable live penetration script `infra/docker/tests/verify-phase4-security.ps1` covering Attack Groups **A1–A5** end-to-end against live Keycloak, Nginx, `management-api`, `sso-worker`, `demo-crm`, and `QSystem`.

- [ ] **Step 1: Create `SecurityAttackVectorsTest.java` in `libs/sso-java-sdk`**
  - Explicitly test and assert every JWT/JWKS/BCL attack vector:
    1. `alg=none` unsigned JWT -> `401`
    2. `HS256` symmetric algorithm confusion signed using the RSA public key's DER bytes -> `401`
    3. Tampered payload with original RS256 signature -> `401`
    4. `jku` and `x5u` headers pointing to `https://evil.attacker.invalid/jwks.json` -> `401` and **0 calls** to `evil.attacker.invalid`
    5. Untrusted `iss` (`https://login.sso.local/realms/platform` when only `cty-b` trusted) -> `401 UNTRUSTED_ISSUER`
    6. Cross-app `aud` (`qsystem-pilot` token sent to `demo-crm`) -> `401 INVALID_AUDIENCE`
    7. ID Token (`typ=ID` and `nonce` claim) used as Bearer -> `401`
    8. RFC 8962 `logout_token` (`typ=logout+jwt` and `events` claim) used as Bearer -> `401 LOGOUT_TOKEN_NOT_ALLOWED`
    9. Expired `exp` (past clock skew) and future `nbf` -> `401`
    10. JWK `alg` mismatch (`RS384` JWK vs `RS256` JWT) -> `401 ALG_MISMATCH`
    11. **2,000 random unknown-`kid` flood** -> all `401`, `jwksFetchCount <= 1`, `getNegativeCacheSize(issuer) <= 1000`
    12. BCL forgery matrix: missing `events`, `nonce` present, wrong `aud`, wrong `iss`, expired `iat`, `jti` replay -> all `400`
    13. JWKS outage beyond `staleWindow` -> `503` (fail-closed)

- [ ] **Step 2: Create `SsrfAttackVectorsTest.java` in `services/sso-worker`**
  - Explicitly test `AntiSsrfIpProbeService` against EVERY SSRF & network bypass vector:
    1. IPv4 loopback (`127.0.0.1`, `127.0.0.2`, `127.255.255.254`) -> `FAILED` (SSRF blocked)
    2. Unspecified (`0.0.0.0`, `::`) -> `FAILED`
    3. Cloud metadata (`169.254.169.254`, `169.254.170.2`, `fe80::1`) -> `FAILED`
    4. IPv6 loopback (`::1`), ULA (`fc00::1`, `fd12:3456::1`), multicast (`224.0.0.1`, `ff02::1`) -> `FAILED`
    5. IPv4-mapped IPv6 bypass (`::ffff:127.0.0.1`, `::ffff:169.254.169.254`) -> `FAILED`
    6. Private RFC1918 outside approved CIDR (`10.0.0.5`, `172.16.0.5`, `192.168.1.5`) -> `FAILED`
    7. DNS rebinding / multi-A record (1 approved IP + 1 metadata IP `169.254.169.254`) -> whole probe `FAILED`!
    8. HTTP `301`/`302`/`307` redirect to `http://169.254.169.254/latest/meta-data/` -> redirect NOT followed, probe `FAILED`!
    9. Oversized HTTP response body (`> 64 KiB` streaming attack) -> bounded read stops safely, no OOM!
    10. Verify `WorkerMetrics` increments `sso_probe_ssrf_blocked_total` on blocked targets.

- [ ] **Step 3: Create `GovernanceAndHrmAttackTest.java` in `services/management-api`**
  - Explicitly test:
    1. Cross-tenant IDOR: Tenant B admin attempting to view/mutate Tenant A users/apps/approvals (including spoofed `tenantId` payload) -> `403`
    2. Self-approval Maker-Checker SoD bypass (`approver_sub == requester_sub`) -> `403`
    3. Stale Step-Up MFA (`auth_time` 20m ago > 900s) -> `403 STEP_UP_REQUIRED`
    4. Optimistic locking stale `version` -> `409 Conflict`
    5. HRM HMAC spoofing (missing signature, wrong signature, tampered body, missing `hrm:sync` scope) -> `401`/`403`
    6. Oversized HRM POST body (`> 1 MiB`) -> `413 PAYLOAD_TOO_LARGE`
    7. HRM bulk batch `> 500` items -> `400`, and exceeding `sso.hrm.throttle.max-events-per-minute` -> `429` + `Retry-After` header
    8. `GovernanceStartupGuard` throws `IllegalStateException` when `auto-approve-enabled=true` on `prod` profile
    9. Template injection (`{{ADMIN_PORTAL_SECRET}}` in tenant display name) does not substitute secret
    10. `SecretRedactor` strips raw Bearer JWTs, `client_secret`, `password`, and `hvs.*` Vault tokens

- [ ] **Step 4: Run all 3 adversarial JUnit suites**
  - Run: `.\mvnw.cmd test -Dtest=SecurityAttackVectorsTest,SsrfAttackVectorsTest,GovernanceAndHrmAttackTest`
  - Expected: 100% PASS (0 failures).

- [ ] **Step 5: Create & run live penetration script `infra/docker/tests/verify-phase4-security.ps1`**
  - Tests **A1–A5** live against Docker stack + live QSystem (`start-qsystem-pilot.ps1`):
    - **A1 (Live JWT Crypto):** `alg=none`, `HS256`-with-pubkey, tampered sig, untrusted `jku`, cross-realm `iss`, cross-app `aud`, ID token as Bearer, `logout_token` as Bearer, expired JWT, 500 unknown-`kid` burst (asserting `demo-crm` returns `401` and Keycloak `/certs` hits remain `<= 2`).
    - **A2 (OAuth2 / Session / Edge):** Password Grant blocked (`400`) on `admin-portal`, `demo-crm`, `qsystem-pilot`; Refresh Token Rotation replay (`refreshTokenMaxReuse=0`) invalidates token/session; Keycloak `cty-b` brute-force lockout after 5 wrong logins; neutral Forgot-Password response; `X-Forwarded-For` spoofing ignored by Nginx `$remote_addr` and `login_zone` triggers `429` + `Retry-After`.
    - **A3 (Multi-Tenant / SoD / HRM / Isolation):** Cross-tenant IDOR (`403`), bad HRM HMAC (`401`), HRM batch > 500 (`400`), HRM rate throttle (`429`), `sso-worker` zero Vault/Keycloak env vars & blocked TCP/HTTP to `sso-vault` (or verify `sso-worker` cannot auth to Vault), `TENANT_DISABLED` + `APP_DETACHED` not reversed by `USER_ENABLED`.
    - **A4 (Edge / SSRF / Log Leak Audit):** Live SSRF target (`169.254.169.254`, `127.0.0.1`) rejected by `management-api`/`sso-worker`; `> 1 MiB` POST to Nginx returns `413`; TLS security headers verified (`Strict-Transport-Security`, `X-Content-Type-Options`, `X-Frame-Options`, no `Server: nginx/1.x` version); public `/actuator/prometheus` returns `403` via Nginx; **live log-redaction scan** across `docker logs sso-management-api`, `sso-worker`, `sso-demo-crm` asserting ZERO raw Vault tokens (`dev-root-token-change-me`), ZERO client secrets, ZERO raw `eyJhbGci` Bearer JWTs!
    - **A5 (Cleanup & Repeatability):** Full `finally` cleanup leaving 0 temporary users/clients/secrets/processes.
  - Run: `powershell -ExecutionPolicy Bypass -File infra/docker/tests/verify-phase4-security.ps1`
  - Expected: `=== ALL PHASE 4 SECURITY & ATTACK CHECKS PASSED ===` (exit code `0`).

- [ ] **Step 6: Commit Task 3**
  - `git commit -m "test(phase4): add adversarial security attack suites and live penetration verification"`

---

### Task 4: Overload, Stress & Live Chaos/Failover Drills (`k6` + JVM Stress + `verify-phase4-load-failover.ps1`)

**Files:**
- Create: `libs/sso-java-sdk/src/test/java/vn/company/sso/sdk/OverloadConcurrencyStressTest.java`
- Create: `infra/load/k6/01-login-token-spike.js`
- Create: `infra/load/k6/02-api-jwt-and-kid-storm.js`
- Create: `infra/load/k6/03-quota-isolation-and-refresh-storm.js`
- Create: `infra/load/k6/04-hrm-bulk-storm.js`
- Create: `infra/docker/tests/verify-phase4-load-failover.ps1`

**Interfaces:**
- Consumes: Hardened Nginx (`login_zone`, `refresh_zone`, `jwks_zone`, `hrm_sync_zone`), `sso-keycloak`, `sso-management-api`, `sso-worker`, `sso-rabbitmq`, `sso-demo-crm`, live `QSystem` (`start-qsystem-pilot.ps1`), Docker image `grafana/k6:0.55.0`.
- Produces:
  - `OverloadConcurrencyStressTest.java` proving 100-thread single-flight deduplication, jitter distribution, single half-open CB probe, and concurrent JWKS rotation under unknown-`kid` attack.
  - 4 reproducible k6 scripts accepting `K6_PROFILE=smoke|full` and emitting machine-readable summary JSON (`--summary-export`).
  - `verify-phase4-load-failover.ps1` running L1–L4 + 4 live chaos drills (F1 Keycloak outage/stale window, F2 RabbitMQ restart RPO=0, F3 `sso-worker` mid-flight kill, F4 zero-downtime live RSA key rotation) and printing an RTO/RPO/SLO summary table.

- [ ] **Step 1: Create & run `OverloadConcurrencyStressTest.java` in `libs/sso-java-sdk`**
  - Tests:
    1. `hundredConcurrentTabsTriggerExactlyOneUpstreamRefresh` — 100 threads share 1 session inside refresh window -> `upstreamCalls == 1`, all 100 receive the exact same refreshed access token.
    2. `jitterSpreadsRefreshAcross1000Sessions` — 1,000 sessions inside the 30–60s pre-expiry window produce non-degenerate jitter distribution across `[minLead, maxLead]`.
    3. `halfOpenCircuitBreakerAllowsSingleProbeUnder100Threads` — trip CB -> advance clock past `circuitOpenDuration` -> launch 100 threads -> strictly `1` upstream probe runs while 99 degrade without throwing; after probe succeeds, CB closes cleanly.
    4. `hundredThreadJwksStormWithKeyRotationAndUnknownKidFlood` — 50 threads validate rotated key `K2` while 50 threads send 1,000 random bogus `kid`s -> valid threads succeed (`100%`), `jwksFetches <= 2`, `getNegativeCacheSize <= 1000`.
  - Run: `.\mvnw.cmd test -pl libs/sso-java-sdk -Dtest=OverloadConcurrencyStressTest`
  - Expected: 4/4 PASS.

- [ ] **Step 2: Write the 4 Docker-runnable k6 load scripts (`infra/load/k6/`)**
  - All scripts set `insecureSkipTLSVerify: true` (for local self-signed dev cert) and target `https://login.sso.local`, `https://crm.sso.local`, `https://admin.sso.local` over the `docker_sso-edge` Docker network:
    - `01-login-token-spike.js`: Ramping VUs hitting `/realms/cty-b/protocol/openid-connect/auth` + `/token` (with valid client-credentials token client) simulating morning spike; thresholds: `http_req_duration{kind:token}` `p(95)<1500`, `unexpected_5xx == 0`, confirms `429` shedding carries `Retry-After` when burst exceeds `login_zone`.
    - `02-api-jwt-and-kid-storm.js`: Dual scenarios running in parallel — Scenario A: steady valid RS256 Bearer requests to `https://crm.sso.local/api/customers` (`p(95)<250ms`, `rate(200) >= 0.99`); Scenario B: attacker VUs sending 500+ unique random unknown-`kid` JWTs (`rate(401) == 1.0`, `0` 5xx).
    - `03-quota-isolation-and-refresh-storm.js`: Scenario A floods `https://login.sso.local/realms/cty-b/protocol/openid-connect/auth` above `login_zone` limit (asserts `429` count > 0); Scenario B concurrently requests `https://login.sso.local/realms/cty-b/protocol/openid-connect/certs` (`jwks_zone`) & `/token` (`refresh_zone`) at normal cadence and asserts `rate(200) >= 0.98` (proving separated quota zones prevent noisy-neighbor starvation!).
    - `04-hrm-bulk-storm.js`: Sends burst of HMAC-signed `USER_UPDATED` / `USER_CREATED` HRM events to `https://admin.sso.local/api/v1/hrm/identity-events` (respecting `429` + `Retry-After` backoff); asserts `unexpected_5xx == 0` and records total accepted events for post-run outbox convergence verification.

- [ ] **Step 3: Write & run `infra/docker/tests/verify-phase4-load-failover.ps1`**
  - Accepts `-Profile smoke|full` (default `smoke`, ~2–3 minutes total).
  - Runs L1–L4 via `docker run --rm --network docker_sso-edge -v d:\Projects\SSO\infra\load\k6:/scripts:ro ... grafana/k6:0.55.0 run /scripts/...`:
    - Before/after L2: inspects Keycloak Prometheus metric `/metrics` (or `demo-crm` JWKS counter) to prove JWKS fetches did NOT spike during the 500+ unknown-`kid` attack storm.
    - After L4: polls `event_deliveries` and `sso.lifecycle.dlq` confirming 100% `ACKED` convergence and `0` DLQ.
  - Runs **4 Live Chaos & Failover Drills** (each measuring elapsed RTO & verifying RPO = 0):
    - **F1 — Keycloak Outage & Stale Window (H21):** Warm `demo-crm` JWKS cache -> `docker pause sso-keycloak` -> assert existing valid RS256 JWT STILL succeeds (`200 OK`) on `demo-crm` during outage -> `docker unpause sso-keycloak` -> measure recovery time to `/health/ready` UP (`RTO < 15s`) -> assert fresh token issuance succeeds!
    - **F2 — RabbitMQ Restart Mid-Flight & Zero-Loss Convergence (H20):** Start live QSystem pilot -> restart `sso-rabbitmq` while emitting HRM `USER_DISABLED` -> assert `management-api` persists outbox safely, `sso-worker` relays after RabbitMQ returns, and BOTH `demo-crm` and `QSystem` auto-reconnect and converge to `ACKED` + immediate `403` (`RPO = 0`, `DLQ = 0`)!
    - **F3 — `sso-worker` Kill & Crash Recovery:** `docker kill sso-worker` -> emit HRM `USER_ENABLED` -> assert outbox row stays `PENDING` -> `docker start sso-worker` -> wait healthy -> assert outbox & `event_deliveries` converge to 100% `ACKED` with zero duplicate processing!
    - **F4 — Zero-Downtime Live RSA Key Rotation (H21):** Via Keycloak Admin REST API on `cty-b`, create a new `rsa-generated` key provider with higher `priority` (e.g., `200`) -> mint a token signed with new `kid2` -> verify BOTH `demo-crm` and `QSystem` automatically refresh JWKS and return `200` (zero restart!) -> verify old `kid1` still works while passive -> disable old key component (`enabled=false`) -> verify old `kid1` token is rejected (`401`) after cache/cooldown -> in `finally`, re-enable original key and delete temporary rotated key so `cty-b` returns to clean baseline!
  - Run: `powershell -ExecutionPolicy Bypass -File infra/docker/tests/verify-phase4-load-failover.ps1 -Profile smoke`
  - Expected: `=== ALL PHASE 4 LOAD & FAILOVER DRILLS PASSED ===` with printed SLO/RTO/RPO table (exit code `0`).

- [ ] **Step 4: Commit Task 4**
  - `git commit -m "test(phase4): add k6 overload suite, JVM concurrency stress tests, and live chaos/failover drills"`

---

### Task 5: Production Kubernetes / Helm HA 3-Node Chart & Zero-Trust NetworkPolicies

**Files:**
- Create: `infra/k8s/helm/enterprise-sso/Chart.yaml`
- Create: `infra/k8s/helm/enterprise-sso/values.yaml`
- Create: `infra/k8s/helm/enterprise-sso/values-prod-ha.yaml`
- Create: `infra/k8s/helm/enterprise-sso/templates/_helpers.tpl`
- Create: `infra/k8s/helm/enterprise-sso/templates/serviceaccounts.yaml`
- Create: `infra/k8s/helm/enterprise-sso/templates/keycloak.yaml` (3-node HA Deployment, Service, Headless Service, PDB `minAvailable: 2`, HPA, `KC_CACHE=ispn` + `jdbc-ping`, non-root `securityContext`, startup/readiness/liveness on `:9000`, `topologySpreadConstraints`)
- Create: `infra/k8s/helm/enterprise-sso/templates/management-api.yaml` (2+ replicas, `SPRING_PROFILES_ACTIVE=prod`, PDB, HPA, Vault AppRole/ExternalSecret refs, Prometheus annotations)
- Create: `infra/k8s/helm/enterprise-sso/templates/sso-worker.yaml` (2+ replicas, PDB, ZERO Vault/Keycloak env vars, dedicated `sso-worker` ServiceAccount)
- Create: `infra/k8s/helm/enterprise-sso/templates/admin-portal.yaml` (2+ replicas, PDB)
- Create: `infra/k8s/helm/enterprise-sso/templates/ingress.yaml` (NGINX Ingress with separated rate-limit annotations for `login`, `refresh`, `jwks`, `admin`, `hrm`, HSTS, `proxy-body-size: 1m`, blocking `/actuator/prometheus`)
- Create: `infra/k8s/helm/enterprise-sso/templates/networkpolicies.yaml` (Zero-Trust default-deny + explicit allowlists; `sso-worker` egress explicitly denies `169.254.169.254/32`, `vault`, and `keycloak`)
- Create: `infra/k8s/helm/enterprise-sso/templates/external-secrets.yaml` (Vault `SecretStore` + `ExternalSecret` templates for Keycloak, Management API, and Pilot Apps — NEVER for `sso-worker` Vault/KC admin secrets)
- Create: `infra/k8s/helm/enterprise-sso/templates/prometheus-rules.yaml` (`PrometheusRule` CRD wrapping the 14 Phase 4 alert rules)
- Create: `infra/k8s/dependencies/postgres-cnpg-cluster.yaml` (CloudNativePG 3-instance HA cluster with WAL PITR archiving & 4 isolated databases)
- Create: `infra/k8s/dependencies/rabbitmq-cluster.yaml` (3-node RabbitMQ Cluster Operator with quorum queue defaults)
- Create: `infra/k8s/dependencies/redis-sentinel.yaml` (Redis HA Sentinel reference)
- Create: `infra/k8s/dependencies/vault-ha-raft.yaml` (HashiCorp Vault 3-node Raft HA + Kubernetes auth role reference)
- Create: `infra/k8s/tests/verify-helm-ha.ps1`

**Interfaces:**
- Consumes: `infra/observability/prometheus-alerts.yaml` (kept in sync with `templates/prometheus-rules.yaml`), container env var contracts from `infra/docker/docker-compose.yml`.
- Produces: Strictly linted, template-verified Helm v3 chart (`infra/k8s/helm/enterprise-sso`) + `verify-helm-ha.ps1`.

- [ ] **Step 1: Author the Helm v3 chart & HA dependency manifests**
  - Follow Kubernetes hardening best practices on every Deployment: `runAsNonRoot: true`, `allowPrivilegeEscalation: false`, `capabilities: { drop: ["ALL"] }`, explicit `resources.requests` & `limits`, `topologySpreadConstraints` across `topology.kubernetes.io/zone`, `automountServiceAccountToken: false` (except where ExternalSecrets/DNS_PING needs it).
  - Ensure `values-prod-ha.yaml` pins:
    - `keycloak.replicas: 3`, `keycloak.pdb.minAvailable: 2`, `keycloak.cacheStack: jdbc-ping`
    - `managementApi.replicas: 2`, `managementApi.springProfile: prod`, `managementApi.autoApproveEnabled: false`
    - `ssoWorker.replicas: 2` (ZERO Vault/Keycloak keys in `values.yaml` or rendered manifest)
    - `adminPortal.replicas: 2`
    - `networkPolicies.enabled: true`, `networkPolicies.blockMetadataCidr: "169.254.169.254/32"`
    - `observability.prometheusRules.enabled: true`

- [ ] **Step 2: Create & run `infra/k8s/tests/verify-helm-ha.ps1`**
  - Uses `docker run --rm -v d:\Projects\SSO\infra\k8s:/k8s:ro alpine/helm:3.17.0`:
    1. `helm lint --strict /k8s/helm/enterprise-sso` (default values) -> exit `0`
    2. `helm lint --strict /k8s/helm/enterprise-sso -f /k8s/helm/enterprise-sso/values-prod-ha.yaml` -> exit `0`
    3. `helm template enterprise-sso /k8s/helm/enterprise-sso -f /k8s/helm/enterprise-sso/values-prod-ha.yaml` -> parse rendered multi-doc YAML and assert:
       - Keycloak Deployment has `replicas: 3`, `KC_CACHE=ispn`, `KC_HEALTH_ENABLED=true`, `KC_METRICS_ENABLED=true`, `PDB minAvailable: 2`
       - `management-api` Deployment has `SPRING_PROFILES_ACTIVE=prod` and `SSO_AUTO_APPROVE_ENABLED=false`
       - `sso-worker` Deployment contains **ZERO** references to `VAULT`, `KEYCLOAK`, `ADMIN_SECRET`, or `TOKEN`
       - `NetworkPolicy` for `sso-worker` exists and excludes `169.254.169.254/32` and does NOT allow egress to `vault` or `keycloak`
       - Every Deployment pod template enforces `runAsNonRoot: true` and `allowPrivilegeEscalation: false`
       - Ingress defines separated rate-limit rules for `login`, `refresh`, `jwks`, `admin`
       - Dependency YAML files (`postgres-cnpg-cluster.yaml`, `rabbitmq-cluster.yaml`, `redis-sentinel.yaml`, `vault-ha-raft.yaml`) all parse as valid YAML with `3` instances/replicas.
  - Run: `powershell -ExecutionPolicy Bypass -File infra/k8s/tests/verify-helm-ha.ps1`
  - Expected: `=== ALL PHASE 4 K8S/HELM HA CHECKS PASSED ===` (exit code `0`).

- [ ] **Step 3: Commit Task 5**
  - `git commit -m "feat(phase4): add 3-node HA Kubernetes/Helm chart, Zero-Trust NetworkPolicies, and HA dependency manifests"`

---

### Task 6: Operational Runbooks & Master Phase 4 Acceptance Gate (`verify-phase4.ps1`)

**Files:**
- Create: `docs/runbooks/01-key-rotation.md`
- Create: `docs/runbooks/02-dlq-and-outbox-recovery.md`
- Create: `docs/runbooks/03-ha-failover-and-pitr.md`
- Create: `docs/runbooks/04-security-incident-response.md`
- Create: `infra/docker/tests/verify-phase4.ps1`

**Interfaces:**
- Consumes: `verify-helm-ha.ps1`, `verify-phase4-security.ps1`, `verify-phase4-load-failover.ps1`, `verify-phase1.ps1`, `verify-phase2.ps1`, `verify-phase3.ps1`, `infra/observability/prometheus-alerts.yaml`.
- Produces: 4 production-ready runbooks matching our exact endpoints/metrics/scripts + unified `verify-phase4.ps1` command that proves the entire platform (Phases 1–4) passes end-to-end.

- [ ] **Step 1: Author the 4 operational runbooks (`docs/runbooks/`)**
  - Each runbook MUST include: Trigger/Alert Name (matching `prometheus-alerts.yaml`), Pre-Checks, Exact Step-by-Step Commands (Admin Portal / Keycloak Admin API / Vault / RabbitMQ / `kubectl` / PostgreSQL), Rollback Procedure, Verification Criteria, and Escalation/Audit Notes:
    1. `01-key-rotation.md`: Routine 90-day RSA/ES256 key rotation (Add Active priority 200 -> wait 2× Access Token TTL + JWKS TTL -> Passive -> Disable -> Delete) & Emergency compromised-key rotation (immediate disable + global session revoke + force app JWKS refresh).
    2. `02-dlq-and-outbox-recovery.md`: Triage `sso.lifecycle.dlq`, `event_deliveries` stuck `PENDING`, `PENDING_RECONCILE` Keycloak operations, safe idempotent replay via Admin Portal / Management API, preventing poison-pill loops.
    3. `03-ha-failover-and-pitr.md`: Single-cluster HA 3-node failover playbooks (Keycloak pod loss, CloudNativePG primary failover & WAL PITR restore, RabbitMQ quorum node loss, Redis outage fail-closed recovery, Vault unseal/standby promotion) with target RTO/RPO table and explicit note from Spec §2 that Active-Active Multi-Site DR is out of scope without latency/replication validation.
    4. `04-security-incident-response.md`: Incident playbooks for Brute-Force / Credential Stuffing (`BruteForceOrRateLimitSpike`), Unknown-`kid` DoS (`JwtUnknownKidAttackStorm`), SSRF Probe Alert (`SsrfProbeAttemptsDetected`), Leaked Client Secret / Refresh Token Replay, Emergency Global Logout & Tenant Decommission Freeze, and `master` realm Break-Glass access + mandatory post-incident secret rotation.

- [ ] **Step 2: Create `infra/docker/tests/verify-phase4.ps1`**
  - Orchestrates and verifies every Phase 4 & regression gate in order:
    1. Runbook completeness & cross-reference check (all 4 files exist and reference real alert names from `prometheus-alerts.yaml`).
    2. `promtool check rules` on `infra/observability/prometheus-alerts.yaml` + Grafana JSON parse.
    3. `infra/k8s/tests/verify-helm-ha.ps1` (Helm strict lint + HA/Zero-Trust assertions).
    4. Full Java & Frontend tests (`.\mvnw.cmd test`, `keycloak-theme`, `admin-portal`).
    5. `infra/docker/tests/verify-phase4-security.ps1` (live attack & penetration matrix A1–A5).
    6. `infra/docker/tests/verify-phase4-load-failover.ps1 -Profile smoke` (live k6 overload L1–L4 + chaos/failover drills F1–F4).
    7. Full regression verification: `verify-phase1.ps1`, `verify-phase2.ps1`, `verify-phase3.ps1`.
  - Prints a consolidated Phase 4 scorecard (Unit/Adversarial/Stress + Helm HA + Security A1–A5 + Load L1–L4 + Chaos F1–F4 + Phase 1–3 Regression) and exits `0` only if every single gate passes.

- [ ] **Step 3: Run `verify-phase4.ps1` end-to-end and verify 100% green**
  - Run: `powershell -ExecutionPolicy Bypass -File infra/docker/tests/verify-phase4.ps1`
  - Expected: Exit code `0`, `=== ALL PHASE 4 HARDENING, SECURITY, LOAD, FAILOVER & REGRESSION CHECKS PASSED ===`.

- [ ] **Step 4: Commit Task 6**
  - `git commit -m "docs(phase4): add operational runbooks and unified Phase 4 acceptance gate"`

---

## Acceptance Mapping to Proposal v2.3 (pp. 67–68)

| Matrix / Requirement | Covered By |
|---|---|
| **H02, H03, H09** (IDOR, SoD, Step-Up, 409, Bulk Import, Prod Guard) | Task 1 (`HrmBulkThrottleGuard`, 413 cap) + Task 3 (`GovernanceAndHrmAttackTest`, `verify-phase4-security.ps1` A3) |
| **H04–H06, H10** (SSRF, Redirect, SNI, `APP_DETACHED` vs `TENANT_ENABLED`) | Task 1 (`V2__add_app_detached_column.sql`) + Task 3 (`SsrfAttackVectorsTest`, `verify-phase4-security.ps1` A3/A4) |
| **H11–H14, H18–H19** (Brute-force, Neutral Reset, Password Grant block, RT replay, Single-flight/Jitter/CB, BCL forgery/replay) | Task 1 (`SingleFlightRefreshCoordinator` half-open gate) + Task 3 (A2) + Task 4 (`OverloadConcurrencyStressTest`) |
| **H16–H17** (JWT crypto attacks, `alg=none`, `HS256`, `jku`, `aud`/`iss`, `logout+jwt`, ABAC bounds, fail-closed) | Task 1 (`OfflineJwtValidator` JWK `alg`, `demo-crm` validation) + Task 3 (`SecurityAttackVectorsTest`, A1, A5) |
| **H20** (RabbitMQ restart, `sso-worker` crash, bulk HRM convergence, DLQ = 0) | Task 4 (`04-hrm-bulk-storm.js`, Chaos F2 & F3) + Task 6 (`02-dlq-and-outbox-recovery.md`) |
| **H21–H22** (Live Key Rotation, Unknown-`kid` Storm, JWKS Stale Window, Login Spike, Separated Quota Zones, 3-Node HA K8s, RTO/RPO, Prometheus/Grafana Alerts) | Task 2 (Nginx zones + Observability) + Task 4 (`01/02/03` k6 + Chaos F1 & F4) + Task 5 (Helm 3-node HA + NetworkPolicies) + Task 6 (Runbooks 01/03/04) |
