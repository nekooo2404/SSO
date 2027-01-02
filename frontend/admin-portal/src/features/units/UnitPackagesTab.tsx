import { type FormEvent, useEffect, useMemo, useState } from "react";
import { apiClient } from "../../api/client";
import type {
  ProductCatalogResponse,
  TenantGovernanceOverview
} from "../../api/types";
import { StatusBadge } from "../../components/ui/StatusBadge";
import { formatVietnamDate } from "../../domain/audit";
import type { PermissionDraftState } from "../../domain/permissions";
import type { Locale } from "../../i18n/messages";
import { PermissionInspectorSheet } from "../permissions/PermissionInspectorSheet";

interface UnitPackagesTabProps {
  locale: Locale;
  isGlobalAdmin: boolean;
  overview: TenantGovernanceOverview;
  catalog: ProductCatalogResponse[];
  onRefresh: () => Promise<void>;
  onNotice: (msg: string | null) => void;
  onError: (msg: string | null) => void;
}

export function UnitPackagesTab({
  locale,
  isGlobalAdmin,
  overview,
  catalog,
  onRefresh,
  onNotice,
  onError
}: UnitPackagesTabProps) {
  const isVi = locale === "vi";
  const [inspectProduct, setInspectProduct] = useState<ProductCatalogResponse | null>(null);

  // Commercial profile form (explicit unlimited toggle, dd/mm/yyyy preview, NO duplicate logo/color fields!)
  const [unlimitedSeats, setUnlimitedSeats] = useState(
    overview.commercial?.seatLimit === null || overview.commercial?.seatLimit === undefined
  );
  const [seatLimit, setSeatLimit] = useState(
    overview.commercial?.seatLimit ? String(overview.commercial.seatLimit) : "50"
  );
  const [expiresDate, setExpiresDate] = useState(
    overview.commercial?.expiresAt ? overview.commercial.expiresAt.slice(0, 10) : ""
  );
  const [graceDays, setGraceDays] = useState(String(overview.commercial?.gracePeriodDays ?? 7));
  const [domains, setDomains] = useState(
    () => (overview.commercial?.allowedEmailDomains ?? []).join(", ")
  );
  const [savingCommercial, setSavingCommercial] = useState(false);

  const commercialDomainsKey = (overview.commercial?.allowedEmailDomains ?? []).join(", ");
  useEffect(() => {
    setUnlimitedSeats(
      overview.commercial?.seatLimit === null || overview.commercial?.seatLimit === undefined
    );
    setSeatLimit(overview.commercial?.seatLimit ? String(overview.commercial.seatLimit) : "50");
    setExpiresDate(overview.commercial?.expiresAt ? overview.commercial.expiresAt.slice(0, 10) : "");
    setGraceDays(String(overview.commercial?.gracePeriodDays ?? 7));
    setDomains(commercialDomainsKey);
  }, [
    overview.tenantId,
    overview.commercial?.seatLimit,
    overview.commercial?.expiresAt,
    overview.commercial?.gracePeriodDays,
    commercialDomainsKey
  ]);

  const entitlementByCode = useMemo(() => {
    const map = new Map(overview.entitlements.map((e) => [e.productCode, e]));
    return map;
  }, [overview.entitlements]);

  // Sort active/enabled products BEFORE unenabled products
  const sortedCatalog = useMemo(() => {
    return [...catalog].sort((a, b) => {
      const aOn = entitlementByCode.get(a.productCode)?.enabled ? 1 : 0;
      const bOn = entitlementByCode.get(b.productCode)?.enabled ? 1 : 0;
      if (aOn !== bOn) return bOn - aOn;
      return a.displayName.localeCompare(b.displayName);
    });
  }, [catalog, entitlementByCode]);

  const computedGraceEnd = useMemo(() => {
    if (!expiresDate) return null;
    const base = new Date(`${expiresDate}T00:00:00Z`);
    if (Number.isNaN(base.getTime())) return null;
    const days = Math.max(0, Number(graceDays) || 0);
    const end = new Date(base.getTime() + days * 24 * 60 * 60 * 1000);
    return formatVietnamDate(end.toISOString());
  }, [expiresDate, graceDays]);

  async function handleSaveProductEntitlement(draft: PermissionDraftState) {
    if (!inspectProduct) return;
    onError(null);
    onNotice(null);
    await apiClient.upsertTenantEntitlement(overview.tenantId, inspectProduct.productCode, {
      productCode: inspectProduct.productCode,
      enabled: draft.enabled,
      enabledModules: draft.modules,
      enabledFeatures: draft.features
    });
    onNotice(
      isVi
        ? `Đã cập nhật gói phần mềm ${inspectProduct.displayName} cho ${overview.tenantDisplayName}.`
        : `Updated ${inspectProduct.displayName} package for ${overview.tenantDisplayName}.`
    );
    await onRefresh();
  }

  async function handleSaveCommercial(e: FormEvent) {
    e.preventDefault();
    setSavingCommercial(true);
    onError(null);
    onNotice(null);
    try {
      const parsedDomains = domains
        .split(",")
        .map((d) => d.trim().toLowerCase())
        .filter(Boolean);
      await apiClient.updateCommercialProfile(overview.tenantId, {
        seatLimit: unlimitedSeats ? null : Math.max(1, Number(seatLimit) || 1),
        expiresAt: expiresDate ? `${expiresDate}T23:59:59Z` : null,
        gracePeriodDays: Math.max(0, Number(graceDays) || 0),
        allowedEmailDomains: parsedDomains,
        logoUrl: overview.commercial?.logoUrl ?? null,
        primaryColor: overview.commercial?.primaryColor ?? null
      });
      onNotice(isVi ? "Đã lưu cấu hình gói thương mại." : "Commercial profile saved.");
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : "Failed to save commercial profile");
    } finally {
      setSavingCommercial(false);
    }
  }

  const activeEntitlement = inspectProduct ? entitlementByCode.get(inspectProduct.productCode) : null;

  const inspectBaseline = useMemo(
    () => ({
      enabled: Boolean(activeEntitlement?.enabled),
      modules: activeEntitlement?.enabledModules ?? [],
      features: activeEntitlement?.enabledFeatures ?? []
    }),
    [activeEntitlement?.enabled, activeEntitlement?.enabledModules, activeEntitlement?.enabledFeatures]
  );

  return (
    <div className="space-y-6">
      {/* Software Products List (Enabled First) */}
      <section className="space-y-3">
        <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
          {isVi ? "Phần mềm, phân hệ và chức năng được cấp" : "Entitled Applications & Modules"}
        </h2>
        <div className="grid gap-3 md:grid-cols-2">
          {sortedCatalog.map((prod) => {
            const ent = entitlementByCode.get(prod.productCode);
            const isEnabled = Boolean(ent?.enabled);
            return (
              <article
                key={prod.productCode}
                data-testid="unit-product-card"
                className="wm-card p-4 flex flex-col justify-between gap-3"
              >
                <div className="space-y-1.5">
                  <div className="flex items-start justify-between gap-2">
                    <h3 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                      {prod.displayName}
                    </h3>
                    <StatusBadge
                      tone={isEnabled ? "green" : "neutral"}
                      dot={isEnabled}
                      label={
                        isEnabled
                          ? isVi
                            ? "Đang kích hoạt"
                            : "Enabled"
                          : isVi
                            ? "Chưa kích hoạt"
                            : "Not enabled"
                      }
                    />
                  </div>
                  <p className="m-0 text-xs text-[var(--text-secondary)]">
                    {isEnabled
                      ? isVi
                        ? `${ent?.enabledModules.length ?? 0} phân hệ · ${ent?.enabledFeatures.length ?? 0} chức năng đang mở cho đơn vị`
                        : `${ent?.enabledModules.length ?? 0} modules · ${ent?.enabledFeatures.length ?? 0} features enabled`
                      : prod.description || (isVi ? "Chưa cấp quyền cho đơn vị này." : "Not provisioned for this unit.")}
                  </p>
                </div>
                {isGlobalAdmin && (
                  <div className="flex justify-end">
                    <button
                      type="button"
                      onClick={() => setInspectProduct(prod)}
                      className="wm-btn-secondary h-8 px-3 text-xs"
                    >
                      {isVi ? "Cấu hình quyền đơn vị" : "Configure unit package"}
                    </button>
                  </div>
                )}
              </article>
            );
          })}
        </div>
      </section>

      {/* Commercial Profile (Global Admin only, strictly NO duplicate Logo/Color fields per A18) */}
      {isGlobalAdmin && (
        <section className="wm-card p-5 space-y-4">
          <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
            {isVi ? "Giới hạn gói & Tên miền email" : "Plan Limits & Email Domains"}
          </h2>

          <form onSubmit={(e) => void handleSaveCommercial(e)} className="space-y-4">
            <div className="grid gap-4 sm:grid-cols-3">
              <div className="space-y-2 text-xs">
                <span className="block font-medium text-[var(--text-secondary)]">
                  {isVi ? "Giới hạn nhân sự hoạt động" : "Active seat limit"}
                </span>
                <label className="flex items-center gap-2 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={unlimitedSeats}
                    onChange={(e) => setUnlimitedSeats(e.target.checked)}
                    className="h-4 w-4 rounded"
                  />
                  <span>{isVi ? "Không giới hạn" : "Unlimited"}</span>
                </label>
                {!unlimitedSeats && (
                  <input
                    type="number"
                    min={1}
                    value={seatLimit}
                    onChange={(e) => setSeatLimit(e.target.value)}
                    className="wm-input h-9 text-xs tabular-nums"
                  />
                )}
              </div>

              <label className="block space-y-1 text-xs">
                <span className="font-medium text-[var(--text-secondary)]">
                  {isVi ? "Ngày hết hạn gói (dd/mm/yyyy)" : "Plan expiration date"}
                </span>
                <input
                  type="date"
                  value={expiresDate}
                  onChange={(e) => setExpiresDate(e.target.value)}
                  className="wm-input h-9 text-xs"
                />
                {expiresDate && (
                  <span className="block text-[11px] text-[var(--text-muted)]">
                    {isVi ? "Hiển thị:" : "Formatted:"} {formatVietnamDate(`${expiresDate}T00:00:00Z`)}
                  </span>
                )}
              </label>

              <label className="block space-y-1 text-xs">
                <span className="font-medium text-[var(--text-secondary)]">
                  {isVi ? "Số ngày ân hạn sau hết hạn" : "Grace period (days)"}
                </span>
                <input
                  type="number"
                  min={0}
                  max={90}
                  value={graceDays}
                  onChange={(e) => setGraceDays(e.target.value)}
                  className="wm-input h-9 text-xs tabular-nums"
                />
                {computedGraceEnd && (
                  <span className="block text-[11px] text-[var(--text-muted)]">
                    {isVi ? `Hết ân hạn vào ${computedGraceEnd}` : `Grace ends ${computedGraceEnd}`}
                  </span>
                )}
              </label>
            </div>

            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi
                  ? "Tên miền email nhận diện tự động (phân cách dấu phẩy)"
                  : "Auto-discovery email domains (comma-separated)"}
              </span>
              <input
                type="text"
                value={domains}
                onChange={(e) => setDomains(e.target.value)}
                placeholder="qtsgroup.vn, subsidiary.vn"
                className="wm-input h-9 text-xs"
              />
            </label>

            <div className="flex justify-end">
              <button
                type="submit"
                disabled={savingCommercial}
                className="wm-btn-primary h-9 px-4 text-xs"
              >
                {savingCommercial
                  ? isVi
                    ? "Đang lưu..."
                    : "Saving..."
                  : isVi
                    ? "Lưu gói thương mại"
                    : "Save commercial profile"}
              </button>
            </div>
          </form>
        </section>
      )}

      {inspectProduct && (
        <PermissionInspectorSheet
          open
          scope="UNIT"
          locale={locale}
          unitName={overview.tenantDisplayName}
          product={inspectProduct}
          baseline={inspectBaseline}
          activeEmployees={overview.employees}
          onClose={() => setInspectProduct(null)}
          onSave={handleSaveProductEntitlement}
        />
      )}
    </div>
  );
}
