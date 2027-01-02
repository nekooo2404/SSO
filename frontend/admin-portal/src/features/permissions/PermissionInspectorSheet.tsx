import { useEffect, useMemo, useState } from "react";
import type { EmployeeGovernanceView, ProductCatalogResponse } from "../../api/types";
import { InspectorSheet } from "../../components/ui/InspectorSheet";
import { SelectMenu } from "../../components/ui/SelectMenu";
import { StatusBadge } from "../../components/ui/StatusBadge";
import {
  computeModuleProgress,
  computePermissionDiff,
  humanizeAppRole,
  type PermissionDraftState
} from "../../domain/permissions";
import type { Locale } from "../../i18n/messages";

const APP_ROLE_OPTIONS = [
  "EMPLOYEE",
  "MANAGER",
  "HR",
  "ACCOUNTANT",
  "WAREHOUSE",
  "BUYER",
  "ASSET_MANAGER",
  "MARKETER",
  "DIRECTOR"
] as const;

export interface PermissionInspectorSheetProps {
  open: boolean;
  scope: "UNIT" | "PERSONAL";
  locale: Locale;
  unitName: string;
  person?: {
    fullName: string;
    employeeCode?: string | null;
    email: string;
  };
  product: ProductCatalogResponse;
  availableProducts?: ProductCatalogResponse[];
  onSwitchProduct?: (productCode: string) => void;
  baseline: PermissionDraftState;
  activeEmployees?: EmployeeGovernanceView[];
  busy?: boolean;
  onClose: () => void;
  onSave: (draft: PermissionDraftState) => Promise<void>;
}

