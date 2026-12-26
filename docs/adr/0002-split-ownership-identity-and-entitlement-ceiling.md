# 0002 — Split-Ownership Identity Sync and Adaptive Entitlement Ceiling

Status: accepted

Identity profiles (name, email, employee code, active status) sync bidirectionally between SSO Core HRM and QSystem QHRM using version-guarded last-write-wins through a single `IdentityLifecycle` module, whereas software entitlements, module/feature ceilings, App Admin assignments, MFA, and legal holds remain strictly one-way authoritative from the SSO control plane. Governance mode (`Single-App Owner Mode` vs `Multi-App Delegated Mode`) is derived dynamically from active entitled product count, automatically preserving the Company Owner as an inherited App Admin on the existing product during a 1-to-2+ transition so live operations never break.

## Considered Options

- **QSystem HRM strictly sole writer**: rejected because Enterprises purchasing companion apps without full QSystem still need Core HRM onboarding on the SSO Workspace Hub.
- **Immediate revocation of owner App Admin on 2nd app purchase**: rejected because it interrupts live operations before the Company Owner hands over administration.

## Consequences

- Every Silo enforces the Entitlement Ceiling both at API guards and in its Web navigation (`/registry/entitlements`), replacing raw `403` errors with routed Access Requests.
- Commercial guardrails (`seatLimit`, `expiresAt` with 7-day Grace Period → Read-Only, `allowedEmailDomains`) live at the same Entitlement and Identity seams.
