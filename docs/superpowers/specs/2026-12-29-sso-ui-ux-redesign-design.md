# QTS SSO — Full-Stack UI/UX Redesign & Clean Architecture Specification

**Date:** 2026-12-29
**Status:** Proposed — Pending User Approval
**Source Audit:** `QTS-SSO-UI-UX.pdf` (27-page UI/UX Audit covering 42 screens `A01–A32`, `B01–B09`)
**Scope:** `services/management-api`, `frontend/admin-portal`, `frontend/keycloak-theme`
**Design System:** Apple Enterprise Craft + Subtle Vibrancy (Apple Design / iOS HIG adapted for QTS Enterprise Security)
**Engineering Standards:** Clean Layered Architecture, Clean Code, Strict TDD (Red → Green → Refactor), Ethical Hooked-UX Facilitator Flows

---

## 1. Goals & Settled Product Decisions

All 10 product, architecture, and UX branches have been settled with the stakeholder:

1. **Information Architecture (`Q1-B`, `Q6`, `Q7`):**
   - **Global Admin Sidebar (3 groups):**
     - *Vận hành:* `Tổng quan` (`#/dashboard`), `Phê duyệt` (`#/approvals`)
     - *Quản lý:* `Đơn vị` (`#/tenants`), `Nhân sự và tài khoản` (`#/users`), `Ứng dụng kết nối` (`#/apps`)
     - *Giám sát & Cá nhân:* `Đồng bộ` (`#/sync`), `Nhật ký hoạt động` (`#/audit`), `Bảo mật cá nhân` (`#/security`)
   - **Unit Detail (`#/tenants/:tenantId/:tab`):** Clicking `"Quản lý"` on any unit opens a dedicated Unit Detail view with a sticky scope bar and 4 Apple HIG segmented tabs:
     1. `overview` — **Tổng quan & Chủ doanh nghiệp** (plan status, active/total seat breakdown, Company Owner card with explicit invite vs replace workflow, active apps shortcut)
     2. `packages` — **Gói phần mềm & Thương mại** (active apps sorted BEFORE inactive apps, unit-scope Permission Inspector Sheet trigger, Commercial Profile without duplicate logo/color fields, multi-app App Admin delegation)
     3. `branding` — **Thương hiệu & Bảo mật MFA** (2 independent cards/forms: Branding Logo+Color with live preview & contrast badge; MFA Policy with human-readable re-auth impact instead of raw `"LoA 2"`)
     4. `integrations` — **Đồng bộ HRM & Silo** (HRM config with minutes/seconds readout, Silo config, connection test, entitlement push with unsaved-changes guard, and **isolated HMAC Key Rotation** panel with explicit confirmation)
   - **Company Owner / Tenant Admin Sidebar (`COMPANY_OWNER` / `TENANT_ADMIN`):** `Ứng dụng của tôi` (`#/launcher`), `Đơn vị của tôi` (`#/tenants/:myTenantId/overview` — hiding global-only Commercial/Silo tabs), `Nhân sự và tài khoản` (`#/users`), `Phê duyệt` (`#/approvals`), `Bảo mật cá nhân` (`#/security`).
   - **Employee / App Admin Sidebar:** `Ứng dụng của tôi` (`#/launcher`), `Bảo mật cá nhân` (`#/security`).
   - **Backward Compatibility:** Legacy `#/governance` automatically redirects to the user's selected/first unit detail (`#/tenants/:tenantId/packages`).
   - **Unified People & Accounts (`#/users`):** Consolidates the previously duplicated `UsersPage` table and `GovernancePage` HRM/employee table into one screen with search (name/email/code), unit filter (global admin), source filter (`Đồng bộ từ HRM` / `Tạo tại SSO`), status filter (`Đang hoạt động` / `Đã khóa`), Vietnamese role/grant summary (`Giám đốc · 8 phân hệ · 25 chức năng`), primary **`Phân quyền`** button (opens Personal Permission Inspector Sheet), and **`•••` ActionMenu** (Đặt mật khẩu tạm, Sửa hồ sơ nội bộ, Khóa/Mở đăng nhập, Buộc đăng xuất, Yêu cầu xóa 4 mắt — filtered by current account state).

