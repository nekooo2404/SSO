# QTS SSO UI/UX Redesign & Clean Architecture Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task with strict TDD (Red → Green → Refactor). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Resolve all P0, P1, and P2 defects documented in the 27-page QTS SSO UI/UX Audit while redesigning the Admin Portal and Keycloak Login Theme in Apple Enterprise Craft + Subtle Vibrancy (Apple Design / iOS HIG) on a clean layered architecture.

**Architecture:** Three-layer clean separation across `services/management-api` (thin controllers, service-layer domain rules & presenters), `frontend/admin-portal` (pure framework-free `src/domain/` logic, reusable Apple HIG `src/components/ui/` primitives, focused feature modules under `src/features/`), and `frontend/keycloak-theme` (refined auth/recovery flows). Delivered in 3 sequential TDD waves (Wave 1 P0 → Wave 2 P1 → Wave 3 P2 + Keycloak) on branch `feat/sso-ui-ux-apple-redesign` before one unified production deploy.

**Tech Stack:** Java 21 / Spring Boot 3 (`management-api`, Docker Maven `maven:3.9-eclipse-temurin-21`), React 19 / TypeScript / Tailwind CSS v4 / Vitest (`admin-portal` & `keycloak-theme`).

**Spec:** `docs/superpowers/specs/2026-12-29-sso-ui-ux-redesign-design.md`

## Global Constraints
- **WCAG 2.2 AA Contrast:** Normal text `>= 4.5:1`, large text and UI controls `>= 3:1` in BOTH Light and Dark themes across default, hover, focus, and disabled states.
- **Zero Theme-Switch Flash:** Switching themes disables color/background transitions for 1 animation frame so text and control backgrounds never desync.
- **Accessibility Fallbacks:** `@media (prefers-reduced-transparency: reduce), (prefers-contrast: more)` MUST be placed AFTER theme variable blocks; `@media (prefers-reduced-motion: reduce)` MUST neutralize transforms/springs.
- **Vietnamese Copy & Formatting:** Primary UI in natural Vietnamese with accurate English fallback; timestamps in `UTC+7` (`Asia/Ho_Chi_Minh`) with raw UTC available in detail drawers; dates in `dd/mm/yyyy`; Vietnamese name field order (`Họ và tên đệm` before `Tên`); NEVER cite `RFC 8962` (MUST be `OpenID Connect Back-Channel Logout 1.0`).
- **TDD Discipline:** No production code before a failing test; keep pure domain logic independent of React/Spring delivery details; run full verification suites before claiming completion.
- **Production Safety:** Never recreate `sso-vault`; never overwrite `.backups/keycloak-*.json`; never commit secrets or `.env.deploy`.

## Review Focus
1. **Non-global Admin (`COMPANY_OWNER` / `TENANT_ADMIN`) entering `#/tenants/:myTenantId/...` or `#/users`:** Must never fail with `403` from global-only endpoints (`listTenants`, `listSilos`, `listHrmConfigs`) and must hide global-only tabs (`Commercial`, `Silo`) while keeping Branding, MFA, Packages (read/delegate), and People fully functional. *(Pinned in Task 6 & Task 8 tests.)*
2. **Audit log HRM sync collapsing with interleaved failures:** Consecutive identical automated HRM sync successes collapse into one expandable group (`Đối soát nhân sự (N)`), whereas a single `FAILED` / `DENIED` / `ERROR` run or manual action MUST NEVER be absorbed into an automated success group. *(Pinned in Task 7 & Task 9 tests.)*
3. **Permission Inspector Sheet dirty-state guard on app switch or `Esc`:** Switching the target application inside Personal Grants or closing the sheet with unsaved diffs MUST prompt confirmation and preserve unsaved edits if the user cancels. *(Pinned in Task 3 tests.)*
4. **Approval Withdraw vs Reject edge cases:** Reject with whitespace-only reason MUST return `400`; non-requester attempting `withdraw` MUST return `403` and emit a `DENIED` audit entry; withdrawing an already `APPROVED` / `REJECTED` / `WITHDRAWN` request MUST return `409`. *(Pinned in Task 1 tests.)*
5. **Security Center `currentSessionId` when OIDC `sid` is missing or stale:** If `sid` is absent (e.g., Bearer token test or older session), no row may be falsely guessed as `"Phiên hiện tại"` by IP address, and `"Đăng xuất các phiên khác"` must safely fall back or explain why current session cannot be isolated. *(Pinned in Task 5 & Task 10 tests.)*

