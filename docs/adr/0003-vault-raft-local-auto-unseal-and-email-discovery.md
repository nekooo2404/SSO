# 0003 — Vault Raft with Local Auto-Unseal and Privacy-Preserving Email Discovery

Status: accepted

Production `sso-vault` migrates from dev in-memory mode to Raft persistent storage with AppRole authentication and secure local auto-unseal (`root:0400` host key plus offline recovery keys), and login routing uses Email Domain Discovery backed by `allowedEmailDomains` with a device-remembered Company ID fallback instead of a public tenant list. We chose local auto-unseal over manual 3-of-5 Shamir unseal because `qtsserver` runs on-premise and must self-recover automatically after power loss or reboot without manual SSH intervention, while Raft persistence guarantees zero secret loss across container restarts.

## Consequences

- `management-api` runs under the `prod` Spring profile so `GovernanceStartupGuard` is active in production.
- Public email domains (`@gmail.com`, `@outlook.com`) and ambiguous domains fall back to manual Company ID entry so B2B customer lists are never leaked.
- Each Tenant Realm is rendered from a `TenantRealmProfile` carrying the real public WebAuthn RP ID (`sso.qtsgroup.vn`), production SMTP credentials (platform default + optional per-tenant override), and Enterprise branding.
