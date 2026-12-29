import { type FormEvent, useCallback, useEffect, useMemo, useState } from "react";
import { apiClient } from "../../api/client";
import type {
  AdminMeResponse,
  EmployeeGovernanceView,
  HrmSyncStatusResponse,
  ProductCatalogResponse,
  TenantGovernanceOverview,
  TenantResponse,
  UserResponse
} from "../../api/types";
import { ConfirmDialog } from "../../components/ConfirmDialog";
import { PlusMarkIcon, RefreshArrowsIcon } from "../../components/Icons";
import { ModalDialog } from "../../components/ModalDialog";
import { ActionMenu } from "../../components/ui/ActionMenu";
import { StatusBadge } from "../../components/ui/StatusBadge";
import { statusDotClass, statusLabel, statusPillClass } from "../../components/statusStyles";
import { formatGrantSummary, type PermissionDraftState } from "../../domain/permissions";
import { generateStrongTempPassword } from "../../domain/security";
import { messages, type Locale } from "../../i18n/messages";
import { PermissionInspectorSheet } from "../permissions/PermissionInspectorSheet";

interface PeoplePageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
}

export function PeoplePage({ locale, currentUser }: PeoplePageProps) {
  const isVi = locale === "vi";
  const m = messages[locale];
  const isGlobalAdmin = Boolean(currentUser?.global);

  const [users, setUsers] = useState<UserResponse[]>([]);
  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [catalog, setCatalog] = useState<ProductCatalogResponse[]>([]);
  const [govByTenant, setGovByTenant] = useState<Record<string, TenantGovernanceOverview>>({});
  const [hrmStatus, setHrmStatus] = useState<HrmSyncStatusResponse | null>(null);

  const [searchQuery, setSearchQuery] = useState("");
  const [unitFilter, setUnitFilter] = useState(currentUser?.tenantId ?? "");
  const [sourceFilter, setSourceFilter] = useState<"ALL" | "HRM" | "LOCAL">("ALL");
  const [statusFilter, setStatusFilter] = useState<"ALL" | "ACTIVE" | "DISABLED">("ALL");

  const [loading, setLoading] = useState(true);
  const [syncingHrm, setSyncingHrm] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [copiedCodeId, setCopiedCodeId] = useState<string | null>(null);

  // Add Internal Account modal ("Họ và tên đệm" BEFORE "Tên", radio Activation vs Temp Password)
  const [showAddModal, setShowAddModal] = useState(false);
  const [addTenantId, setAddTenantId] = useState(currentUser?.tenantId ?? "");
  const [addLastName, setAddLastName] = useState("");
  const [addFirstName, setAddFirstName] = useState("");
  const [addCode, setAddCode] = useState("");
  const [addEmail, setAddEmail] = useState("");
  const [addActivationMode, setAddActivationMode] = useState<"email" | "temp">("temp");
  const [addTempPassword, setAddTempPassword] = useState(() => generateStrongTempPassword());
  const [adding, setAdding] = useState(false);

  // Set Temporary Password modal
  const [tempPwdUser, setTempPwdUser] = useState<UserResponse | null>(null);
  const [tempPwdValue, setTempPwdValue] = useState("");
  const [settingTempPwd, setSettingTempPwd] = useState(false);

  // One-time copyable temporary credentials banner (cleared on dismiss or reload)
  const [issuedCredentials, setIssuedCredentials] = useState<{
    fullName: string;
    email: string;
    unitSlug: string;
    tempPassword: string;
  } | null>(null);
  const [copiedIssued, setCopiedIssued] = useState(false);

  // Confirm dangerous action (lock/unlock/revoke/delete-request)
  const [pendingAction, setPendingAction] = useState<{
    title: string;
    description: string;
    confirmLabel: string;
    destructive?: boolean;
    run: () => Promise<void>;
  } | null>(null);
  const [actionBusy, setActionBusy] = useState(false);

  // Personal Permission Inspector Sheet
  const [grantTarget, setGrantTarget] = useState<{
    user: UserResponse;
    employee: EmployeeGovernanceView | null;
    tenantId: string;
    unitName: string;
    productCode: string;
  } | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const effectiveUnit = isGlobalAdmin ? unitFilter || undefined : currentUser?.tenantId || undefined;
      const [userList, catList, tenantList, hrmSnap] = await Promise.all([
        apiClient.listUsers(effectiveUnit),
        apiClient.listProductCatalog().catch(() => []),
        isGlobalAdmin ? apiClient.listTenants().catch(() => []) : Promise.resolve([]),
        apiClient.getHrmSyncStatus(effectiveUnit).catch(() => null)
      ]);
      setUsers(userList);
      setCatalog(catList);
      setTenants(tenantList);
      setHrmStatus(hrmSnap);

      if (isGlobalAdmin && !addTenantId && tenantList.length > 0) {
        setAddTenantId(tenantList[0].id);
      }

      // Load governance overviews for represented tenants so grant summaries & owner/app-admin badges are live
      const tenantIdsToLoad = Array.from(
        new Set(
          [
            effectiveUnit,
            ...userList.map((u) => u.tenantId)
          ].filter((id): id is string => Boolean(id))
        )
      );
      const govEntries = await Promise.all(
        tenantIdsToLoad.map(async (tid) => {
          try {
            const gov = await apiClient.getTenantGovernance(tid);
            return [tid, gov] as const;
          } catch {
            return null;
          }
        })
      );
      const nextGov: Record<string, TenantGovernanceOverview> = {};
      for (const entry of govEntries) {
        if (entry) nextGov[entry[0]] = entry[1];
      }
      setGovByTenant(nextGov);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load people");
    } finally {
      setLoading(false);
    }
  }, [isGlobalAdmin, unitFilter, currentUser?.tenantId, addTenantId]);

  useEffect(() => {
    void load();
  }, [load]);

  const tenantNameMap = useMemo(() => {
    const map = new Map<string, string>();
    for (const t of tenants) map.set(t.id, t.displayName);
    for (const [tid, g] of Object.entries(govByTenant)) map.set(tid, g.tenantDisplayName);
    if (currentUser?.tenantId && currentUser.tenantDisplayName) {
      map.set(currentUser.tenantId, currentUser.tenantDisplayName);
    }
    return map;
  }, [tenants, govByTenant, currentUser]);

  const empGovByIdentityId = useMemo(() => {
    const map = new Map<string, EmployeeGovernanceView>();
    for (const g of Object.values(govByTenant)) {
      for (const emp of g.employees) {
        map.set(emp.identityId, emp);
      }
    }
    return map;
  }, [govByTenant]);

  const filteredUsers = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return users.filter((u) => {
      if (sourceFilter === "HRM" && u.identitySource !== "HRM") return false;
      if (sourceFilter === "LOCAL" && u.identitySource !== "LOCAL") return false;
      if (statusFilter === "ACTIVE" && u.status !== "ACTIVE") return false;
      if (statusFilter === "DISABLED" && u.status !== "DISABLED") return false;
      if (!q) return true;
      return (
        u.fullName.toLowerCase().includes(q) ||
        u.email.toLowerCase().includes(q) ||
        (u.employeeCode ?? "").toLowerCase().includes(q)
      );
    });
  }, [users, searchQuery, sourceFilter, statusFilter]);

  async function handleSyncHrmNow() {
    setSyncingHrm(true);
    setError(null);
    setFeedback(null);
    try {
      const targetTenant = isGlobalAdmin ? unitFilter || undefined : currentUser?.tenantId || undefined;
      await apiClient.triggerHrmSync(targetTenant);
      setFeedback(isVi ? "Đã chạy đối soát nhân sự từ HRM thành công." : "HRM directory sync completed.");
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "HRM sync failed");
    } finally {
      setSyncingHrm(false);
    }
  }

  async function handleAddInternalAccount(e: FormEvent) {
    e.preventDefault();
    const targetTenantId = isGlobalAdmin ? addTenantId : currentUser?.tenantId ?? "";
    if (!targetTenantId) {
      setError(isVi ? "Vui lòng chọn đơn vị trước khi tạo tài khoản." : "Select a unit first.");
      return;
    }
    setAdding(true);
    setError(null);
    setFeedback(null);
    try {
      const chosenTempPwd =
        addActivationMode === "temp" && addTempPassword.trim() ? addTempPassword.trim() : undefined;
      await apiClient.createCoreHrmEmployee(targetTenantId, {
        employeeCode: addCode.trim(),
        email: addEmail.trim(),
        firstName: addFirstName.trim(),
        lastName: addLastName.trim(),
        temporaryPassword: chosenTempPwd
      });
      const createdEmail = addEmail.trim().toLowerCase();
      const createdFullName = `${addLastName.trim()} ${addFirstName.trim()}`.trim();
      const unitSlug =
        tenants.find((t) => t.id === targetTenantId)?.slug ??
        currentUser?.tenantSlug ??
        targetTenantId;
      setShowAddModal(false);
      setAddLastName("");
      setAddFirstName("");
      setAddCode("");
      setAddEmail("");
      setAddTempPassword(generateStrongTempPassword());
      if (chosenTempPwd) {
        setIssuedCredentials({
          fullName: createdFullName,
          email: createdEmail,
          unitSlug,
          tempPassword: chosenTempPwd
        });
        setCopiedIssued(false);
      }
      setFeedback(
        isVi
          ? "Đã tạo tài khoản nội bộ tại SSO thành công."
          : "Internal SSO account created successfully."
      );
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create account");
    } finally {
      setAdding(false);
    }
  }

  async function handleSaveTempPassword(e: FormEvent) {
    e.preventDefault();
    if (!tempPwdUser) return;
    setSettingTempPwd(true);
    setError(null);
    setFeedback(null);
    try {
      const cleanPwd = tempPwdValue.trim();
      await apiClient.setEmployeeTemporaryPassword(
        tempPwdUser.tenantId,
        tempPwdUser.id,
        cleanPwd
      );
      const unitSlug =
        tenants.find((t) => t.id === tempPwdUser.tenantId)?.slug ??
        currentUser?.tenantSlug ??
        tempPwdUser.tenantId;
      setIssuedCredentials({
        fullName: tempPwdUser.fullName,
        email: tempPwdUser.email,
        unitSlug,
        tempPassword: cleanPwd
      });
      setCopiedIssued(false);
      setFeedback(
        isVi
          ? `Đã đặt mật khẩu tạm cho ${tempPwdUser.fullName}. Người dùng sẽ bắt buộc đổi mật khẩu ở lần đăng nhập kế tiếp.`
          : `Temporary password set for ${tempPwdUser.fullName}.`
      );
      setTempPwdUser(null);
      setTempPwdValue("");
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to set temporary password");
    } finally {
      setSettingTempPwd(false);
    }
  }

  function openPersonalPermissions(user: UserResponse) {
    const gov = govByTenant[user.tenantId];
    const emp = empGovByIdentityId.get(user.id) ?? null;
    const enabledCodes = (gov?.entitlements ?? []).filter((e) => e.enabled).map((e) => e.productCode);
    const defaultProductCode =
      emp?.grants.find((g) => g.active)?.productCode ??
      enabledCodes[0] ??
      catalog[0]?.productCode ??
      "qsystem";
    setGrantTarget({
      user,
      employee: emp,
      tenantId: user.tenantId,
      unitName: tenantNameMap.get(user.tenantId) ?? user.tenantId,
      productCode: defaultProductCode
    });
  }

  async function handleSavePersonalGrants(draft: PermissionDraftState) {
    if (!grantTarget) return;
    await apiClient.upsertUserAppGrant(grantTarget.tenantId, grantTarget.user.id, {
      productCode: grantTarget.productCode,
      appRole: draft.appRole ?? "EMPLOYEE",
      active: draft.enabled,
      grantedModules: draft.modules,
      grantedFeatures: draft.features
    });
    setFeedback(
      isVi
        ? `Đã lưu quyền ứng dụng cho ${grantTarget.user.fullName}.`
        : `Saved application permissions for ${grantTarget.user.fullName}.`
    );
    await load();
  }

  const activeGrantProduct = useMemo(() => {
    if (!grantTarget) return null;
    return catalog.find((p) => p.productCode === grantTarget.productCode) ?? catalog[0] ?? null;
  }, [grantTarget, catalog]);

  const activeGrantBaseline: PermissionDraftState = useMemo(() => {
    if (!grantTarget) return { enabled: true, modules: [], features: [], appRole: "EMPLOYEE" };
    const existing = grantTarget.employee?.grants.find(
      (g) => g.productCode === grantTarget.productCode
    );
    return {
      enabled: existing ? existing.active : true,
      modules: existing?.effectiveModules ?? [],
      features: existing?.effectiveFeatures ?? [],
      appRole: existing?.appRole ?? "EMPLOYEE"
    };
  }, [grantTarget]);

  return (
    <div className="wm-enter space-y-5">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {isVi ? "Nhân sự và tài khoản" : "People & Accounts"}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">
            {isVi
              ? "Quản lý tập trung hồ sơ đăng nhập SSO, phân quyền phần mềm cá nhân và nguồn dữ liệu HRM/Nội bộ trên một bảng duy nhất."
              : "Unified directory for SSO login accounts, personal application permissions, and HRM/Local source tracking."}
          </p>
        </div>
        <div className="flex shrink-0 flex-wrap items-center gap-2">
          {hrmStatus?.qsystemEnabled && (
            <button
              type="button"
              disabled={syncingHrm}
              onClick={() => void handleSyncHrmNow()}
              className="wm-btn-secondary h-9 px-3 text-xs"
            >
              <RefreshArrowsIcon className={`h-3.5 w-3.5 ${syncingHrm ? "animate-spin" : ""}`} />
              <span>{isVi ? "Đồng bộ HRM ngay" : "Sync HRM"}</span>
            </button>
          )}
          <button
            type="button"
            onClick={() => setShowAddModal(true)}
            className="wm-btn-primary h-9 px-3.5 text-xs"
          >
            <PlusMarkIcon className="h-4 w-4" />
            <span>{isVi ? "Thêm tài khoản nội bộ" : "Add internal account"}</span>
          </button>
        </div>
      </div>

      {/* One-time copyable credentials handoff card */}
      {issuedCredentials && (
        <div
          role="status"
          data-testid="issued-temp-credentials-card"
          className="wm-card border-[var(--accent-soft-border)] bg-[var(--accent-soft-bg)] p-4 space-y-2.5"
        >
          <div className="flex flex-wrap items-start justify-between gap-2">
            <div>
              <div className="text-sm font-semibold text-[var(--text-primary)]">
                {isVi
                  ? `Thông tin đăng nhập tạm cho ${issuedCredentials.fullName}`
                  : `Temporary credentials for ${issuedCredentials.fullName}`}
              </div>
              <p className="m-0 text-xs text-[var(--text-secondary)]">
                {isVi
                  ? "Chỉ hiển thị một lần tại đây. Tài khoản đã được bật sẵn, xác minh email và mở khóa đăng nhập."
                  : "Shown once here. Account is enabled, email-verified, and ready for immediate first sign-in."}
              </p>
            </div>
            <button
              type="button"
              onClick={() => setIssuedCredentials(null)}
              className="wm-btn-secondary h-7 px-2.5 text-xs"
            >
              {isVi ? "Đóng" : "Dismiss"}
            </button>
          </div>
          <div className="grid gap-2 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-card)] p-3 text-xs sm:grid-cols-3">
            <div>
              <div className="text-[var(--text-muted)]">{isVi ? "ID đơn vị" : "Unit ID"}</div>
              <div className="mt-0.5 font-mono font-semibold text-[var(--text-primary)]">
                {issuedCredentials.unitSlug}
              </div>
            </div>
            <div>
              <div className="text-[var(--text-muted)]">{isVi ? "Email đăng nhập" : "Sign-in email"}</div>
              <div className="mt-0.5 font-mono font-semibold text-[var(--text-primary)] break-all">
                {issuedCredentials.email}
              </div>
            </div>
            <div>
              <div className="text-[var(--text-muted)]">{isVi ? "Mật khẩu tạm" : "Temporary password"}</div>
              <div className="mt-0.5 font-mono font-semibold text-[var(--text-primary)] select-all">
                {issuedCredentials.tempPassword}
              </div>
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => {
                const text = isVi
                  ? `ID đơn vị: ${issuedCredentials.unitSlug}\nEmail: ${issuedCredentials.email}\nMật khẩu tạm: ${issuedCredentials.tempPassword}`
                  : `Unit ID: ${issuedCredentials.unitSlug}\nEmail: ${issuedCredentials.email}\nTemporary password: ${issuedCredentials.tempPassword}`;
                void navigator.clipboard?.writeText(text);
                setCopiedIssued(true);
              }}
              className="wm-btn-primary h-8 px-3 text-xs"
            >
              {copiedIssued
                ? isVi
                  ? "Đã sao chép thông tin đăng nhập"
                  : "Copied credentials"
                : isVi
                  ? "Sao chép thông tin đăng nhập"
                  : "Copy credentials"}
            </button>
          </div>
        </div>
      )}

      {/* Filter Bar */}
      <div className="wm-card p-3.5 flex flex-wrap items-center gap-2.5">
        <input
          type="search"
          value={searchQuery}
          onChange={(e) => setSearchQuery(e.target.value)}
          placeholder={
            isVi ? "Tìm theo họ tên, email hoặc mã nhân sự..." : "Search name, email, or employee code..."
          }
          className="wm-input h-9 flex-1 min-w-[14rem] text-xs"
        />
        {isGlobalAdmin && (
          <select
            aria-label={isVi ? "Lọc theo đơn vị" : "Filter by unit"}
            value={unitFilter}
            onChange={(e) => setUnitFilter(e.target.value)}
            className="wm-select h-9 w-auto min-w-[10rem] text-xs"
          >
            <option value="">{isVi ? "Tất cả đơn vị" : "All units"}</option>
            {tenants.map((t) => (
              <option key={t.id} value={t.id}>
                {t.displayName} ({t.slug})
              </option>
            ))}
          </select>
        )}
        <select
          aria-label={isVi ? "Lọc theo nguồn" : "Filter by source"}
          value={sourceFilter}
          onChange={(e) => setSourceFilter(e.target.value as "ALL" | "HRM" | "LOCAL")}
          className="wm-select h-9 w-auto text-xs"
        >
          <option value="ALL">{isVi ? "Mọi nguồn" : "All sources"}</option>
          <option value="HRM">{isVi ? "Đồng bộ từ HRM" : "Synced from HRM"}</option>
          <option value="LOCAL">{isVi ? "Tạo tại SSO" : "Created in SSO"}</option>
        </select>
        <select
          aria-label={isVi ? "Lọc theo trạng thái" : "Filter by status"}
          value={statusFilter}
          onChange={(e) => setStatusFilter(e.target.value as "ALL" | "ACTIVE" | "DISABLED")}
          className="wm-select h-9 w-auto text-xs"
        >
          <option value="ALL">{isVi ? "Mọi trạng thái" : "All statuses"}</option>
          <option value="ACTIVE">{isVi ? "Đang hoạt động" : "Active"}</option>
          <option value="DISABLED">{isVi ? "Đã khóa" : "Disabled"}</option>
        </select>
      </div>

      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}
      {feedback && (
        <div role="status" className="wm-alert-success px-4 py-3 text-sm">
          {feedback}
        </div>
      )}

      <div className="wm-table-region">
        <table className="wm-table w-full text-left text-sm">
          <thead>
            <tr>
              <th>{isVi ? "Nhân sự" : "Person"}</th>
              <th>{isVi ? "Mã nhân sự" : "Code"}</th>
              {isGlobalAdmin && !unitFilter && <th>{isVi ? "Đơn vị" : "Unit"}</th>}
              <th>{isVi ? "Nguồn dữ liệu" : "Source"}</th>
              <th>{isVi ? "Trạng thái" : "Status"}</th>
              <th>{isVi ? "Quyền phần mềm" : "App permissions"}</th>
              <th className="text-right">{isVi ? "Thao tác" : "Actions"}</th>
            </tr>
          </thead>
          <tbody>
            {filteredUsers.length === 0 ? (
              <tr>
                <td
                  colSpan={isGlobalAdmin && !unitFilter ? 7 : 6}
                  className="py-10 text-center text-sm text-[var(--text-secondary)]"
                >
                  {loading ? m.common.loading : m.common.noData}
                </td>
              </tr>
            ) : (
              filteredUsers.map((u) => {
                const empGov = empGovByIdentityId.get(u.id);
                const isHrm = u.identitySource === "HRM";
                const isActive = u.status === "ACTIVE";
                const activeGrants = (empGov?.grants ?? []).filter((g) => g.active);
                const codeShort =
                  u.employeeCode && u.employeeCode.length > 14
                    ? `${u.employeeCode.slice(0, 12)}…`
                    : u.employeeCode || "—";

                return (
                  <tr key={u.id}>
                    <td>
                      <div className="space-y-1">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span className="font-semibold text-[var(--text-primary)]">
                            {u.fullName}
                          </span>
                          {empGov?.globalAdmin && (
                            <StatusBadge
                              tone="blue"
                              label={isVi ? "Quản trị toàn hệ thống" : "Global Admin"}
                            />
                          )}
                          {empGov?.companyOwner && !empGov.globalAdmin && (
                            <StatusBadge
                              tone="blue"
                              label={isVi ? "Chủ doanh nghiệp" : "Company Owner"}
                            />
                          )}
                          {(empGov?.adminOfProducts ?? []).map((pCode) => (
                            <StatusBadge key={pCode} tone="green" label={`Admin: ${pCode}`} />
                          ))}
                        </div>
                        <div className="text-xs text-[var(--text-secondary)]">{u.email}</div>
                      </div>
                    </td>
                    <td>
                      <button
                        type="button"
                        title={u.employeeCode || undefined}
                        onClick={() => {
                          if (u.employeeCode) {
                            void navigator.clipboard?.writeText(u.employeeCode);
                            setCopiedCodeId(u.id);
                            setTimeout(() => setCopiedCodeId(null), 1500);
                          }
                        }}
                        className="border-0 bg-transparent p-0 font-mono text-xs text-[var(--text-secondary)] hover:text-[var(--text-primary)] cursor-pointer"
                      >
                        {copiedCodeId === u.id ? (isVi ? "Đã chép" : "Copied") : codeShort}
                      </button>
                    </td>
                    {isGlobalAdmin && !unitFilter && (
                      <td className="text-xs text-[var(--text-secondary)]">
                        {tenantNameMap.get(u.tenantId) ?? u.tenantId}
                      </td>
                    )}
                    <td>
                      {/* Neutral color strictly for source of truth (never confuse with status!) */}
                      <div className="space-y-0.5">
                        <StatusBadge
                          tone="neutral"
                          label={
                            isHrm
                              ? isVi
                                ? "Đồng bộ từ HRM"
                                : "Synced from HRM"
                              : isVi
                                ? "Tạo tại SSO"
                                : "Created in SSO"
                          }
                        />
                        {isHrm && (
                          <div className="text-[11px] text-[var(--text-muted)]">
                            {isVi ? "Sửa hồ sơ gốc tại QSystem HRM" : "Profile managed in QSystem HRM"}
                          </div>
                        )}
                      </div>
                    </td>
                    <td>
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span className={`wm-pill ${statusPillClass(u.status)}`}>
                          <span className={`wm-dot ${statusDotClass(u.status)}`} aria-hidden="true" />
                          {statusLabel(u.status, locale)}
                        </span>
                        {empGov?.tempPasswordPending && (
                          <StatusBadge
                            tone="amber"
                            label={isVi ? "Chờ đổi mật khẩu" : "Temp password pending"}
                          />
                        )}
                      </div>
                    </td>
                    <td className="text-xs text-[var(--text-secondary)]">
                      {activeGrants.length === 0 ? (
                        <span className="text-[var(--text-muted)]">
                          {isVi ? "Chưa cấp quyền phần mềm" : "No app grants"}
                        </span>
                      ) : (
                        <div className="space-y-1">
                          {activeGrants.map((g) => (
                            <div key={g.productCode} className="tabular-nums">
                              <strong className="font-medium text-[var(--text-primary)]">
                                {g.productCode}:
                              </strong>{" "}
                              {formatGrantSummary(
                                g.appRole,
                                g.effectiveModules.length,
                                g.effectiveFeatures.length,
                                locale
                              )}
                            </div>
                          ))}
                        </div>
                      )}
                    </td>
                    <td className="text-right">
                      <div className="inline-flex items-center justify-end gap-1.5">
                        <button
                          type="button"
                          onClick={() => openPersonalPermissions(u)}
                          className="wm-btn-secondary h-8 px-3 text-xs"
                        >
                          {isVi ? "Phân quyền" : "Permissions"}
                        </button>
                        <ActionMenu
                          ariaLabel={isVi ? `Thao tác cho ${u.fullName}` : `Actions for ${u.fullName}`}
                          items={[
                            {
                              id: "temp-pwd",
                              label: isVi ? "Đặt mật khẩu tạm" : "Set temporary password",
                              hidden: !isActive,
                              onSelect: () => {
                                setTempPwdUser(u);
                                setTempPwdValue("");
                              }
                            },
                            {
                              id: "revoke",
                              label: isVi ? "Buộc đăng xuất mọi thiết bị" : "Sign out all devices",
                              hidden: !isActive,
                              onSelect: () =>
                                setPendingAction({
                                  title: isVi ? `Buộc đăng xuất ${u.fullName}` : `Revoke sessions for ${u.fullName}`,
                                  description: isVi
                                    ? "Toàn bộ phiên đăng nhập hiện tại của nhân sự này sẽ bị thu hồi ngay lập tức."
                                    : "All active sessions for this user will be terminated immediately.",
                                  confirmLabel: isVi ? "Buộc đăng xuất" : "Sign out",
                                  run: async () => {
                                    await apiClient.revokeUserSessions(u.id);
                                    setFeedback(isVi ? `Đã đăng xuất mọi thiết bị của ${u.fullName}.` : "Sessions revoked.");
                                  }
                                })
                            },
                            {
                              id: "reset-mfa",
                              label: isVi ? "Đặt lại xác thực 2 lớp (MFA)" : "Reset MFA",
                              hidden: !isActive,
                              onSelect: () =>
                                setPendingAction({
                                  title: isVi ? `Đặt lại MFA cho ${u.fullName}` : `Reset MFA for ${u.fullName}`,
                                  description: isVi
                                    ? "Gỡ thiết bị OTP/Passkey cũ để người dùng thiết lập lại ở lần đăng nhập kế tiếp."
                                    : "Clears existing MFA credentials so the user can re-enroll.",
                                  confirmLabel: isVi ? "Đặt lại MFA" : "Reset MFA",
                                  run: async () => {
                                    await apiClient.resetUserMfa(u.id);
                                    setFeedback(isVi ? `Đã đặt lại MFA cho ${u.fullName}.` : "MFA reset.");
                                  }
                                })
                            },
                            {
                              id: "legal-hold",
                              label: u.legalHold
                                ? isVi
                                  ? "Gỡ giữ hồ sơ pháp lý (Legal Hold)"
                                  : "Remove Legal Hold"
                                : isVi
                                  ? "Bật giữ hồ sơ pháp lý (Legal Hold)"
                                  : "Enable Legal Hold",
                              dividerBefore: true,
                              onSelect: () =>
                                setPendingAction({
                                  title: u.legalHold
                                    ? isVi
                                      ? `Gỡ Legal Hold cho ${u.fullName}`
                                      : `Remove Legal Hold for ${u.fullName}`
                                    : isVi
                                      ? `Bật Legal Hold cho ${u.fullName}`
                                      : `Enable Legal Hold for ${u.fullName}`,
                                  description: u.legalHold
                                    ? isVi
                                      ? "Tài khoản có thể tiếp tục quy trình yêu cầu xóa 4 mắt khi cần."
                                      : "Allows 4-eyes deletion requests again."
                                    : isVi
                                      ? "Bảo vệ tài khoản khỏi mọi yêu cầu xóa cho đến khi gỡ Legal Hold."
                                      : "Prevents deletion until Legal Hold is lifted.",
                                  confirmLabel: u.legalHold
                                    ? isVi
                                      ? "Gỡ Legal Hold"
                                      : "Remove"
                                    : isVi
                                      ? "Bật Legal Hold"
                                      : "Enable",
                                  run: async () => {
                                    await apiClient.updateUser(u.id, {
                                      legalHold: !u.legalHold,
                                      expectedVersion: u.version
                                    });
                                    setFeedback(
                                      !u.legalHold
                                        ? isVi
                                          ? `Đã bật Legal Hold cho ${u.fullName}.`
                                          : "Legal Hold enabled."
                                        : isVi
                                          ? `Đã gỡ Legal Hold cho ${u.fullName}.`
                                          : "Legal Hold removed."
                                    );
                                  }
                                })
                            },
                            {
                              id: "delete",
                              label: isVi ? "Yêu cầu xóa tài khoản SSO (4 mắt)" : "Request SSO deletion (4-eyes)",
                              danger: true,
                              dividerBefore: true,
                              disabled: u.legalHold || u.status === "DELETED" || u.status === "DELETING",
                              onSelect: () =>
                                setPendingAction({
                                  title: isVi ? `Yêu cầu xóa tài khoản SSO của ${u.fullName}` : `Request SSO deletion for ${u.fullName}`,
                                  description: isHrm
                                    ? isVi
                                      ? "Thao tác này gửi yêu cầu xóa tài khoản đăng nhập SSO sang phê duyệt 2 lớp (KHÔNG xóa hồ sơ nhân sự gốc trên QSystem HRM)."
                                      : "Submits a 4-eyes request to delete the SSO account only (does not delete QSystem HRM records)."
                                    : isVi
                                      ? "Thao tác này gửi yêu cầu xóa tài khoản nội bộ SSO sang phê duyệt 2 lớp."
                                      : "Submits a 4-eyes request to delete this internal SSO account.",
                                  confirmLabel: isVi ? "Gửi yêu cầu xóa" : "Submit deletion request",
                                  destructive: true,
                                  run: async () => {
                                    await apiClient.requestUserDelete(u.id);
                                    setFeedback(
                                      isVi
                                        ? `Đã gửi yêu cầu xóa tài khoản ${u.fullName} sang hàng đợi Phê duyệt 2 lớp (tài khoản chưa bị xóa).`
                                        : `Deletion request submitted for ${u.fullName} (account not deleted yet).`
                                    );
                                  }
                                })
                            }
                          ]}
                        />
                      </div>
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>

      {/* Add Internal Account Modal (Vietnamese order: "Họ và tên đệm" BEFORE "Tên", Radio activation per A21) */}
      <ModalDialog
        open={showAddModal}
        title={isVi ? "Thêm tài khoản nội bộ tại SSO" : "Add Internal SSO Account"}
        subtitle={
          isVi
            ? "Dùng cho tài khoản nội bộ/khẩn cấp hoặc đơn vị chưa bật đồng bộ HRM. Hồ sơ sẽ gắn nhãn 'Tạo tại SSO'."
            : "For internal accounts or units without HRM sync. Records are tagged 'Created in SSO'."
        }
        onClose={() => setShowAddModal(false)}
      >
        <form onSubmit={(e) => void handleAddInternalAccount(e)} className="space-y-4">
          {isGlobalAdmin && (
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Đơn vị *" : "Unit *"}
              </span>
              <select
                required
                value={addTenantId}
                onChange={(e) => setAddTenantId(e.target.value)}
                className="wm-select"
              >
                {tenants.map((t) => (
                  <option key={t.id} value={t.id}>
                    {t.displayName} ({t.slug})
                  </option>
                ))}
              </select>
            </label>
          )}

          <div className="grid gap-3 sm:grid-cols-2">
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Họ và tên đệm *" : "Last & middle name *"}
              </span>
              <input
                type="text"
                required
                value={addLastName}
                onChange={(e) => setAddLastName(e.target.value)}
                placeholder="Nguyễn Minh"
                className="wm-input"
              />
            </label>
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Tên *" : "First name *"}
              </span>
              <input
                type="text"
                required
                value={addFirstName}
                onChange={(e) => setAddFirstName(e.target.value)}
                placeholder="An"
                className="wm-input"
              />
            </label>
          </div>

          <div className="grid gap-3 sm:grid-cols-2">
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Mã nhân sự *" : "Employee code *"}
              </span>
              <input
                type="text"
                required
                value={addCode}
                onChange={(e) => setAddCode(e.target.value)}
                placeholder="NV-025"
                className="wm-input font-mono"
              />
            </label>
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">Email *</span>
              <input
                type="email"
                required
                value={addEmail}
                onChange={(e) => setAddEmail(e.target.value)}
                placeholder="an.nm@qtsgroup.vn"
                className="wm-input"
              />
            </label>
          </div>

          <fieldset className="space-y-2 rounded-lg border border-[var(--border-subtle)] p-3 text-xs">
            <legend className="px-1 font-medium text-[var(--text-secondary)]">
              {isVi ? "Phương thức kích hoạt đăng nhập" : "Sign-in activation"}
            </legend>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="radio"
                name="add-emp-activation"
                checked={addActivationMode === "email"}
                onChange={() => setAddActivationMode("email")}
              />
              <span>{isVi ? "Gửi email kích hoạt cho nhân sự tự đặt mật khẩu" : "Send activation email"}</span>
            </label>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="radio"
                name="add-emp-activation"
                checked={addActivationMode === "temp"}
                onChange={() => setAddActivationMode("temp")}
              />
              <span>{isVi ? "Đặt mật khẩu tạm ngay (bắt buộc đổi khi đăng nhập lần đầu)" : "Set temporary password now"}</span>
            </label>
            {addActivationMode === "temp" && (
              <div className="mt-2 flex items-center gap-2">
                <input
                  type="text"
                  required
                  minLength={12}
                  value={addTempPassword}
                  onChange={(e) => setAddTempPassword(e.target.value)}
                  placeholder={isVi ? "Tối thiểu 12 ký tự gồm chữ hoa, thường, số, ký tự đặc biệt" : "Min 12 chars with upper/lower/digit/symbol"}
                  className="wm-input flex-1 font-mono"
                />
                <button
                  type="button"
                  onClick={() => setAddTempPassword(generateStrongTempPassword())}
                  className="wm-btn-secondary h-9 shrink-0 px-3 text-xs"
                >
                  {isVi ? "Tạo ngẫu nhiên" : "Generate"}
                </button>
              </div>
            )}
          </fieldset>

          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setShowAddModal(false)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {isVi ? "Hủy" : "Cancel"}
            </button>
            <button type="submit" disabled={adding} className="wm-btn-primary h-9 px-4 text-xs">
              {adding ? (isVi ? "Đang tạo..." : "Creating...") : isVi ? "Tạo tài khoản" : "Create account"}
            </button>
          </div>
        </form>
      </ModalDialog>

      {/* Set Temporary Password Modal */}
      <ModalDialog
        open={tempPwdUser !== null}
        title={isVi ? "Đặt mật khẩu tạm" : "Set Temporary Password"}
        subtitle={tempPwdUser ? `${tempPwdUser.fullName} · ${tempPwdUser.email}` : undefined}
        onClose={() => setTempPwdUser(null)}
      >
        <form onSubmit={(e) => void handleSaveTempPassword(e)} className="space-y-4">
          <label className="block space-y-1 text-xs">
            <span className="font-medium text-[var(--text-secondary)]">
              {isVi ? "Mật khẩu tạm mới *" : "New temporary password *"}
            </span>
            <div className="flex items-center gap-2">
              <input
                type="text"
                required
                minLength={12}
                value={tempPwdValue}
                onChange={(e) => setTempPwdValue(e.target.value)}
                placeholder="QtsTemp@2026!"
                className="wm-input flex-1 font-mono"
              />
              <button
                type="button"
                onClick={() => setTempPwdValue(generateStrongTempPassword())}
                className="wm-btn-secondary h-9 shrink-0 px-3 text-xs"
              >
                {isVi ? "Tạo ngẫu nhiên" : "Generate"}
              </button>
            </div>
            <span className="block text-[11px] text-[var(--text-muted)]">
              {isVi
                ? "Tối thiểu 12 ký tự (chữ hoa, chữ thường, số, ký tự đặc biệt). Tự động mở khóa đếm sai mật khẩu và biến mất sau lần đăng nhập đầu."
                : "Min 12 chars (upper, lower, digit, symbol). Clears login lockout automatically."}
            </span>
          </label>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setTempPwdUser(null)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {isVi ? "Hủy" : "Cancel"}
            </button>
            <button
              type="submit"
              disabled={settingTempPwd}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {settingTempPwd
                ? isVi
                  ? "Đang đặt..."
                  : "Saving..."
                : isVi
                  ? "Lưu mật khẩu tạm"
                  : "Set password"}
            </button>
          </div>
        </form>
      </ModalDialog>

      <ConfirmDialog
        open={pendingAction !== null}
        title={pendingAction?.title ?? ""}
        description={pendingAction?.description ?? ""}
        confirmLabel={pendingAction?.confirmLabel ?? (isVi ? "Xác nhận" : "Confirm")}
        cancelLabel={isVi ? "Hủy" : "Cancel"}
        destructive={pendingAction?.destructive}
        busy={actionBusy}
        onCancel={() => setPendingAction(null)}
        onConfirm={async () => {
          if (!pendingAction) return;
          setActionBusy(true);
          setError(null);
          try {
            await pendingAction.run();
            setPendingAction(null);
            await load();
          } catch (err) {
            setPendingAction(null);
            setError(err instanceof Error ? err.message : "Action failed");
          } finally {
            setActionBusy(false);
          }
        }}
      />

      {grantTarget && activeGrantProduct && (
        <PermissionInspectorSheet
          open
          scope="PERSONAL"
          locale={locale}
          unitName={grantTarget.unitName}
          person={{
            fullName: grantTarget.user.fullName,
            employeeCode: grantTarget.user.employeeCode,
            email: grantTarget.user.email
          }}
          product={activeGrantProduct}
          availableProducts={catalog}
          onSwitchProduct={(nextCode) =>
            setGrantTarget((prev) => (prev ? { ...prev, productCode: nextCode } : null))
          }
          baseline={activeGrantBaseline}
          onClose={() => setGrantTarget(null)}
          onSave={handleSavePersonalGrants}
        />
      )}
    </div>
  );
}