---

## Wave 1 — P0 Safety, Contrast, 4-Eyes, Permission Scope & Trust Center

### Task 1: Backend P0 — Approval Withdraw, Mandatory Reject Reason, Enriched Summaries & Dashboard Split, Trust Center RFC Fix, Isolated HMAC Rotation

**Files:**
- Modify: `services/management-api/src/main/java/vn/company/sso/management/governance/ApprovalStatus.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/governance/ApprovalService.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/governance/ApprovalSummaryEnricher.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/governance/ApprovalController.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/audit/AuditAndOutboxController.java`
- Create: `services/management-api/src/main/java/vn/company/sso/management/security/TrustStatusPresenter.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/security/PublicTrustAndSecurityController.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/identity/HrmAdminController.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/silo/SiloDeploymentController.java`
- Test: `services/management-api/src/test/java/vn/company/sso/management/governance/ApprovalWithdrawAndEnrichmentTest.java`
- Test: `services/management-api/src/test/java/vn/company/sso/management/security/TrustStatusPresenterTest.java`

**Interfaces:**
- Produces:
  - `POST /api/v1/admin/approvals/{id}/withdraw` → `ApprovalRequestResponse` (`status = WITHDRAWN`)
  - `ApprovalRequestResponse` extended with nullable display fields (`targetDisplayName`, `targetEmail`, `targetEmployeeCode`, `tenantSlug`, `tenantDisplayName`, `requesterDisplayName`, `approverDisplayName`, `actionImpactSummary`, `selfRequest`, `canApprove`, `canReject`, `canWithdraw`)
  - `DashboardSummaryResponse` extended with `pendingApprovalsForMe`, `pendingApprovalsSubmittedByMe`, `oldestPendingApprovalAt`, `checkedAt`
  - `GET /api/v1/public/trust-status?lang=vi|en` returning `OpenID Connect Back-Channel Logout 1.0` (`specUrl`), user-impact `group` (`SIGN_IN | AUTHENTICATION | SYNC`), localized controls/services
  - `POST /api/v1/admin/hrm/configs/{tenantId}/rotate-secret` & `POST /api/v1/admin/tenants/{tenantId}/silo/rotate-secret`

- [ ] **Step 1: Write failing backend unit tests (`ApprovalWithdrawAndEnrichmentTest`, `TrustStatusPresenterTest`)**
  - Test `ApprovalService.withdraw(...)`: requester succeeds without Step-up MFA, sets `WITHDRAWN`, audits `WITHDRAWN`; non-requester throws `ForbiddenException` + audits `DENIED`; non-pending throws `ConflictException`; `reject(...)` with blank/null reason throws `IllegalArgumentException`.
  - Test `ApprovalSummaryEnricher`: parses `USER_DELETE` payload & identity/tenant lookups into human target name/code/email/unit and sets `canApprove/canReject/canWithdraw` accurately for requester vs approver.
  - Test `TrustStatusPresenter`: asserts `OpenID Connect Back-Channel Logout 1.0` present, `8962` absent, Vietnamese copy returned for `lang=vi` and English for `lang=en`.
- [ ] **Step 2: Run Docker Maven on the new test classes to verify RED (compile/test failure)**
- [ ] **Step 3: Implement backend P0 changes cleanly across `ApprovalStatus`, `ApprovalService`, `ApprovalSummaryEnricher`, `ApprovalController`, `AuditAndOutboxController`, `TrustStatusPresenter`, `PublicTrustAndSecurityController`, `HrmAdminController`, `SiloDeploymentController`**
  - Verify existing tests (`GovernanceSecurityTest`, `TemporaryPasswordLifecycleTest`) remain green (ensure any legacy test calling `reject` passes a non-blank reason if needed).