2. **4-Eyes Approval Safety & Requester Withdraw (`Q2-A`, `Q8`):**
   - Add `ApprovalStatus.WITHDRAWN` (no DB migration required; `approval_requests.status` is `VARCHAR(32)` without CHECK constraint).
   - **Approve (2nd admin):** Enforces Step-up MFA (`LoA 2`), SoD (`approver != requester`), and a final impact confirmation dialog naming the exact affected person/unit (`"Phê duyệt yêu cầu xóa"`).
   - **Reject (2nd admin):** Enforces SoD (`approver != requester`) AND requires a **non-blank reason** (both backend validation and UI form validation).
   - **Withdraw (requester only):** New endpoint `POST /api/v1/admin/approvals/{id}/withdraw` allowing the original requester to cancel their own `PENDING` request without re-triggering Step-up MFA (canceling performs no destructive mutation), optional reason, audited as `WITHDRAWN`.
   - **Role-Differentiated UI:** Both Dashboard and Approvals split **`Cần tôi duyệt`** vs **`Tôi đã gửi`**. Requesters never see Approve/Reject buttons; they see `"Chờ quản trị viên khác duyệt"`, `"Tài khoản chưa bị xóa"`, progress details, and `"Rút yêu cầu"`. Approvers see `"Đến lượt bạn xem xét"`, human-readable target summary (`Họ tên · Mã · Email · Đơn vị`), requester name, impact notice, `"Từ chối"` (requires reason), and `"Xem tác động và quyết định"`.

3. **Slide-Over Permission Inspector Sheet (`Q3-A`):**
   - Full-height right slide-over sheet on desktop (`min(44rem, 92vw)`), full-screen modal sheet on mobile (`< 640px`), replacing clipped scrollable modals for both **Unit Package Entitlements** and **Personal App Grants**.
   - Visually unmistakable sticky scope header:
     - Unit scope: Blue accent band + badge **`QUYỀN TOÀN ĐƠN VỊ · <Tên đơn vị>`** + app name.
     - Personal scope: Neutral/slate accent band + badge **`QUYỀN CÁ NHÂN · <Họ tên> (<Mã>) · <Đơn vị>`** + app selector + role selector.
   - Search filter + `"Chỉ xem thay đổi"` toggle + collapsible module groups with indeterminate state & count (`6/7 đã chọn`).
   - Dirty-state protection when switching apps or attempting to close (`Esc` / backdrop / close button).
   - **Sticky Pre-Save Review Footer:** Displays exact added/removed modules & features count + affected user impact (`"Thêm 2 chức năng · Bỏ 1 phân hệ · Ảnh hưởng 1 người"` or for unit scope: count/preview of active users currently holding removed permissions) before final Save confirmation.

4. **HR Source of Truth (`Q4-A`):**
   - Keep local SSO account creation renamed to **`"Thêm tài khoản nội bộ"`** (with Vietnamese field order: `Họ và tên đệm` BEFORE `Tên`, and explicit radio toggle: `"Gửi email kích hoạt"` vs `"Đặt mật khẩu tạm"`).
   - Mark every user with a neutral source badge (`Đồng bộ từ HRM` vs `Tạo tại SSO`) — reserving semantic colors (green/amber/red) strictly for operational status (`Đang hoạt động`, `Chờ đổi mật khẩu`, `Đã khóa`).
   - Clearly explain on HRM-synced rows that profile attributes are managed in QSystem HRM, while deletion/locking here applies to the SSO login account.

