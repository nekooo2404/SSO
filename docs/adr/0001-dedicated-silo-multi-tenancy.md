# 0001 — Dedicated Silo Multi-Tenancy with Shared SSO Control Plane

Status: accepted

Each Enterprise receives a dedicated, isolated Silo for QSystem (own Postgres, Redis, RustFS, Meilisearch, API, Worker, Web, private Docker network, tenant-scoped DNS aliases, and per-tenant RabbitMQ queue) governed by a single multi-tenant Enterprise SSO control plane. We chose Dedicated Silos over shared-database logical tenancy to eliminate cross-enterprise data leakage, allow per-enterprise backup/restore and scaling, and let overlapping employee codes (e.g. `NV-DIR-001`) coexist safely without schema coupling.

## Consequences

- Cross-silo cryptographic isolation requires per-tenant Vault HMAC keys with zero fallback to a global key.
- Silo provisioning and reconciliation must eventually move from manual host shell scripts to a DB-leased `sso-worker` adapter so onboarding scales cleanly.