- [ ] **Step 4: Run Docker Maven test suite to verify GREEN**
- [ ] **Step 5: Commit Wave 1 Backend P0**

---

### Task 2: Frontend P0 Foundation — Apple Enterprise Craft + Subtle Vibrancy Design System, Dark Mode Contrast Fix & Pure Domain Core

**Files:**
- Create: `frontend/admin-portal/src/domain/themeTokens.ts`
- Create: `frontend/admin-portal/src/domain/approvals.ts`
- Create: `frontend/admin-portal/src/domain/permissions.ts`
- Create: `frontend/admin-portal/src/domain/navigation.ts`
- Create: `frontend/admin-portal/src/domain/audit.ts`
- Create: `frontend/admin-portal/src/domain/security.ts`
- Modify: `frontend/admin-portal/src/index.css`
- Modify: `frontend/admin-portal/src/api/types.ts`
- Modify: `frontend/admin-portal/src/api/client.ts`
- Test: `frontend/admin-portal/src/domain/__tests__/domainCore.test.ts`

**Interfaces:**
- Produces:
  - `LIGHT_TOKENS`, `DARK_TOKENS`, `contrastRatio(fg, bg)` (asserts `>= 4.5` on every text/control pair including dark `.wm-btn-secondary` `--text-control` on `--surface-control` and dark sidebar nav)
  - `partitionApprovals(items, currentUser)` → `{ needsMyApproval, submittedByMe, decided }`, `summarizeApproval(item, locale)`
  - `computePermissionDiff(baseline, draft, activeUsers)` → `{ addedModules, removedModules, addedFeatures, removedFeatures, hasChanges, affectedUserCount, affectedUserNames }`, `groupProgress(mod, selectedFeatures)`
  - `parseHashRoute(hash, user)` → `{ section, tenantId?, unitTab? }` (including legacy `#/governance` redirect) & `buildNavigationGroups(user, locale)`
  - `collapseAuditEntries(logs)` → `AuditDisplayRow[]` (merges consecutive identical automated HRM sync successes; NEVER merges errors or manual actions), `formatVietnamDateTime(iso)`, `formatVietnamDate(iso)`
  - `resolveSecuritySessions(sessions, currentSessionId)` & `resolveWebPushState(permission, subscribedCount, supported)`
  - `apiClient` methods: `withdrawApproval`, `getPublicTrustStatus(lang)`, `revokeOtherOwnSessions`, `rotateHrmSecret`, `rotateSiloSecret`, updated `listAuditLogs` filters

- [ ] **Step 1: Write failing Vitest unit tests in `src/domain/__tests__/domainCore.test.ts`** covering all 6 pure domain modules including WCAG 2.2 AA contrast assertions on Light & Dark token pairs, interleaved HRM error non-collapsing, permission diff & affected users, route parsing + `#/governance` redirect, and missing `sid` safety.
- [ ] **Step 2: Run Vitest on `domainCore.test.ts` to verify RED**
- [ ] **Step 3: Implement all 6 pure domain modules, update `index.css` (dedicated `--surface-control`/`--text-control`, `.theme-switching` flash guard, Apple Enterprise Craft + Subtle Vibrancy chrome, `prefers-reduced-transparency` / `prefers-contrast` AFTER theme rules, `max-w-[1400px]` wide workspace container), and extend `api/types.ts` + `api/client.ts`**
- [ ] **Step 4: Run Vitest to verify GREEN**
- [ ] **Step 5: Commit Task 2**

---

### Task 3: Frontend P0 UI — Apple HIG Primitives, Permission Inspector Sheet, Role-Aware Approvals, Dashboard Priority & Public Trust Center

