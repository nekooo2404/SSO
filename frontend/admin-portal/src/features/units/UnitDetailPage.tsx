import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../../api/client";
import type {
  AdminMeResponse,
  ProductCatalogResponse,
  SiloDeploymentView,
  TenantGovernanceOverview,
  TenantHrmConfigView,
  TenantResponse
} from "../../api/types";
import { RefreshArrowsIcon } from "../../components/Icons";
import { ScopeBanner } from "../../components/ui/ScopeBanner";
import { SegmentedControl, type SegmentOption } from "../../components/ui/SegmentedControl";
import { StatusBadge } from "../../components/ui/StatusBadge";
import type { UnitDetailTab } from "../../domain/navigation";
import type { Locale } from "../../i18n/messages";
import { UnitOverviewTab } from "./UnitOverviewTab";
import { UnitPackagesTab } from "./UnitPackagesTab";
import { UnitBrandingMfaTab } from "./UnitBrandingMfaTab";
import { UnitIntegrationsTab } from "./UnitIntegrationsTab";

interface UnitDetailPageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
  tenantId: string;
  activeTab: UnitDetailTab;
  onChangeTab: (tab: UnitDetailTab) => void;
  onBackToList?: () => void;
}

export function UnitDetailPage({
  locale,
  currentUser,
  tenantId,
  activeTab,
  onChangeTab,
  onBackToList
}: UnitDetailPageProps) {
  const isVi = locale === "vi";
  const isGlobalScope = Boolean(currentUser?.global);
  const isGlobalAdmin = currentUser?.role === "GLOBAL_ADMIN";
  const canEditBranding = currentUser?.role !== "SECURITY_APPROVER";

  const [overview, setOverview] = useState<TenantGovernanceOverview | null>(null);
  const [catalog, setCatalog] = useState<ProductCatalogResponse[]>([]);
  const [tenantMeta, setTenantMeta] = useState<TenantResponse | null>(null);
  const [hrmConfig, setHrmConfig] = useState<TenantHrmConfigView | null>(null);
  const [silo, setSilo] = useState<SiloDeploymentView | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (!tenantId) return;
    setLoading(true);
    setError(null);
    try {
      // Fetch all unit resources in parallel before committing state so child tabs never initialize blank/stale
      const [gov, cat, tenants, hrmList, siloList] = await Promise.all([
        apiClient.getTenantGovernance(tenantId),
        apiClient.listProductCatalog(),
        isGlobalScope ? apiClient.listTenants().catch(() => []) : Promise.resolve([]),
        isGlobalAdmin ? apiClient.listHrmConfigs().catch(() => []) : Promise.resolve([]),
        isGlobalAdmin ? apiClient.listSilos().catch(() => []) : Promise.resolve([])
      ]);
      setOverview(gov);
      setCatalog(cat);
      setTenantMeta(isGlobalScope ? tenants.find((t) => t.id === tenantId) ?? null : null);
      setHrmConfig(isGlobalAdmin ? hrmList.find((c) => c.tenantId === tenantId) ?? null : null);
      setSilo(isGlobalAdmin ? siloList.find((s) => s.tenantId === tenantId) ?? null : null);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load unit details");
    } finally {
      setLoading(false);
    }
  }, [tenantId, isGlobalAdmin, isGlobalScope]);

  useEffect(() => {
    void load();
  }, [load]);

  const tabOptions: Array<SegmentOption<UnitDetailTab>> = isGlobalAdmin
    ? [
        { value: "overview", label: isVi ? "Tổng quan" : "Overview" },
        { value: "packages", label: isVi ? "Gói phần mềm" : "Packages" },
        { value: "branding", label: isVi ? "Thương hiệu & Bảo mật" : "Branding & Security" },
        { value: "integrations", label: isVi ? "Kết nối nâng cao" : "Integrations" }
      ]
    : [
        { value: "overview", label: isVi ? "Tổng quan" : "Overview" },
        { value: "packages", label: isVi ? "Gói phần mềm" : "Packages" },
        { value: "branding", label: isVi ? "Thương hiệu & Bảo mật" : "Branding & Security" }
      ];

  const effectiveTab: UnitDetailTab =
    !isGlobalAdmin && activeTab === "integrations" ? "overview" : activeTab;

  return (
    <div className="wm-enter space-y-5">
      {/* Sticky Apple Vibrancy Scope Banner so admin ALWAYS knows which unit they are editing */}
      <ScopeBanner
        eyebrow={isGlobalScope ? (isVi ? "Đang quản lý đơn vị" : "Managing unit") : isVi ? "Đơn vị của tôi" : "My unit"}
        title={overview?.tenantDisplayName ?? tenantMeta?.displayName ?? tenantId}
        subtitle={
          overview
            ? `${isVi ? "Mã đơn vị" : "Unit ID"}: ${overview.tenantSlug} · ${
                overview.activeProductCount
              } ${isVi ? "phần mềm đang bật" : "active app(s)"}`
            : undefined
        }
        badges={
          overview ? (
            <StatusBadge
              tone={
                overview.commercial?.commercialStatus === "READ_ONLY"
                  ? "red"
                  : overview.commercial?.commercialStatus === "GRACE_PERIOD"
                    ? "amber"
                    : "green"
              }
              dot
              label={
                overview.commercial?.commercialStatus === "GRACE_PERIOD"
                  ? isVi
                    ? "Đang ân hạn"
                    : "Grace period"
                  : overview.commercial?.commercialStatus === "READ_ONLY"
                    ? isVi
                      ? "Chỉ đọc"
                      : "Read-only"
                    : isVi
                      ? "Đang hoạt động"
                      : "Active"
              }
            />
          ) : undefined
        }
        actions={
          <>
            {isGlobalScope && onBackToList && (
              <button
                type="button"
                onClick={onBackToList}
                className="wm-btn-secondary h-8 px-3 text-xs"
              >
                {isVi ? "← Danh sách đơn vị" : "← All units"}
              </button>
            )}
            <button
              type="button"
              onClick={() => void load()}
              disabled={loading}
              className="wm-btn-secondary h-8 px-3 text-xs"
            >
              <RefreshArrowsIcon className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} />
              <span>{isVi ? "Làm mới" : "Refresh"}</span>
            </button>
          </>
        }
      />

      <SegmentedControl<UnitDetailTab>
        ariaLabel={isVi ? "Các mục cấu hình đơn vị" : "Unit configuration sections"}
        value={effectiveTab}
        options={tabOptions}
        onChange={onChangeTab}
      />

      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}
      {notice && (
        <div role="status" className="wm-alert-success px-4 py-3 text-sm">
          {notice}
        </div>
      )}

      {loading && !overview ? (
        <div className="space-y-3">
          <div className="wm-skeleton h-28 w-full" />
          <div className="wm-skeleton h-40 w-full" />
        </div>
      ) : overview ? (
        <>
          {effectiveTab === "overview" && (
            <UnitOverviewTab
              locale={locale}
              isGlobalAdmin={isGlobalAdmin}
              overview={overview}
              onRefresh={load}
              onNotice={setNotice}
              onError={setError}
              onGoToTab={onChangeTab}
            />
          )}
          {effectiveTab === "packages" && (
            <UnitPackagesTab
              locale={locale}
              isGlobalAdmin={isGlobalAdmin}
              overview={overview}
              catalog={catalog}
              onRefresh={load}
              onNotice={setNotice}
              onError={setError}
            />
          )}
          {effectiveTab === "branding" && (
            <UnitBrandingMfaTab
              locale={locale}
              overview={overview}
              tenantMeta={tenantMeta}
              canEditBranding={canEditBranding}
              onRefresh={load}
              onNotice={setNotice}
              onError={setError}
            />
          )}
          {effectiveTab === "integrations" && isGlobalAdmin && (
            <UnitIntegrationsTab
              locale={locale}
              tenantId={tenantId}
              unitName={overview.tenantDisplayName}
              unitSlug={overview.tenantSlug}
              hrmConfig={hrmConfig}
              silo={silo}
              onRefresh={load}
              onNotice={setNotice}
              onError={setError}
            />
          )}
        </>
      ) : null}
    </div>
  );
}