5. **Visual System — Apple Enterprise Craft + Subtle Vibrancy (`Q9 A + touch of B`):**
   - Keep QTS signature blue (`#1D4ED8` light / `#3B82F6`–`#60A5FA` dark), verified WCAG 2.2 AA (`≥ 4.5:1` normal text, `≥ 3:1` large text & UI controls) across default, hover, focus, and disabled states in BOTH Light and Dark modes.
   - Fix Dark Mode P0 failure completely:
     - Dedicated `--surface-control` (`#FFFFFF` light / `#1E293B` dark) paired with `--text-control` (`#0F172A` light / `#E2E8F0` dark → **11.87:1** contrast) for `.wm-btn-secondary` and `.ws-rail-btn`.
     - Dark sidebar unselected nav text `#CBD5E1` on `#0F172A` (**12.02:1** contrast) and crisp hairline borders (`rgba(148, 163, 184, 0.16)`).
     - **Zero theme-switch flash:** Apply a temporary `.theme-switching` class (disabling transitions for 1 animation frame) during theme toggle so `color` and `background-color` never desync mid-transition!
   - Subtle vibrancy (`backdrop-filter: blur(18px) saturate(165%)`) applied selectively to persistent navigation chrome: desktop sidebar rail, sticky unit scope header, Inspector Sheet header/backdrop, mobile top bar, and mobile bottom tab bar — with opaque high-contrast fallbacks in `@media (prefers-reduced-transparency: reduce), (prefers-contrast: more)` placed **after** theme variable blocks.
   - Wide-screen workspace expansion (`max-w-[1400px]` for table-heavy screens like Users, Apps, Sync, Audit) instead of cramping tables into `1080px`.
   - Optical typography (`Be Vietnam Pro` + `tabular-nums`), 36–40px desktop / 44px touch targets, tactile pointer-down micro-scale (`0.98`), interruptible spring/ease-out sheet motion honoring `@media (prefers-reduced-motion: reduce)`.

6. **Rollout & Verification (`Q5-A`, `Q10`):**
   - Execute cleanly in 3 sequential TDD waves on a dedicated git branch (using an isolated worktree), verify every automated test suite + live browser rendering (Light/Dark × Desktop/Mobile), then perform 1 unified production deploy to `192.168.1.101`.

---

## 2. Clean Layered Architecture

### 2.1 Backend (`services/management-api`)

Controllers stay thin (HTTP mapping + validation only); domain rules, projections, and localization live in testable service/presenter classes:

| Area | Files to Create / Modify | Key Responsibilities & Contracts |
|---|---|---|
| **Approvals & Dashboard (`P0`)** | `governance/ApprovalStatus.java`<br>`governance/ApprovalService.java`<br>`governance/ApprovalSummaryEnricher.java` *(new)*<br>`governance/ApprovalController.java`<br>`audit/AuditAndOutboxController.java` | - Add `ApprovalStatus.WITHDRAWN`.<br>- Add `ApprovalService.withdraw(UUID id, AdminPrincipal requester, long expectedVersion, String reason)`: verifies `requester == originalRequester`, status `PENDING`, optimistic lock `expectedVersion`; does **not** require Step-up MFA; records `WITHDRAWN` audit.<br>- Update `ApprovalService.reject(...)`: require non-blank `reason` (`IllegalArgumentException` → HTTP 400).<br>- `ApprovalSummaryEnricher`: enriches `ApprovalRequestResponse` with `targetDisplayName`, `targetEmail`, `targetEmployeeCode`, `tenantSlug`, `tenantDisplayName`, `requesterDisplayName`, `approverDisplayName`, `actionImpactSummary`, `canApprove`, `canReject`, `canWithdraw`, `isSelfRequest`.<br>- Update `DashboardSummaryResponse`: add `pendingApprovalsForMe`, `pendingApprovalsSubmittedByMe`, `oldestPendingApprovalAt`, `checkedAt`. |
| **Public Trust Center (`P0`)** | `security/TrustStatusPresenter.java` *(new)*<br>`security/PublicTrustAndSecurityController.java` | - Replace wrong **`RFC 8962 Back-Channel Logout`** with **`OpenID Connect Back-Channel Logout 1.0`** (`specUrl`: `https://openid.net/specs/openid-connect-backchannel-1_0.html`).<br>- Support `?lang=vi\|en` (default `vi`) returning localized service names/details, user-impact groups (`SIGN_IN`, `AUTHENTICATION`, `SYNC`), and all 6 security control cards in natural Vietnamese or English.<br>- Separate SLA target (`99.9%`) from live probe state cleanly. |
| **Personal Security Center (`P1`)** | `security/SessionContextService.java`<br>`security/PublicTrustAndSecurityController.java` | - Extract OIDC `sid` claim from `OidcUser` / `Jwt` in `SessionContextService` (`currentSessionId`).<br>- Return `currentSessionId` + `current` boolean on each `ActiveSessionView` + structured `scoreBreakdown` criteria (`hasPasskey`, `hasTotp`, `healthySessionCount`).<br>- Add `POST /api/v1/auth/security/sessions/revoke-others` revoking every session EXCEPT `currentSessionId`, while keeping `revoke-all` for full sign-out. |
| **Audit & Outbox (`P1`)** | `audit/AuditAndOutboxController.java` | - Extend `GET /api/v1/admin/audit-logs` with optional query params: `source` (`ALL` \| `MANUAL` \| `AUTOMATED`), `outcome`, `action`, `q` (search actor/target/operationId), `from`, `to` (matching `exportAuditLogs` filters so export and table stay 100% aligned!).<br>- Return `totalCount` / enriched `actorDisplayName` & `tenantSlug` on `AuditLogResponse` and `targetAppName` on `OutboxDeliveryView` so the UI never displays duplicate `"Đã xác nhận (1)"` badges. |
| **Isolated HMAC Rotation (`P0`)** | `hrm/HrmAdminController.java`<br>`hrm/TenantHrmConfigService.java`<br>`silo/SiloDeploymentController.java`<br>`silo/SiloDeploymentService.java` | - Add `POST /api/v1/admin/hrm/configs/{tenantId}/rotate-secret` and `POST /api/v1/admin/tenants/{tenantId}/silo/rotate-secret` (dedicated endpoints audited separately as `HRM_HMAC_ROTATE` / `SILO_HMAC_ROTATE`).<br>- Keep config save endpoints non-rotational by default (`rotateHmacSecret` ignored/false on standard config save UI). |

### 2.2 Frontend (`frontend/admin-portal`)

Decompose the 4 oversized files (`GovernancePage.tsx` 2,322L, `TenantsPage.tsx` 1,366L, `App.tsx` 1,297L, `UsersPage.tsx` 873L) into a clean 3-layer feature architecture:

```text
frontend/admin-portal/src/
├── domain/                       # Pure, framework-free TypeScript modules (TDD first!)
│   ├── navigation.ts             # Hash route parser (#/tenants/:id/:tab, #/sync, #/audit, legacy #/governance redirect) + role-aware nav builder
│   ├── approvals.ts              # Splits needsMyApproval vs submittedByMe, computes viewer permissions & human summaries
│   ├── permissions.ts            # Unit vs Personal diff calculator, affected user counter, module group progress (6/7), dirty detection
│   ├── audit.ts                  # Collapses consecutive identical automated HRM sync runs (never merging failures!), UTC+7 & dd/mm/yyyy formatters, Vietnamese action/status labels
│   ├── security.ts               # Current session resolver (by sid), Web Push dual-state model, security score criteria breakdown
│   └── themeTokens.ts            # Light/Dark token contract + WCAG 2.2 AA contrast verification helpers
├── components/ui/                # Apple HIG reusable primitives
│   ├── InspectorSheet.tsx        # Slide-over right sheet (desktop) / full-screen sheet (mobile), sticky header/footer, dirty-close guard, Esc/focus management
│   ├── SegmentedControl.tsx      # macOS/iOS segmented tab bar with crisp pill selection
│   ├── ActionMenu.tsx            # Accessible "•••" popover menu separating safe vs danger actions
│   ├── ScopeBanner.tsx           # Sticky unit / identity context bar
│   ├── StatusBadge.tsx           # Distinct neutral source badges vs semantic status pills
│   └── QuickHelpDialog.tsx       # Task-based help modal (removes meta copy from A09)
├── features/
│   ├── auth/                     # Refined A01 Discovery/Sign-in card ("Nhập email công việc hoặc mã đơn vị", verified unit CTA, "Quên đơn vị này" vs "Xóa nội dung", dedicated "Đăng nhập quản trị trung tâm" link)
│   ├── dashboard/                # Prioritized "Công việc của bạn" (Cần tôi duyệt / Tôi đã gửi), collapsed 3/3 setup, compact health bar, clickable KPI tiles, "Cập nhật lúc HH:mm"
│   ├── approvals/                # Role-aware Pending & Decided views, Withdraw flow, mandatory Reject reason, final Approve impact dialog, smart empty states
│   ├── units/
│   │   ├── UnitsListPage.tsx     # Clean rows ("Quản lý" + "•••"), "Chưa bật" legal hold, honest Create Tenant modal (4-eyes notice), Edit modal with slug guidance
│   │   ├── UnitDetailPage.tsx    # Sticky unit context + 4-tab SegmentedControl
│   │   ├── UnitOverviewTab.tsx   # Seat breakdown ("2 đang hoạt động / 3 hồ sơ · Không giới hạn"), Owner card + explicit Invite vs Replace Owner modal
│   │   ├── UnitPackagesTab.tsx   # Enabled apps first, opens Unit Permission Inspector Sheet, Commercial Profile (unlimited toggle, dd/mm/yyyy + grace end preview, NO logo/color duplication), App Admin delegation
│   │   ├── UnitBrandingMfaTab.tsx# 2 separate cards/forms: Branding (logo, color, live preview, measured contrast pair) + MFA Policy (clear who-must-reauth copy)
│   │   └── UnitIntegrationsTab.tsx# HRM config (minutes/seconds readout), Silo config (clean primary CTA hierarchy, "Hoạt động tốt"), unsaved-changes guard on Push, isolated HMAC Key Rotation card + confirmation
│   ├── permissions/
│   │   └── PermissionInspectorSheet.tsx # Shared Inspector engine with unmistakable Unit vs Personal scope headers, search, "Chỉ xem thay đổi", collapsible module groups, sticky Review footer
│   ├── people/
│   │   └── PeoplePage.tsx        # Unified Users + Governance employees, search/unit/source/status filters, neutral source badges, Vietnamese grant summary, primary "Phân quyền" + "•••" menu, Add Internal Account modal ("Họ và tên đệm" before "Tên", radio Activation Email vs Temp Password), Temp Password reset modal
│   ├── apps/                     # AppsPage refactored: Unit + Environment before Client ID, never label IP as "Tên miền", status pill instead of disabled "Đã bàn giao", isolated "Ngắt kết nối", explicit Unit/Env in Register + per-line URL validation, CIDR before/after diff + 4-eyes notice in IP Change
│   ├── observability/
│   │   ├── SyncPage.tsx          # Dedicated #/sync: Change type + Unit before UUID, app-named delivery badges (no duplicate "Đã xác nhận (1)"), hide zero-count yellow pending pill, clear empty action column
│   │   └── AuditLogPage.tsx      # Dedicated #/audit: Collapsed automated HRM runs (expandable, failures never merged), server-backed filters (Manual/Auto, outcome, action, time range, search), UTC+7 + detail drawer with raw UTC & copyable UUID/correlationId, sticky headers, 25/50 page size, honest filtered vs all export
│   ├── security/                 # SecurityCenterPage: Backend sid-verified "Phiên hiện tại", split "Đăng xuất các phiên khác" vs "Đăng xuất tất cả", unique aria-labels, dual Web Push state (Browser Permission vs Device Subscription), explicit security score criteria, single Account Console link
│   └── trust/                    # TrustStatusPage: Operational verdict hero ("Đăng nhập hoạt động bình thường" + UTC+7 + "Đăng nhập lại" & "Kiểm tra lại"), user-impact grouping, separate SLA vs live status, collapsible "Chi tiết kỹ thuật", localized VI/EN controls with OpenID Connect Back-Channel Logout 1.0, fixed narrow heading wrap
└── index.css                     # Paired Light/Dark semantic tokens, Apple Enterprise Craft + Subtle Vibrancy chrome, theme-switching anti-flash guard, reduced-transparency/contrast/motion fallbacks
```