**Files:**
- Create: `frontend/admin-portal/src/components/ui/InspectorSheet.tsx`
- Create: `frontend/admin-portal/src/components/ui/SegmentedControl.tsx`
- Create: `frontend/admin-portal/src/components/ui/ActionMenu.tsx`
- Create: `frontend/admin-portal/src/components/ui/ScopeBanner.tsx`
- Create: `frontend/admin-portal/src/components/ui/StatusBadge.tsx`
- Create: `frontend/admin-portal/src/features/permissions/PermissionInspectorSheet.tsx`
- Modify: `frontend/admin-portal/src/pages/ApprovalsPage.tsx` (refactored to clean role-aware views: `Cần tôi duyệt` / `Tôi đã gửi` / `Đã xử lý`, Withdraw flow, mandatory Reject reason, Approve impact confirm modal, smart empty states)
- Modify: `frontend/admin-portal/src/pages/DashboardPage.tsx` (prioritized `"Công việc của bạn"` top strip splitting `Cần tôi duyệt` vs `Tôi đã gửi`, compact 100/100 score + collapsed 3/3 quick setup, clickable KPI tiles, `"Cập nhật lúc HH:mm"`)
- Modify: `frontend/admin-portal/src/pages/TrustStatusPage.tsx` (operational verdict hero, UTC+7, `"Đăng nhập lại"` + `"Kiểm tra lại"`, user-impact grouping, collapsible `"Chi tiết kỹ thuật"`, VI/EN controls with `OpenID Connect Back-Channel Logout 1.0`, clean narrow wrap)
- Test: `frontend/admin-portal/src/__tests__/Wave1P0.test.tsx`

**Interfaces:**
- Consumes: `domain/approvals.ts`, `domain/permissions.ts`, `apiClient`
- Produces: Reusable Apple HIG primitives (`InspectorSheet`, `SegmentedControl`, `ActionMenu`, `ScopeBanner`, `StatusBadge`) and `PermissionInspectorSheet` (used in both Unit Packages tab and Unified People page)

- [ ] **Step 1: Write failing Vitest component tests in `src/__tests__/Wave1P0.test.tsx`** covering:
  - `ApprovalsPage`: requester sees `"Chờ quản trị viên khác duyệt"`, `"Tài khoản chưa bị xóa"`, `"Rút yêu cầu"`, NO Approve/Reject buttons; approver sees target name/code/unit, cannot submit empty Reject reason, confirms Approve via impact dialog.
  - `PermissionInspectorSheet`: unmistakable Unit vs Personal scope header, search & `"Chỉ xem thay đổi"`, sticky Review footer listing added/removed counts + affected user count, dirty-close guard on `Esc` / app switch.
  - `DashboardPage`: separates `Cần tôi duyệt` vs `Tôi đã gửi`, collapses completed 3/3 checklist.
  - `TrustStatusPage`: displays operational verdict hero, `OpenID Connect Back-Channel Logout 1.0`, zero `RFC 8962` string, Vietnamese descriptions when `locale="vi"`.
- [ ] **Step 2: Run Vitest on `Wave1P0.test.tsx` to verify RED**
- [ ] **Step 3: Implement Apple HIG UI primitives, `PermissionInspectorSheet`, and upgraded `ApprovalsPage`, `DashboardPage`, `TrustStatusPage`**
- [ ] **Step 4: Run Vitest (`Wave1P0.test.tsx` + `AdminPortal.test.tsx`) to verify GREEN**
- [ ] **Step 5: Commit Wave 1 Frontend P0**

---

## Wave 2 — P1 Navigation IA Restructure, Observability Split, Unified People, Unit Detail & Security Center

### Task 4: Backend P1 — OIDC `sid` Current Session + Revoke Others, Server-Side Audit Filters & Outbox Target App Names

**Files:**
- Modify: `services/management-api/src/main/java/vn/company/sso/management/security/SessionContextService.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/security/PublicTrustAndSecurityController.java`
- Modify: `services/management-api/src/main/java/vn/company/sso/management/audit/AuditAndOutboxController.java`
- Test: `services/management-api/src/test/java/vn/company/sso/management/security/SecuritySessionsAndAuditFilterTest.java`