export function PermissionInspectorSheet({
  open,
  scope,
  locale,
  unitName,
  person,
  product,
  availableProducts,
  onSwitchProduct,
  baseline,
  activeEmployees = [],
  busy = false,
  onClose,
  onSave
}: PermissionInspectorSheetProps) {
  const isVi = locale === "vi";
  const [draft, setDraft] = useState<PermissionDraftState>(baseline);
  const [query, setQuery] = useState("");
  const [changedOnly, setChangedOnly] = useState(false);
  const [collapsedModules, setCollapsedModules] = useState<Record<string, boolean>>({});
  const [pendingProductSwitch, setPendingProductSwitch] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);

  useEffect(() => {
    setDraft(baseline);
    setQuery("");
    setChangedOnly(false);
    setPendingProductSwitch(null);
    setSaveError(null);
  }, [baseline, product.productCode, open]);

  const diff = useMemo(
    () =>
      computePermissionDiff(
        baseline,
        draft,
        product.productCode,
        scope === "UNIT" ? activeEmployees : []
      ),
    [baseline, draft, product.productCode, scope, activeEmployees]
  );

  const baselineFeatureSet = useMemo(() => new Set(baseline.features), [baseline.features]);
  const draftFeatureSet = useMemo(() => new Set(draft.features), [draft.features]);

  function toggleModuleAll(modCode: string, featureCodes: string[], selectAll: boolean) {
    setDraft((prev) => {
      const nextModules = new Set(prev.modules);
      const nextFeatures = new Set(prev.features);
      if (selectAll) {
        nextModules.add(modCode);
        for (const f of featureCodes) nextFeatures.add(f);
      } else {
        nextModules.delete(modCode);
        for (const f of featureCodes) nextFeatures.delete(f);
      }
      return {
        ...prev,
        modules: Array.from(nextModules),
        features: Array.from(nextFeatures)
      };
    });
  }

  function toggleFeature(modCode: string, modFeatureCodes: string[], featureCode: string) {
    setDraft((prev) => {
      const nextFeatures = new Set(prev.features);
      if (nextFeatures.has(featureCode)) {
        nextFeatures.delete(featureCode);
      } else {
        nextFeatures.add(featureCode);
      }
      const nextModules = new Set(prev.modules);
      const anySelected = modFeatureCodes.some((f) => nextFeatures.has(f));
      if (anySelected) {
        nextModules.add(modCode);
      } else {
        nextModules.delete(modCode);
      }
      return {
        ...prev,
        modules: Array.from(nextModules),
        features: Array.from(nextFeatures)
      };
    });
  }

  function requestSwitchProduct(nextCode: string) {
    if (nextCode === product.productCode || !onSwitchProduct) return;
    if (diff.hasChanges) {
      setPendingProductSwitch(nextCode);
    } else {
      onSwitchProduct(nextCode);
    }
  }

  async function handleSubmit() {
    setSaving(true);
    setSaveError(null);
    try {
      await onSave(draft);
      onClose();
    } catch (err) {
      setSaveError(err instanceof Error ? err.message : "Failed to save permissions");
    } finally {
      setSaving(false);
    }
  }

  const isHrmProduct = product.productCode.trim().toLowerCase() === "hrm";
  const normalizedQuery = query.trim().toLowerCase();
  const filteredModules = product.modules
    .map((mod) => {
      const modMatches =
        !normalizedQuery ||
        mod.name.toLowerCase().includes(normalizedQuery) ||
        mod.code.toLowerCase().includes(normalizedQuery);
      const features = mod.features.filter((f) => {
        const matchesQuery =
          modMatches ||
          f.name.toLowerCase().includes(normalizedQuery) ||
          f.code.toLowerCase().includes(normalizedQuery);
        if (!matchesQuery) return false;
        if (!changedOnly) return true;
        return baselineFeatureSet.has(f.code) !== draftFeatureSet.has(f.code);
      });
      return { mod, features };
    })
    .filter((entry) => entry.features.length > 0 || (!changedOnly && modMatchesFallback(entry.mod, normalizedQuery)));

  function modMatchesFallback(mod: ProductCatalogResponse["modules"][number], q: string) {
    return mod.features.length === 0 && (!q || mod.name.toLowerCase().includes(q));
  }

  const scopeBadge =
    scope === "UNIT" ? (
      <StatusBadge
        tone="blue"
        dot
        label={isVi ? `QUYỀN TOÀN ĐƠN VỊ · ${unitName}` : `UNIT SCOPE · ${unitName}`}
      />
    ) : (
      <StatusBadge
        tone="green"
        dot
        label={
          isVi
            ? `QUYỀN CÁ NHÂN · ${person?.fullName ?? ""}${person?.employeeCode ? ` (${person.employeeCode})` : ""}`
            : `PERSONAL SCOPE · ${person?.fullName ?? ""}`
        }
      />
    );

  const title =
    scope === "UNIT"
      ? isVi
        ? `Cấu hình gói phần mềm ${product.displayName}`
        : `Configure ${product.displayName} Unit Package`
      : isVi
        ? `Phân quyền ứng dụng cho ${person?.fullName ?? ""}`
        : `Application Permissions for ${person?.fullName ?? ""}`;

  const subtitle =
    scope === "UNIT"
      ? isVi
        ? `Áp dụng giới hạn phân hệ và chức năng cho toàn bộ nhân sự thuộc ${unitName}.`
        : `Controls enabled modules and features for all users in ${unitName}.`
      : isVi
        ? `${person?.email ?? ""} · Đơn vị ${unitName} · Chỉ thay đổi quyền của riêng nhân sự này.`
        : `${person?.email ?? ""} · Unit ${unitName} · Affects only this user.`;

  const addedCount = diff.addedFeatures.length + diff.addedModules.length;
  const removedCount = diff.removedFeatures.length + diff.removedModules.length;

  const reviewParts: string[] = [];
  if (diff.addedFeatures.length > 0) {
    reviewParts.push(
      isVi ? `Thêm ${diff.addedFeatures.length} chức năng` : `+${diff.addedFeatures.length} feature(s)`
    );
  }
  if (diff.removedFeatures.length > 0) {
    reviewParts.push(
      isVi ? `Bỏ ${diff.removedFeatures.length} chức năng` : `-${diff.removedFeatures.length} feature(s)`
    );
  }
  if (diff.enabledChanged) {
    reviewParts.push(
      draft.enabled
        ? isVi
          ? "Bật phần mềm"
          : "Enable app"
        : isVi
          ? "Tắt phần mềm"
          : "Disable app"
    );
  }
  if (diff.roleChanged && draft.appRole) {
    reviewParts.push(
      isVi
        ? `Đổi vai trò → ${humanizeAppRole(draft.appRole, "vi")}`
        : `Role → ${humanizeAppRole(draft.appRole, "en")}`
    );
  }

  const footer = (
    <div className="space-y-2.5">
      {saveError && (
        <div role="alert" className="wm-alert-error px-3 py-2 text-xs">
          {saveError}
        </div>
      )}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="min-w-0 text-xs">
          {!diff.hasChanges ? (
            <span className="text-[var(--text-muted)]">
              {isVi ? "Chưa có thay đổi." : "No changes yet."}
            </span>
          ) : (
            <div className="space-y-0.5">
              <div className="font-semibold text-[var(--text-primary)]">
                {reviewParts.join(" · ")}
              </div>
              {scope === "UNIT" && diff.affectedUserCount > 0 && (
                <div className="font-medium text-[var(--sem-amber-text)]">
                  {isVi
                    ? `Cảnh báo: ${diff.affectedUserCount} người bị ảnh hưởng (${diff.affectedUserNames
                        .slice(0, 3)
                        .join(", ")}${diff.affectedUserCount > 3 ? "…" : ""}).`
                    : `Impact: ${diff.affectedUserCount} active user(s) will lose removed access.`}
                </div>
              )}
              {scope === "PERSONAL" && (addedCount > 0 || removedCount > 0) && (
                <div className="text-[var(--text-secondary)]">
                  {isVi ? "Phạm vi tác động: 1 nhân sự." : "Impact scope: 1 person."}
                </div>
              )}
            </div>
          )}
        </div>
        <div className="flex shrink-0 items-center justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            disabled={saving || busy}
            className="wm-btn-secondary h-9 px-3.5 text-xs"
          >
            {isVi ? "Hủy" : "Cancel"}
          </button>
          <button
            type="button"
            disabled={!diff.hasChanges || saving || busy}
            onClick={() => void handleSubmit()}
            className="wm-btn-primary h-9 px-4 text-xs"
          >
            {saving || busy
              ? isVi
                ? "Đang lưu..."
                : "Saving..."
              : scope === "UNIT"
                ? isVi
                  ? "Lưu quyền đơn vị"
                  : "Save unit permissions"
                : isVi
                  ? "Lưu quyền cá nhân"
                  : "Save permissions"}
          </button>
        </div>
      </div>
    </div>
  );

  return (
    <InspectorSheet
      open={open}
      title={title}
      subtitle={subtitle}
      scopeBadge={scopeBadge}
      scopeTone={scope === "UNIT" ? "unit" : "personal"}
      dirty={diff.hasChanges}
      onClose={onClose}
      footer={footer}
      locale={locale}
    >
      <div className="space-y-4">
        {/* Scope-specific top controls */}
        <div className="rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3.5 space-y-3">
          {scope === "PERSONAL" && availableProducts && availableProducts.length > 1 && onSwitchProduct && (
            <div className="grid gap-3 sm:grid-cols-2">
              <div className="space-y-1 text-xs">
                <span className="block font-medium text-[var(--text-secondary)]">
                  {isVi ? "Phần mềm áp dụng" : "Application"}
                </span>
                <SelectMenu
                  ariaLabel={isVi ? "Phần mềm áp dụng" : "Application"}
                  value={product.productCode}
                  onChange={(val) => requestSwitchProduct(val)}
                  options={availableProducts.map((p) => ({
                    value: p.productCode,
                    label: p.displayName
                  }))}
                  className="h-9 text-xs"
                />
              </div>

              {!isHrmProduct && (
                <div className="space-y-1 text-xs">
                  <span className="block font-medium text-[var(--text-secondary)]">
                    {isVi ? "Vai trò trong phần mềm" : "Application role"}
                  </span>
                  <SelectMenu
                    ariaLabel={isVi ? "Vai trò trong phần mềm" : "Application role"}
                    value={draft.appRole ?? "EMPLOYEE"}
                    onChange={(val) => setDraft((prev) => ({ ...prev, appRole: val }))}
                    options={APP_ROLE_OPTIONS.map((role) => ({
                      value: role,
                      label: humanizeAppRole(role, locale)
                    }))}
                    className="h-9 text-xs"
                  />
                </div>
              )}
            </div>
          )}

          {scope === "PERSONAL" && isHrmProduct && (
            <div className="rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3 text-xs text-[var(--text-secondary)] space-y-2">
              <div className="font-semibold text-[var(--text-primary)]">
                {isVi
                  ? "Phân quyền chi tiết QHRM được quản lý trực tiếp trong QHRM"
                  : "Fine-grained QHRM roles are managed directly inside QHRM"}
              </div>
              <p className="m-0">
                {isVi
                  ? "Tại SSO chỉ quản lý quyền truy cập phần mềm, gói phân hệ và Quản trị ứng dụng (App Admin). Để phân quyền C&B, HR đa pháp nhân, Trưởng khối hoặc ủy quyền duyệt đơn, mở mục Phân quyền trong QHRM."
                  : "SSO governs product ceiling and App Admins. Configure multi-entity HR/Payroll roles, department subtrees, and approval delegations inside QHRM Settings."}
              </p>
              <a
                href="https://hrm.qtsgroup.vn/settings"
                target="_blank"
                rel="noopener noreferrer"
                className="wm-btn-secondary inline-flex h-8 px-3 text-xs"
              >
                {isVi ? "Mở Phân quyền trong QHRM ↗" : "Open QHRM Permissions ↗"}
              </a>
            </div>
          )}

          {scope === "PERSONAL" && !isHrmProduct && (!availableProducts || availableProducts.length <= 1) && (
            <div className="max-w-xs space-y-1 text-xs">
              <span className="block font-medium text-[var(--text-secondary)]">
                {isVi ? "Vai trò trong phần mềm" : "Application role"}
              </span>
              <SelectMenu
                ariaLabel={isVi ? "Vai trò trong phần mềm" : "Application role"}
                value={draft.appRole ?? "EMPLOYEE"}
                onChange={(val) => setDraft((prev) => ({ ...prev, appRole: val }))}
                options={APP_ROLE_OPTIONS.map((role) => ({
                  value: role,
                  label: humanizeAppRole(role, locale)
                }))}
                className="h-9 text-xs"
              />
            </div>
          )}

          {pendingProductSwitch && onSwitchProduct && (
            <div
              role="alert"
              className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] px-3 py-2 text-xs text-[var(--sem-amber-text)]"
            >
              <span>
                {isVi
                  ? "Chuyển phần mềm sẽ bỏ các thay đổi chưa lưu của phần mềm hiện tại."
                  : "Switching applications will discard unsaved changes."}
              </span>
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => setPendingProductSwitch(null)}
                  className="wm-btn-secondary h-7 px-2 text-xs"
                >
                  {isVi ? "Ở lại" : "Stay"}
                </button>
                <button
                  type="button"
                  onClick={() => {
                    const target = pendingProductSwitch;
                    setPendingProductSwitch(null);
                    onSwitchProduct(target);
                  }}
                  className="wm-btn-danger h-7 px-2 text-xs"
                >
                  {isVi ? "Chuyển phần mềm" : "Switch app"}
                </button>
              </div>
            </div>
          )}

          <label className="flex items-center gap-2.5 text-sm font-medium text-[var(--text-primary)] cursor-pointer">
            <input
              type="checkbox"
              checked={draft.enabled}
              onChange={(e) => setDraft((prev) => ({ ...prev, enabled: e.target.checked }))}
              className="h-4 w-4 rounded"
            />
            <span>
              {scope === "UNIT"
                ? isVi
                  ? `Kích hoạt ${product.displayName} cho đơn vị ${unitName}`
                  : `Enable ${product.displayName} for ${unitName}`
                : isVi
                  ? `Cho phép truy cập ${product.displayName}`
                  : `Allow access to ${product.displayName}`}
            </span>
          </label>
        </div>

        {/* Search & Changed-only toolbar */}
        <div className="flex flex-wrap items-center gap-2">
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder={
              isVi ? "Tìm phân hệ hoặc chức năng..." : "Search modules or features..."
            }
            className="wm-input flex-1 min-w-[12rem] h-9 text-xs"
          />
          <button
            type="button"
            onClick={() => setChangedOnly((prev) => !prev)}
            aria-pressed={changedOnly}
            className={
              changedOnly
                ? "wm-btn-primary h-9 px-3 text-xs"
                : "wm-btn-secondary h-9 px-3 text-xs"
            }
          >
            {isVi ? "Chỉ xem thay đổi" : "Changed only"}
          </button>
        </div>

        {/* Collapsible module groups */}
        {filteredModules.length === 0 ? (
          <div className="rounded-xl border border-[var(--border-subtle)] p-6 text-center text-xs text-[var(--text-secondary)]">
            {changedOnly
              ? isVi
                ? "Chưa có chức năng nào thay đổi."
                : "No modified permissions."
              : isVi
                ? "Không tìm thấy phân hệ hoặc chức năng phù hợp."
                : "No matching modules or features."}
          </div>
        ) : (
          <div className="space-y-2.5">
            {filteredModules.map(({ mod, features }) => {
              const allFeatureCodes = mod.features.map((f) => f.code);
              const progress = computeModuleProgress(mod, draft.features, draft.modules);
              const isCollapsed = Boolean(collapsedModules[mod.code]);
              return (
                <section
                  key={mod.code}
                  className="rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-card)] overflow-hidden"
                >
                  <div className="flex items-center justify-between gap-2 bg-[var(--surface-inset)] px-3.5 py-2.5">
                    <div className="flex items-center gap-2.5 min-w-0">
                      <input
                        type="checkbox"
                        aria-label={mod.name}
                        checked={progress.state === "all"}
                        ref={(el) => {
                          if (el) el.indeterminate = progress.state === "partial";
                        }}
                        onChange={(e) =>
                          toggleModuleAll(mod.code, allFeatureCodes, e.target.checked)
                        }
                        className="h-4 w-4 shrink-0 rounded"
                      />
                      <button
                        type="button"
                        onClick={() =>
                          setCollapsedModules((prev) => ({
                            ...prev,
                            [mod.code]: !prev[mod.code]
                          }))
                        }
                        className="flex items-center gap-2 border-0 bg-transparent p-0 text-left text-sm font-semibold text-[var(--text-primary)] cursor-pointer"
                      >
                        <span className="truncate">{mod.name}</span>
                      </button>
                    </div>
                    <div className="flex items-center gap-2 shrink-0">
                      <span className="text-xs font-medium text-[var(--text-secondary)] tabular-nums">
                        {isVi
                          ? `${progress.selectedCount}/${progress.totalCount} đã chọn`
                          : `${progress.selectedCount}/${progress.totalCount} selected`}
                      </span>
                      <button
                        type="button"
                        onClick={() =>
                          setCollapsedModules((prev) => ({
                            ...prev,
                            [mod.code]: !prev[mod.code]
                          }))
                        }
                        className="wm-btn-secondary h-7 px-2 text-xs"
                      >
                        {isCollapsed ? "+" : "−"}
                      </button>
                    </div>
                  </div>

                  {!isCollapsed && features.length > 0 && (
                    <div className="grid gap-1.5 p-3 sm:grid-cols-2">
                      {features.map((feat) => {
                        const checked = draftFeatureSet.has(feat.code);
                        const wasChecked = baselineFeatureSet.has(feat.code);
                        const isModified = checked !== wasChecked;
                        return (
                          <label
                            key={feat.code}
                            className={`flex items-start gap-2 rounded-lg border px-2.5 py-2 text-xs cursor-pointer transition-colors ${
                              isModified
                                ? "border-[var(--accent-soft-border)] bg-[var(--accent-soft-bg)]"
                                : "border-transparent hover:bg-[var(--surface-hover)]"
                            }`}
                          >
                            <input
                              type="checkbox"
                              checked={checked}
                              onChange={() =>
                                toggleFeature(mod.code, allFeatureCodes, feat.code)
                              }
                              className="mt-0.5 h-3.5 w-3.5 shrink-0 rounded"
                            />
                            <span className="min-w-0 leading-snug text-[var(--text-primary)]">
                              {feat.name}
                              {isModified && (
                                <span className="ml-1.5 font-semibold text-[var(--accent-soft-text)]">
                                  {checked
                                    ? isVi
                                      ? "(+Thêm)"
                                      : "(+Added)"
                                    : isVi
                                      ? "(−Bỏ)"
                                      : "(−Removed)"}
                                </span>
                              )}
                            </span>
                          </label>
                        );
                      })}
                    </div>
                  )}
                </section>
              );
            })}
          </div>
        )}
      </div>
    </InspectorSheet>
  );
}