### 2.3 Keycloak Theme (`frontend/keycloak-theme`)

| Page | Fixes Covered (`A03–A06`) |
|---|---|
| `Login.tsx` | - Enterprise realm (`qts`): Heading `"Đăng nhập vào QTS"` with inline `"Đổi đơn vị"` link right beside it; single-line `"Dùng passkey"` button (Windows Hello / Touch ID moved to subtle helper text); remove duplicate QTS Admin mention (keep 1 clean link at bottom); allow paste & password-manager autofill.<br>- Platform realm (`platform`): Heading `"Đăng nhập quản trị trung tâm"` inside the card; placeholder `"superadmin"`; bottom link `"Về đăng nhập đơn vị"`. |
| `LoginResetPassword.tsx` | - Preserve anti-enumeration neutral submission feedback; tighten/collapse AD/IT enterprise explanation into `"Tài khoản do công ty quản lý"`; state clearly where to check after submitting. |
| `Error.tsx` & `LoginPageExpired.tsx` | - Only claim `"Phiên đăng nhập đã hết hạn"` on confirmed expiry (`LoginPageExpired` or expired error code); otherwise `"Chưa thể đăng nhập"`; concise CTAs (`"Đăng nhập lại"` + `"Đổi đơn vị"`); collapsible support timestamp/reference detail. |

---

## 3. Complete Traceability Matrix to `QTS-SSO-UI-UX.pdf`

| Priority | Audit Finding | Wave | Target Component / API |
|---|---|---|---|
| **P0-1** | Dark mode contrast failure (`1.10:1` white secondary buttons, dim sidebar nav, theme-switch flash) | Wave 1 | `index.css`, `domain/themeTokens.ts`, `App.tsx` |
| **P0-2** | 4-eyes approval role confusion (requester sees active Reject, Dashboard mixes self-submitted, raw UUIDs, `USER_DELETE`/`SUBMITTED` ambiguity) | Wave 1 | `ApprovalService`, `ApprovalSummaryEnricher`, `AuditAndOutboxController`, `domain/approvals.ts`, `features/approvals/`, `features/dashboard/` |
| **P0-3** | Permission scope confusion & clipped modals (`A20` Unit vs `A22` Personal) | Wave 1 | `domain/permissions.ts`, `components/ui/InspectorSheet.tsx`, `features/permissions/PermissionInspectorSheet.tsx` |
| **P0-4** | Dangerous mixed controls (HMAC rotation inside HRM/Silo save, dual primary CTAs, raw `HEALTHY`, Company Owner invite vs replace ambiguity) | Wave 1 | `HrmAdminController`, `SiloDeploymentController`, `features/units/UnitIntegrationsTab.tsx`, `UnitOverviewTab.tsx` |
| **P0-5** | Public Trust page wrong `RFC 8962` citation, English descriptions in VI UI, hero hierarchy, narrow wrap | Wave 1 | `TrustStatusPresenter`, `PublicTrustAndSecurityController`, `features/trust/TrustStatusPage.tsx` |
| **P1-1** | 8,145px stacked Audit + Outbox, 82% HRM sync noise, duplicate delivery pills, `Chờ xử lý (0)`, raw UTC | Wave 2 | `AuditAndOutboxController`, `domain/audit.ts`, `features/observability/SyncPage.tsx`, `AuditLogPage.tsx` |
| **P1-2** | Navigation IA restructure (`Đơn vị` 4 tabs, `Đơn vị của tôi`, unified `Nhân sự và tài khoản`, wide `1400px` tables, mobile bottom bar priority) | Wave 2 | `domain/navigation.ts`, `App.tsx`, `features/units/`, `features/people/` |
| **P1-3** | Settings & tables de-cluttering (Split Branding vs MFA vs Commercial, Vietnamese name order, radio Activation vs Temp Password, Apps IP label & CIDR diff & 4-eyes notice, `•••` menus, Users search/filters) | Wave 2 | `features/units/UnitBrandingMfaTab.tsx`, `UnitPackagesTab.tsx`, `features/people/PeoplePage.tsx`, `features/apps/AppsPage.tsx` |
| **P1-4** | Personal Security Center (exact `sid` `"Phiên hiện tại"`, split revoke others vs all, unique `aria-label`, Web Push 2-state clarity, explicit score criteria, single Account link) | Wave 2 | `SessionContextService`, `PublicTrustAndSecurityController`, `domain/security.ts`, `features/security/SecurityCenterPage.tsx` |
| **P2-1** | Apple Enterprise Craft + Subtle Vibrancy polish across all screens, task-based Quick Help (`A09`), honest Create Tenant modal (`A11`) | Wave 3 | `index.css`, `components/ui/QuickHelpDialog.tsx`, `features/units/UnitsListPage.tsx` |
| **P2-2** | Login & Recovery clarity (`A01`, `A03–A06`) | Wave 3 | `features/auth/`, `frontend/keycloak-theme/src/login/pages/*` |