**Interfaces:**
- Produces:
  - `UserSecurityOverviewResponse` extended with `currentSessionId` + `ActiveSessionView.current` + `scoreBreakdown`
  - `POST /api/v1/auth/security/sessions/revoke-others`
  - `GET /api/v1/admin/audit-logs` supporting `source=ALL|MANUAL|AUTOMATED`, `outcome`, `action`, `q`, `from`, `to` (aligned with `/audit-logs/export`)
  - `OutboxDeliveryView` enriched with `targetAppName` and `OutboxEventResponse` enriched with `tenantDisplayName`

- [ ] **Step 1: Write failing backend tests in `SecuritySessionsAndAuditFilterTest`** (OIDC `sid` matching `current=true`, missing `sid` marks zero rows current, `revoke-others` deletes only non-current sessions, audit `source=MANUAL` filters out automated `HRM_SYNC*`, `q`/`outcome`/`from`/`to` match export).
- [ ] **Step 2: Run Docker Maven on `SecuritySessionsAndAuditFilterTest` to verify RED**
- [ ] **Step 3: Implement backend P1 updates in `SessionContextService`, `PublicTrustAndSecurityController`, and `AuditAndOutboxController`**
- [ ] **Step 4: Run full Docker Maven test suite to verify GREEN**
- [ ] **Step 5: Commit Wave 2 Backend P1**

---

### Task 5: Frontend P1 — Unit List + 4-Tab Unit Detail (`#/tenants/:id/:tab`) & `Đơn vị của tôi`

**Files:**
- Create: `frontend/admin-portal/src/features/units/UnitsListPage.tsx`
- Create: `frontend/admin-portal/src/features/units/UnitDetailPage.tsx`
- Create: `frontend/admin-portal/src/features/units/UnitOverviewTab.tsx`
- Create: `frontend/admin-portal/src/features/units/UnitPackagesTab.tsx`
- Create: `frontend/admin-portal/src/features/units/UnitBrandingMfaTab.tsx`
- Create: `frontend/admin-portal/src/features/units/UnitIntegrationsTab.tsx`
- Test: `frontend/admin-portal/src/__tests__/Wave2Units.test.tsx`

**Interfaces:**
- Consumes: `SegmentedControl`, `ActionMenu`, `ScopeBanner`, `StatusBadge`, `PermissionInspectorSheet`, `apiClient`
- Produces: `UnitsListPage`, `UnitDetailPage` (works for both Global Admin and non-global `COMPANY_OWNER`/`TENANT_ADMIN` without invoking global-only endpoints when `!currentUser.global`)

- [ ] **Step 1: Write failing tests in `Wave2Units.test.tsx`** verifying:
  - `UnitsListPage` row actions (`Quản lý` + `•••` menu), `"Chưa bật"` legal hold label, honest Create Tenant modal notice (`"Đơn vị chỉ được tạo sau khi duyệt"`).
  - `UnitDetailPage` 4 tabs for Global Admin; non-global `COMPANY_OWNER` sees only permitted tabs and never calls global-only APIs.
  - `UnitOverviewTab` distinguishes `"Mời chủ doanh nghiệp"` vs `"Thay đổi chủ doanh nghiệp"` with current owner comparison and seat ratio (`"2 đang hoạt động / 3 hồ sơ · Không giới hạn"`).
  - `UnitPackagesTab` lists active apps before inactive apps, opens `PermissionInspectorSheet` in Unit scope, Commercial Profile has explicit `"Không giới hạn"` toggle + `dd/mm/yyyy` + grace preview and NO duplicate Logo/Color fields.
  - `UnitBrandingMfaTab` splits Branding and MFA into 2 independent save forms, displays measured contrast pair and plain-Vietnamese MFA re-auth explanation (no raw `"LoA 2"`).
  - `UnitIntegrationsTab` separates HMAC Key Rotation into its own confirmation flow, displays HRM minutes/seconds conversion, localizes `"Hoạt động tốt"`, and warns on Push if unsaved Silo edits exist.
- [ ] **Step 2: Run Vitest on `Wave2Units.test.tsx` to verify RED**
- [ ] **Step 3: Implement the 6 modular unit files**
- [ ] **Step 4: Run Vitest to verify GREEN**
- [ ] **Step 5: Commit Task 5**