---

## 4. TDD Verification & Quality Gates

Every wave follows **RED → GREEN → REFACTOR** strictly (no production code without a failing test first):

1. **Backend Automated Suite (Docker Maven — `services/management-api`):**
   - `ApprovalWithdrawAndEnrichmentTest`: requester withdraw happy path, non-requester withdraw `403`, non-pending withdraw `409`, reject blank reason `400`, self-approve/self-reject `403`, enriched target/requester names & Dashboard `pendingApprovalsForMe` / `pendingApprovalsSubmittedByMe`.
   - `TrustStatusAndSecuritySessionTest`: `OpenID Connect Back-Channel Logout 1.0` present and `8962` absent across VI & EN; `currentSessionId` matches OIDC `sid`; `revoke-others` preserves current session while revoking all other sessions.
   - `AuditFilterAndHmacRotationTest`: `source=MANUAL|AUTOMATED`, `outcome`, `action`, `q`, `from`/`to` filtering matches export; dedicated HRM & Silo HMAC rotation endpoints rotate secrets independently of config saves.
   - Existing regression suites (`TemporaryPasswordLifecycleTest`, `GovernanceSecurityTest`, full `mvn test`).
2. **Frontend Automated Suite (Vitest — `frontend/admin-portal` & `frontend/keycloak-theme`):**
   - Pure domain unit tests (`domain/*.test.ts`): navigation routing + legacy `#/governance` redirect, approval classification, permission diff + affected-user count, audit run collapsing (never merging errors!), UTC+7 & `dd/mm/yyyy` formatting, WCAG 2.2 AA contrast ratio check (`>= 4.5:1`) on every Light and Dark token pair.
   - Component & integration tests: Approvals requester vs approver flows, Permission Inspector Sheet Unit vs Personal scope & Review footer, Unit Detail 4 tabs, Unified People page, Separated Sync & Audit pages, Trust Center, Security Center, A01 Login Discovery, and Keycloak Theme `Login`/`Error`/`LoginPageExpired`/`LoginResetPassword`.
3. **Final Visual & Runtime Gate (before deploying to `192.168.1.101`):**
   - Production builds pass cleanly (`npm run build` for `admin-portal` & `keycloak-theme`, `mvn package` / Docker build for `management-api`).
   - Full browser verification across **Light + Dark** and **Desktop (1440px) + Mobile (390px)** viewports confirming zero console errors, zero contrast regressions, zero layout clipping, and verified E2E flows.