---

### Task 6: Frontend P1 — Unified `Nhân sự và tài khoản`, De-cluttered `Ứng dụng kết nối`, Separated `Đồng bộ` & `Nhật ký hoạt động`, Security Center & Shell Routing

**Files:**
- Create: `frontend/admin-portal/src/features/people/PeoplePage.tsx`
- Create: `frontend/admin-portal/src/features/observability/SyncPage.tsx`
- Create: `frontend/admin-portal/src/features/observability/AuditLogPage.tsx`
- Modify: `frontend/admin-portal/src/pages/AppsPage.tsx`
- Modify: `frontend/admin-portal/src/pages/SecurityCenterPage.tsx`
- Modify: `frontend/admin-portal/src/App.tsx` (3-group sidebar, `#/tenants/:id/:tab`, `#/sync`, `#/audit`, `#/governance` redirect, prioritized mobile bottom bar, `.theme-switching` anti-flash toggle, wide `1400px` main canvas for tables)
- Test: `frontend/admin-portal/src/__tests__/Wave2Workspace.test.tsx`

**Interfaces:**
- Consumes: `domain/navigation.ts`, `domain/audit.ts`, `domain/security.ts`, `PermissionInspectorSheet`, `ActionMenu`, `StatusBadge`, `UnitDetailPage`, `UnitsListPage`
- Produces: Complete restructured workspace shell wiring all routes cleanly

- [ ] **Step 1: Write failing tests in `Wave2Workspace.test.tsx`** verifying:
  - `PeoplePage`: search/unit/source/status filters, neutral source badges (`Đồng bộ từ HRM` vs `Tạo tại SSO`), Vietnamese role/grant summary (`Giám đốc · 8 phân hệ · 25 chức năng`), `Phân quyền` opens Personal Inspector Sheet, `•••` menu filters actions by state, `"Thêm tài khoản nội bộ"` puts `Họ và tên đệm` BEFORE `Tên` with explicit radio (`Gửi email kích hoạt` vs `Đặt mật khẩu tạm`).
  - `SyncPage` (`#/sync`) & `AuditLogPage` (`#/audit`): separated pages; `AuditLogPage` collapses consecutive automated HRM runs while keeping failures visible, shows `UTC+7` + detail drawer, aligns export with active filters; `SyncPage` shows change type + unit before UUID, app-named delivery pills, hides zero-count yellow pending pill.
  - `AppsPage`: Unit + Environment before Client ID, never labels IP as `"Tên miền"`, status pill instead of disabled `"Đã bàn giao"`, isolated `"Ngắt kết nối"`, Register URL validation, CIDR before/after diff + 4-eyes notice in IP Change.
  - `SecurityCenterPage`: marks `"Phiên hiện tại"` strictly by `currentSessionId`, splits `"Đăng xuất các phiên khác"` vs `"Đăng xuất tất cả"`, unique `aria-label` per revoke button, separated Web Push Browser Permission vs Device Subscription states, explicit security score criteria, single Account Console link.
  - `App.tsx`: 3-group sidebar (`Đồng bộ` & `Nhật ký hoạt động` separate, no standalone `Gói & Phân quyền`), `#/governance` redirects to unit detail, `COMPANY_OWNER` sees `Đơn vị của tôi`.
- [ ] **Step 2: Run Vitest on `Wave2Workspace.test.tsx` to verify RED**
- [ ] **Step 3: Implement `PeoplePage`, `SyncPage`, `AuditLogPage`, upgrade `AppsPage`, `SecurityCenterPage`, and wire `App.tsx`**
- [ ] **Step 4: Run full `admin-portal` Vitest suite + update legacy `AdminPortal.test.tsx` assertions for the new IA to verify 100% GREEN**
- [ ] **Step 5: Commit Wave 2 Frontend P1**

---

## Wave 3 — P2 Polish, Task-Based Help, Login/Recovery Clarity (`admin-portal` + `keycloak-theme`) & Final QA

### Task 7: Frontend P2 — A01 Sign-In Discovery, Task-Based Quick Help (`A09`) & Keycloak Theme (`A03–A06`)

**Files:**
- Create: `frontend/admin-portal/src/components/ui/QuickHelpDialog.tsx`
- Modify: `frontend/admin-portal/src/App.tsx` (A01 Discovery card refinements: aligned subtitle/label `"Nhập email công việc hoặc mã đơn vị"`, `"Quên đơn vị này"` vs `"Xóa nội dung"`, verified-unit CTA `"Tiếp tục đến QTS"` vs `"Tiếp tục"`, dedicated `"Đăng nhập quản trị trung tâm"` link; uses `QuickHelpDialog`)
- Modify: `frontend/keycloak-theme/src/login/pages/Login.tsx`
- Modify: `frontend/keycloak-theme/src/login/pages/LoginResetPassword.tsx`
- Modify: `frontend/keycloak-theme/src/login/pages/Error.tsx`
- Modify: `frontend/keycloak-theme/src/login/pages/LoginPageExpired.tsx`
- Test: `frontend/admin-portal/src/__tests__/Wave3Polish.test.tsx`
- Test: `frontend/keycloak-theme/src/login/__tests__/LoginPages.test.tsx`

- [ ] **Step 1: Write failing tests in `Wave3Polish.test.tsx` and `LoginPages.test.tsx`** covering:
  - A01 landing page: aligned subtitle/label, `"Quên đơn vị này"` clears localStorage vs `"Xóa nội dung"` clears input only, `"Đăng nhập quản trị trung tâm"` dedicated link, CTA text reflects verified tenant vs generic `"Tiếp tục"`.
  - A09 `QuickHelpDialog`: task-based answers without meta copy (`"Giải thích ngắn gọn..."`).
  - Keycloak `Login.tsx`: enterprise realm shows `"Đăng nhập vào QTS"` + inline `"Đổi đơn vị"`, single-line `"Dùng passkey"`, single admin link; platform realm shows `"Đăng nhập quản trị trung tâm"`, placeholder `"superadmin"`, `"Về đăng nhập đơn vị"`.
  - Keycloak `LoginResetPassword.tsx`: neutral response + collapsible `"Tài khoản do công ty quản lý"`.
  - Keycloak `Error.tsx` vs `LoginPageExpired.tsx`: honest non-expired heading `"Chưa thể đăng nhập"`, expired heading `"Phiên đăng nhập đã hết hạn"`, concise `"Đăng nhập lại"` + `"Đổi đơn vị"`.
- [ ] **Step 2: Run Vitest in both `admin-portal` and `keycloak-theme` to verify RED**
- [ ] **Step 3: Implement `QuickHelpDialog`, A01 updates, and Keycloak Theme refinements**
- [ ] **Step 4: Run Vitest + production builds (`npm run build`) in both `admin-portal` and `keycloak-theme` to verify GREEN**
- [ ] **Step 5: Commit Wave 3**

---

### Task 8: Full Verification Gate, Merge to `main`, Deploy to `192.168.1.101` & Live Visual QA

- [ ] **Step 1: Run complete automated suites:**
  - `services/management-api`: Docker Maven `mvn test` (all tests green, 0 failures)
  - `frontend/admin-portal`: `npm test` + `npm run build`
  - `frontend/keycloak-theme`: `npm test` + `npm run build`
- [ ] **Step 2: Clean up unused dead legacy page files (`GovernancePage.tsx`, `TenantsPage.tsx`, `UsersPage.tsx`, `AuditDlqPage.tsx` once fully superseded and verified unreferenced), re-run build & tests**
- [ ] **Step 3: Merge `feat/sso-ui-ux-apple-redesign` into `main`, push to `origin/main`, and deploy cleanly to `192.168.1.101` (preserving `sso-vault` and `.backups/` untouched)**
- [ ] **Step 4: Live browser verification on `https://sso.qtsgroup.vn` across Light + Dark modes and Desktop (1440px) + Mobile (390px) viewports** confirming every P0/P1/P2 fix live!
