import { type FormEvent, useCallback, useEffect, useMemo, useState } from "react";
import { ApiError, StepUpRequiredError, apiClient } from "../api/client";
import type {
  AdminMeResponse,
  EmployeeGovernanceView,
  ProductCatalogResponse,
  TenantGovernanceOverview,
  TenantResponse
} from "../api/types";
import { ModalDialog } from "../components/ModalDialog";
import { messages, type Locale } from "../i18n/messages";

interface GovernancePageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
}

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

export function GovernancePage({ locale, currentUser }: GovernancePageProps) {
  const m = messages[locale];
  const isGlobalAdmin = currentUser?.role === "GLOBAL_ADMIN";
  const canManageCompany =
    currentUser?.role === "GLOBAL_ADMIN" || currentUser?.role === "TENANT_ADMIN";

  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [selectedTenantId, setSelectedTenantId] = useState<string>(currentUser?.tenantId ?? "");
  const [catalog, setCatalog] = useState<ProductCatalogResponse[]>([]);
  const [overview, setOverview] = useState<TenantGovernanceOverview | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  // Provision Company Owner modal
  const [ownerModalOpen, setOwnerModalOpen] = useState(false);
  const [ownerCode, setOwnerCode] = useState("OWNER-001");
  const [ownerEmail, setOwnerEmail] = useState("");
  const [ownerFirstName, setOwnerFirstName] = useState("");
  const [ownerLastName, setOwnerLastName] = useState("");

  // Global Admin: Configure Product Entitlement modal
  const [configProduct, setConfigProduct] = useState<ProductCatalogResponse | null>(null);
  const [cfgEnabled, setCfgEnabled] = useState(true);
  const [cfgModules, setCfgModules] = useState<string[]>([]);
  const [cfgFeatures, setCfgFeatures] = useState<string[]>([]);

  // Company Owner: Delegate App Admins modal
  const [delegateProductCode, setDelegateProductCode] = useState<string | null>(null);
  const [selectedAdminIds, setSelectedAdminIds] = useState<string[]>([]);

  // Core HRM: Add Employee modal
  const [addEmpOpen, setAddEmpOpen] = useState(false);
  const [empCode, setEmpCode] = useState("");
  const [empEmail, setEmpEmail] = useState("");
  const [empFirstName, setEmpFirstName] = useState("");
  const [empLastName, setEmpLastName] = useState("");

  // Core HRM: Manage Employee App Grants modal
  const [grantEmployee, setGrantEmployee] = useState<EmployeeGovernanceView | null>(null);
  const [grantProductCode, setGrantProductCode] = useState("");
  const [grantAppRole, setGrantAppRole] = useState("EMPLOYEE");
  const [grantActive, setGrantActive] = useState(true);
  const [grantModules, setGrantModules] = useState<string[]>([]);
  const [grantFeatures, setGrantFeatures] = useState<string[]>([]);

  const loadBootstrap = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [catList, tenantList] = await Promise.all([
        apiClient.listProductCatalog(),
        isGlobalAdmin ? apiClient.listTenants() : Promise.resolve<TenantResponse[]>([])
      ]);
      setCatalog(catList);
      setTenants(tenantList);

      const activeTenants = tenantList.filter((t) => t.status === "ACTIVE");
      const targetId =
        selectedTenantId ||
        currentUser?.tenantId ||
        activeTenants[0]?.id ||
        tenantList[0]?.id ||
        "";
      if (targetId && targetId !== selectedTenantId) {
        setSelectedTenantId(targetId);
      }
      if (targetId) {
        const ov = await apiClient.getTenantGovernance(targetId);
        setOverview(ov);
      } else {
        setOverview(null);
      }
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setLoading(false);
    }
  }, [currentUser?.tenantId, isGlobalAdmin, selectedTenantId]);

  const reloadOverview = useCallback(
    async (tenantId: string) => {
      if (!tenantId) {
        setOverview(null);
        return;
      }
      setLoading(true);
      setError(null);
      try {
        const ov = await apiClient.getTenantGovernance(tenantId);
        setOverview(ov);
      } catch (err) {
        if (!(err instanceof StepUpRequiredError)) {
          setError(err instanceof ApiError ? err.message : String(err));
        }
      } finally {
        setLoading(false);
      }
    },
    []
  );

  useEffect(() => {
    void loadBootstrap();
  }, [loadBootstrap]);

  const entitlementByProduct = useMemo(() => {
    const map = new Map<string, TenantGovernanceOverview["entitlements"][number]>();
    for (const ent of overview?.entitlements ?? []) {
      map.set(ent.productCode, ent);
    }
    return map;
  }, [overview]);

  const entitledProducts = useMemo(
    () => (overview?.entitlements ?? []).filter((e) => e.enabled),
    [overview]
  );

  function openConfigureProduct(product: ProductCatalogResponse) {
    const existing = entitlementByProduct.get(product.productCode);
    setConfigProduct(product);
    if (existing) {
      setCfgEnabled(existing.enabled);
      setCfgModules([...existing.enabledModules]);
      setCfgFeatures([...existing.enabledFeatures]);
    } else {
      const allMods = product.modules.map((mod) => mod.code);
      const allFeats = product.modules.flatMap((mod) => mod.features.map((f) => f.code));
      setCfgEnabled(true);
      setCfgModules(allMods);
      setCfgFeatures(allFeats);
    }
    setError(null);
    setNotice(null);
  }

  function toggleConfigModule(modCode: string, featureCodes: string[]) {
    setCfgModules((prev) => {
      const has = prev.includes(modCode);
      if (has) {
        setCfgFeatures((fPrev) => fPrev.filter((f) => !featureCodes.includes(f)));
        return prev.filter((c) => c !== modCode);
      }
      setCfgFeatures((fPrev) => Array.from(new Set([...fPrev, ...featureCodes])));
      return [...prev, modCode];
    });
  }

  function toggleConfigFeature(modCode: string, featCode: string) {
    setCfgFeatures((prev) => {
      const has = prev.includes(featCode);
      if (has) {
        return prev.filter((f) => f !== featCode);
      }
      setCfgModules((mPrev) => (mPrev.includes(modCode) ? mPrev : [...mPrev, modCode]));
      return [...prev, featCode];
    });
  }

  async function handleSaveEntitlement(e: FormEvent) {
    e.preventDefault();
    if (!configProduct || !selectedTenantId) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await apiClient.upsertTenantEntitlement(
        selectedTenantId,
        configProduct.productCode,
        {
          productCode: configProduct.productCode,
          enabled: cfgEnabled,
          enabledModules: cfgEnabled ? cfgModules : [],
          enabledFeatures: cfgEnabled ? cfgFeatures : []
        }
      );
      setOverview(updated);
      setConfigProduct(null);
      setNotice(m.governance.savedSuccess);
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  async function handleProvisionOwner(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await apiClient.provisionCompanyOwner(selectedTenantId, {
        employeeCode: ownerCode.trim(),
        email: ownerEmail.trim(),
        firstName: ownerFirstName.trim(),
        lastName: ownerLastName.trim()
      });
      setOverview(updated);
      setOwnerModalOpen(false);
      setOwnerEmail("");
      setOwnerFirstName("");
      setOwnerLastName("");
      setNotice(m.governance.ownerProvisionedSuccess);
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  function openDelegateAdmins(productCode: string) {
    const ent = entitlementByProduct.get(productCode);
    setDelegateProductCode(productCode);
    setSelectedAdminIds(
      (ent?.appAdmins ?? [])
        .map((a) => a.identityId)
        .filter((id): id is string => typeof id === "string" && id.length > 0)
    );
    setError(null);
    setNotice(null);
  }

  async function handleSaveAppAdmins(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId || !delegateProductCode) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await apiClient.setProductAppAdmins(
        selectedTenantId,
        delegateProductCode,
        selectedAdminIds
      );
      setOverview(updated);
      setDelegateProductCode(null);
      setNotice(m.governance.savedSuccess);
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  async function handleAddEmployee(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await apiClient.createCoreHrmEmployee(selectedTenantId, {
        employeeCode: empCode.trim(),
        email: empEmail.trim(),
        firstName: empFirstName.trim(),
        lastName: empLastName.trim()
      });
      setAddEmpOpen(false);
      setEmpCode("");
      setEmpEmail("");
      setEmpFirstName("");
      setEmpLastName("");
      await reloadOverview(selectedTenantId);
      setNotice(m.governance.employeeCreatedSuccess);
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  function loadGrantStateForProduct(emp: EmployeeGovernanceView, prodCode: string) {
    setGrantProductCode(prodCode);
    const existing = emp.grants.find((g) => g.productCode === prodCode);
    if (existing) {
      setGrantAppRole(existing.appRole || "EMPLOYEE");
      setGrantActive(existing.active);
      setGrantModules([...existing.effectiveModules]);
      setGrantFeatures([...existing.effectiveFeatures]);
    } else {
      const ent = entitlementByProduct.get(prodCode);
      setGrantAppRole("EMPLOYEE");
      setGrantActive(true);
      setGrantModules(ent ? [...ent.enabledModules] : []);
      setGrantFeatures(ent ? [...ent.enabledFeatures] : []);
    }
  }

  function openGrantModal(emp: EmployeeGovernanceView) {
    setGrantEmployee(emp);
    const firstProd = entitledProducts[0]?.productCode ?? "";
    if (firstProd) {
      loadGrantStateForProduct(emp, firstProd);
    } else {
      setGrantProductCode("");
      setGrantModules([]);
      setGrantFeatures([]);
    }
    setError(null);
    setNotice(null);
  }

  async function handleSaveUserGrant(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId || !grantEmployee || !grantProductCode) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await apiClient.upsertUserAppGrant(
        selectedTenantId,
        grantEmployee.identityId,
        {
          productCode: grantProductCode,
          appRole: grantAppRole,
          active: grantActive,
          grantedModules: grantActive ? grantModules : [],
          grantedFeatures: grantActive ? grantFeatures : []
        }
      );
      setOverview(updated);
      setGrantEmployee(null);
      setNotice(m.governance.savedSuccess);
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  const activeGrantProductCatalog = catalog.find((c) => c.productCode === grantProductCode) ?? null;
  const activeGrantCeiling = entitlementByProduct.get(grantProductCode) ?? null;

  return (
    <section data-testid="governance-page" className="wm-enter space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="min-w-0">
          <h1 className="m-0 text-2xl font-semibold tracking-tight text-[var(--text-primary)]">
            {m.governance.title}
          </h1>
          <p className="mt-1 mb-0 max-w-[70ch] text-sm text-[var(--text-secondary)]">
            {m.governance.subtitle}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {isGlobalAdmin && tenants.length > 0 && (
            <label className="flex items-center gap-2 text-xs text-[var(--text-secondary)]">
              <span>{m.governance.selectTenant}</span>
              <select
                data-testid="governance-tenant-select"
                value={selectedTenantId}
                onChange={(e) => {
                  const next = e.target.value;
                  setSelectedTenantId(next);
                  void reloadOverview(next);
                }}
                className="wm-select h-9 min-w-[200px] text-sm"
              >
                {tenants.map((t) => (
                  <option key={t.id} value={t.id}>
                    {t.displayName} ({t.slug})
                  </option>
                ))}
              </select>
            </label>
          )}
          <button
            type="button"
            onClick={() => void reloadOverview(selectedTenantId)}
            disabled={loading || !selectedTenantId}
            className="wm-btn-secondary h-9 px-3.5 text-xs"
          >
            {m.common.refresh}
          </button>
        </div>
      </div>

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
          <div className="wm-skeleton h-24 w-full" />
          <div className="wm-skeleton h-52 w-full" />
        </div>
      ) : !overview ? (
        <div className="wm-card p-6 text-sm text-[var(--text-secondary)]">{m.common.noData}</div>
      ) : (
        <>
          {/* Mode & Company Owner Summary Banner */}
          <div className="grid gap-4 lg:grid-cols-3">
            <div
              data-testid="governance-mode-card"
              className="wm-card lg:col-span-2 p-5 space-y-2"
            >
              <div className="flex flex-wrap items-center gap-2">
                <span
                  data-testid="governance-mode-badge"
                  className={
                    overview.governanceMode === "MULTI_APP_DELEGATED"
                      ? "wm-badge wm-badge-blue"
                      : overview.governanceMode === "SINGLE_APP_OWNER"
                        ? "wm-badge wm-badge-green"
                        : "wm-badge wm-badge-neutral"
                  }
                >
                  {overview.governanceMode === "MULTI_APP_DELEGATED"
                    ? m.governance.modeMultiApp
                    : overview.governanceMode === "SINGLE_APP_OWNER"
                      ? m.governance.modeSingleApp
                      : m.governance.modeNoApps}
                </span>
                <span className="text-xs font-mono text-[var(--text-muted)]">
                  {overview.tenantSlug} · {overview.activeProductCount} app(s)
                </span>
              </div>
              <p className="m-0 text-sm leading-relaxed text-[var(--text-secondary)]">
                {overview.governanceMode === "MULTI_APP_DELEGATED"
                  ? m.governance.modeMultiAppDesc
                  : m.governance.modeSingleAppDesc}
              </p>
            </div>

            <div data-testid="company-owner-card" className="wm-card p-5 flex flex-col justify-between gap-3">
              <div>
                <div className="text-xs font-medium uppercase tracking-wide text-[var(--text-muted)]">
                  {m.governance.ownerSectionTitle}
                </div>
                {overview.companyOwner ? (
                  <div className="mt-2 space-y-0.5">
                    <div className="text-sm font-semibold text-[var(--text-primary)]">
                      {overview.companyOwner.fullName}
                    </div>
                    <div className="text-xs text-[var(--text-secondary)]">
                      {overview.companyOwner.email}
                    </div>
                    {overview.companyOwner.employeeCode && (
                      <div className="text-xs font-mono text-[var(--text-muted)]">
                        {overview.companyOwner.employeeCode}
                      </div>
                    )}
                  </div>
                ) : (
                  <p className="mt-2 mb-0 text-xs text-[var(--text-secondary)]">
                    {m.governance.ownerNotAssigned}
                  </p>
                )}
              </div>
              {isGlobalAdmin && (
                <button
                  type="button"
                  data-testid="provision-owner-btn"
                  onClick={() => setOwnerModalOpen(true)}
                  className="wm-btn-secondary h-8 w-full text-xs"
                >
                  {m.governance.provisionOwnerButton}
                </button>
              )}
            </div>
          </div>

          {/* Software Entitlements & Per-App Admin Delegation */}
          <div className="wm-card overflow-hidden">
            <div className="border-b border-[var(--border-subtle)] px-5 py-4">
              <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
                {m.governance.entitlementsTitle}
              </h2>
              <p className="mt-1 mb-0 text-xs text-[var(--text-secondary)]">
                {m.governance.entitlementsSubtitle}
              </p>
            </div>

            <div className="divide-y divide-[var(--border-subtle)]">
              {catalog.map((product) => {
                const ent = entitlementByProduct.get(product.productCode);
                const enabled = Boolean(ent?.enabled);
                return (
                  <div
                    key={product.productCode}
                    data-testid={`entitlement-row-${product.productCode}`}
                    className="flex flex-col gap-3 px-5 py-4 md:flex-row md:items-center md:justify-between"
                  >
                    <div className="min-w-0 space-y-1.5">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="text-sm font-semibold text-[var(--text-primary)]">
                          {product.displayName}
                        </span>
                        <span className="text-xs font-mono text-[var(--text-muted)]">
                          {product.productCode}
                        </span>
                        <span className={enabled ? "wm-badge wm-badge-green" : "wm-badge wm-badge-neutral"}>
                          {enabled ? m.governance.enabledBadge : m.governance.disabledBadge}
                        </span>
                      </div>
                      {enabled && ent && (
                        <div className="flex flex-wrap gap-1.5 text-xs text-[var(--text-secondary)]">
                          <span>
                            Modules:{" "}
                            <strong className="font-mono text-[var(--text-primary)]">
                              {ent.enabledModules.join(", ") || "—"}
                            </strong>
                          </span>
                          <span>·</span>
                          <span>
                            Features:{" "}
                            <strong className="tabular-nums text-[var(--text-primary)]">
                              {ent.enabledFeatures.length}
                            </strong>
                          </span>
                        </div>
                      )}
                      {enabled && ent && (
                        <div className="flex flex-wrap items-center gap-1.5 text-xs">
                          <span className="text-[var(--text-muted)]">App Admin:</span>
                          {ent.appAdmins.length === 0 ? (
                            <span className="text-[var(--sem-amber-text)]">
                              {m.governance.noAppAdminYet}
                            </span>
                          ) : (
                            ent.appAdmins.map((adm) => (
                              <span
                                key={`${product.productCode}-${adm.subject}`}
                                className="inline-flex items-center gap-1 rounded-md border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-2 py-0.5 text-xs text-[var(--text-primary)]"
                              >
                                <span>{adm.fullName}</span>
                                {adm.implicitSingleAppOwner && (
                                  <span className="text-[11px] text-[var(--accent-primary)]">
                                    ({m.governance.implicitOwnerBadge})
                                  </span>
                                )}
                                {adm.autoInherited && (
                                  <span className="text-[11px] text-[var(--sem-amber-text)]">
                                    ({m.governance.autoInheritedBadge})
                                  </span>
                                )}
                              </span>
                            ))
                          )}
                        </div>
                      )}
                    </div>

                    <div className="flex flex-wrap items-center gap-2 shrink-0">
                      {isGlobalAdmin && (
                        <button
                          type="button"
                          data-testid={`configure-entitlement-${product.productCode}`}
                          onClick={() => openConfigureProduct(product)}
                          className="wm-btn-secondary h-8 px-3 text-xs"
                        >
                          {m.governance.configurePackageButton}
                        </button>
                      )}
                      {canManageCompany && enabled && overview.canDelegateAppAdmins && (
                        <button
                          type="button"
                          data-testid={`delegate-admins-${product.productCode}`}
                          onClick={() => openDelegateAdmins(product.productCode)}
                          className="wm-btn-primary h-8 px-3 text-xs"
                        >
                          {m.governance.delegateAdminsButton}
                        </button>
                      )}
                      {canManageCompany && enabled && !overview.canDelegateAppAdmins && (
                        <span className="text-xs text-[var(--text-muted)]">
                          {m.governance.singleAppLockedHint}
                        </span>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          </div>

          {/* Core HRM Employee Directory & Per-User Grants */}
          <div className="wm-card overflow-hidden">
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--border-subtle)] px-5 py-4">
              <div>
                <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
                  {m.governance.coreHrmTitle}
                </h2>
                <p className="mt-1 mb-0 text-xs text-[var(--text-secondary)]">
                  {m.governance.coreHrmSubtitle}
                </p>
              </div>
              {canManageCompany && (
                <button
                  type="button"
                  data-testid="core-hrm-add-employee-btn"
                  onClick={() => setAddEmpOpen(true)}
                  className="wm-btn-primary h-9 px-3.5 text-xs"
                >
                  {m.governance.addEmployeeButton}
                </button>
              )}
            </div>

            <div className="overflow-x-auto">
              <table className="wm-table w-full text-left text-sm">
                <thead>
                  <tr>
                    <th>{m.users.employeeCode}</th>
                    <th>{m.users.fullName}</th>
                    <th>{m.users.email}</th>
                    <th>Quyền phần mềm</th>
                    <th className="text-right">{m.common.actions}</th>
                  </tr>
                </thead>
                <tbody>
                  {overview.employees.length === 0 ? (
                    <tr>
                      <td colSpan={5} className="py-8 text-center text-xs text-[var(--text-muted)]">
                        {m.common.noData}
                      </td>
                    </tr>
                  ) : (
                    overview.employees.map((emp) => (
                      <tr key={emp.identityId} data-testid={`core-hrm-row-${emp.employeeCode}`}>
                        <td className="font-mono text-xs">{emp.employeeCode}</td>
                        <td>
                          <div className="font-medium text-[var(--text-primary)]">{emp.fullName}</div>
                          <div className="mt-0.5 flex flex-wrap gap-1">
                            {emp.companyOwner && (
                              <span className="wm-badge wm-badge-blue text-[11px]">
                                Chủ doanh nghiệp
                              </span>
                            )}
                            {emp.adminOfProducts.map((code) => (
                              <span key={code} className="wm-badge wm-badge-green text-[11px]">
                                Admin: {code}
                              </span>
                            ))}
                          </div>
                        </td>
                        <td className="text-xs text-[var(--text-secondary)]">{emp.email}</td>
                        <td className="text-xs">
                          {emp.grants.length === 0 ? (
                            <span className="text-[var(--text-muted)]">—</span>
                          ) : (
                            <div className="space-y-1">
                              {emp.grants.map((g) => (
                                <div key={g.productCode}>
                                  <span className="font-mono font-medium text-[var(--text-primary)]">
                                    {g.productCode}
                                  </span>{" "}
                                  <span className="text-[var(--text-secondary)]">
                                    ({g.appRole} · {g.effectiveModules.length} mod /{" "}
                                    {g.effectiveFeatures.length} feat)
                                  </span>
                                </div>
                              ))}
                            </div>
                          )}
                        </td>
                        <td className="text-right">
                          {canManageCompany && (
                            <button
                              type="button"
                              data-testid={`manage-grants-${emp.employeeCode}`}
                              onClick={() => openGrantModal(emp)}
                              className="wm-btn-secondary h-8 px-3 text-xs"
                            >
                              {m.governance.manageGrantsButton}
                            </button>
                          )}
                        </td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </>
      )}

      {/* Modal 1: Global Admin Provisions Company Owner */}
      <ModalDialog
        open={ownerModalOpen}
        title={m.governance.provisionOwnerTitle}
        closeLabel={m.common.close}
        testId="provision-owner-modal"
        onClose={() => setOwnerModalOpen(false)}
      >
        <form onSubmit={(e) => void handleProvisionOwner(e)} className="space-y-4">
          <div>
            <label htmlFor="owner-code" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {m.users.employeeCode}
            </label>
            <input
              id="owner-code"
              type="text"
              required
              value={ownerCode}
              onChange={(e) => setOwnerCode(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
          </div>
          <div>
            <label htmlFor="owner-email" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {m.users.email}
            </label>
            <input
              id="owner-email"
              type="email"
              required
              autoComplete="email"
              value={ownerEmail}
              onChange={(e) => setOwnerEmail(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm"
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label htmlFor="owner-first" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {m.users.firstName}
              </label>
              <input
                id="owner-first"
                type="text"
                required
                value={ownerFirstName}
                onChange={(e) => setOwnerFirstName(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm"
              />
            </div>
            <div>
              <label htmlFor="owner-last" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {m.users.lastName}
              </label>
              <input
                id="owner-last"
                type="text"
                required
                value={ownerLastName}
                onChange={(e) => setOwnerLastName(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm"
              />
            </div>
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setOwnerModalOpen(false)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {m.common.cancel}
            </button>
            <button type="submit" disabled={busy} className="wm-btn-primary h-9 px-4 text-xs">
              {m.common.save}
            </button>
          </div>
        </form>
      </ModalDialog>

      {/* Modal 2: Global Admin Configures Product/Module/Feature Ceiling */}
      <ModalDialog
        open={configProduct !== null}
        title={configProduct ? m.governance.configurePackageTitle(configProduct.displayName) : ""}
        size="lg"
        closeLabel={m.common.close}
        testId="configure-entitlement-modal"
        onClose={() => setConfigProduct(null)}
      >
        {configProduct && (
          <form onSubmit={(e) => void handleSaveEntitlement(e)} className="space-y-4">
            <label className="flex items-center gap-2.5 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-3.5 py-2.5 text-sm font-medium text-[var(--text-primary)] cursor-pointer">
              <input
                type="checkbox"
                data-testid="entitlement-enabled-checkbox"
                checked={cfgEnabled}
                onChange={(e) => setCfgEnabled(e.target.checked)}
                className="h-4 w-4"
              />
              <span>{m.governance.productEnabledLabel}</span>
            </label>

            {cfgEnabled && (
              <div className="space-y-3">
                {configProduct.modules.map((mod) => {
                  const modFeatCodes = mod.features.map((f) => f.code);
                  const modChecked = cfgModules.includes(mod.code);
                  return (
                    <fieldset
                      key={mod.code}
                      className="rounded-lg border border-[var(--border-subtle)] p-3.5 space-y-2"
                    >
                      <label className="flex items-center gap-2 text-sm font-semibold text-[var(--text-primary)] cursor-pointer">
                        <input
                          type="checkbox"
                          checked={modChecked}
                          onChange={() => toggleConfigModule(mod.code, modFeatCodes)}
                          className="h-4 w-4"
                        />
                        <span>{mod.name}</span>
                        <span className="font-mono text-xs font-normal text-[var(--text-muted)]">
                          {mod.code}
                        </span>
                      </label>
                      <div className="grid gap-1.5 pl-6 sm:grid-cols-2">
                        {mod.features.map((feat) => (
                          <label
                            key={feat.code}
                            className="flex items-center gap-2 text-xs text-[var(--text-secondary)] cursor-pointer"
                          >
                            <input
                              type="checkbox"
                              checked={cfgFeatures.includes(feat.code)}
                              onChange={() => toggleConfigFeature(mod.code, feat.code)}
                              className="h-3.5 w-3.5"
                            />
                            <span>{feat.name}</span>
                          </label>
                        ))}
                      </div>
                    </fieldset>
                  );
                })}
              </div>
            )}

            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setConfigProduct(null)}
                className="wm-btn-secondary h-9 px-4 text-xs"
              >
                {m.common.cancel}
              </button>
              <button
                type="submit"
                data-testid="save-entitlement-btn"
                disabled={busy}
                className="wm-btn-primary h-9 px-4 text-xs"
              >
                {m.common.save}
              </button>
            </div>
          </form>
        )}
      </ModalDialog>

      {/* Modal 3: Company Owner Delegates App Admins (Multi-App Mode) */}
      <ModalDialog
        open={delegateProductCode !== null}
        title={delegateProductCode ? m.governance.delegateAdminsTitle(delegateProductCode) : ""}
        closeLabel={m.common.close}
        testId="delegate-admins-modal"
        onClose={() => setDelegateProductCode(null)}
      >
        <form onSubmit={(e) => void handleSaveAppAdmins(e)} className="space-y-4">
          <div className="space-y-2">
            {(overview?.employees ?? [])
              .filter((emp) => emp.status === "ACTIVE")
              .map((emp) => {
                const checked = selectedAdminIds.includes(emp.identityId);
                return (
                  <label
                    key={emp.identityId}
                    className="flex items-center justify-between gap-3 rounded-lg border border-[var(--border-subtle)] px-3.5 py-2.5 text-sm cursor-pointer"
                  >
                    <div className="flex items-center gap-2.5 min-w-0">
                      <input
                        type="checkbox"
                        checked={checked}
                        onChange={(e) => {
                          if (e.target.checked) {
                            setSelectedAdminIds((prev) =>
                              prev.includes(emp.identityId) ? prev : [...prev, emp.identityId]
                            );
                          } else {
                            setSelectedAdminIds((prev) => prev.filter((id) => id !== emp.identityId));
                          }
                        }}
                        className="h-4 w-4"
                      />
                      <div className="min-w-0">
                        <div className="truncate font-medium text-[var(--text-primary)]">
                          {emp.fullName}
                        </div>
                        <div className="truncate text-xs text-[var(--text-secondary)]">
                          {emp.email} · <span className="font-mono">{emp.employeeCode}</span>
                        </div>
                      </div>
                    </div>
                  </label>
                );
              })}
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setDelegateProductCode(null)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              data-testid="save-app-admins-btn"
              disabled={busy}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {m.common.save}
            </button>
          </div>
        </form>
      </ModalDialog>

      {/* Modal 4: Core HRM Add Employee */}
      <ModalDialog
        open={addEmpOpen}
        title={m.governance.addEmployeeTitle}
        closeLabel={m.common.close}
        testId="core-hrm-add-employee-modal"
        onClose={() => setAddEmpOpen(false)}
      >
        <form onSubmit={(e) => void handleAddEmployee(e)} className="space-y-4">
          <div>
            <label htmlFor="emp-code" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {m.users.employeeCode}
            </label>
            <input
              id="emp-code"
              type="text"
              required
              placeholder="NV-002"
              value={empCode}
              onChange={(e) => setEmpCode(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
          </div>
          <div>
            <label htmlFor="emp-email" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {m.users.email}
            </label>
            <input
              id="emp-email"
              type="email"
              required
              autoComplete="email"
              value={empEmail}
              onChange={(e) => setEmpEmail(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm"
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label htmlFor="emp-first" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {m.users.firstName}
              </label>
              <input
                id="emp-first"
                type="text"
                required
                value={empFirstName}
                onChange={(e) => setEmpFirstName(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm"
              />
            </div>
            <div>
              <label htmlFor="emp-last" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {m.users.lastName}
              </label>
              <input
                id="emp-last"
                type="text"
                required
                value={empLastName}
                onChange={(e) => setEmpLastName(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm"
              />
            </div>
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setAddEmpOpen(false)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              data-testid="submit-core-hrm-employee-btn"
              disabled={busy}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {m.common.save}
            </button>
          </div>
        </form>
      </ModalDialog>

      {/* Modal 5: Core HRM Employee App/Module/Feature Grants (Ceiling-Enforced) */}
      <ModalDialog
        open={grantEmployee !== null}
        title={grantEmployee ? m.governance.manageGrantsTitle(grantEmployee.fullName) : ""}
        size="lg"
        closeLabel={m.common.close}
        testId="manage-grants-modal"
        onClose={() => setGrantEmployee(null)}
      >
        {grantEmployee && (
          <form onSubmit={(e) => void handleSaveUserGrant(e)} className="space-y-4">
            {entitledProducts.length === 0 ? (
              <p className="m-0 text-sm text-[var(--text-secondary)]">
                {m.governance.noEntitledAppsForGrant}
              </p>
            ) : (
              <>
                <p className="m-0 text-xs text-[var(--text-secondary)]">{m.governance.ceilingHint}</p>
                <div className="grid gap-3 sm:grid-cols-2">
                  <div>
                    <label htmlFor="grant-product" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                      Phần mềm
                    </label>
                    <select
                      id="grant-product"
                      value={grantProductCode}
                      onChange={(e) => loadGrantStateForProduct(grantEmployee, e.target.value)}
                      className="wm-select h-10 w-full text-sm"
                    >
                      {entitledProducts.map((ent) => (
                        <option key={ent.productCode} value={ent.productCode}>
                          {ent.displayName} ({ent.productCode})
                        </option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label htmlFor="grant-role" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                      {m.governance.appRoleLabel}
                    </label>
                    <select
                      id="grant-role"
                      value={grantAppRole}
                      onChange={(e) => setGrantAppRole(e.target.value)}
                      className="wm-select h-10 w-full text-sm"
                    >
                      {APP_ROLE_OPTIONS.map((role) => (
                        <option key={role} value={role}>
                          {role}
                        </option>
                      ))}
                    </select>
                  </div>
                </div>

                <label className="flex items-center gap-2.5 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-3.5 py-2.5 text-sm font-medium text-[var(--text-primary)] cursor-pointer">
                  <input
                    type="checkbox"
                    checked={grantActive}
                    onChange={(e) => setGrantActive(e.target.checked)}
                    className="h-4 w-4"
                  />
                  <span>{m.governance.grantActiveLabel}</span>
                </label>

                {grantActive && activeGrantProductCatalog && activeGrantCeiling && (
                  <div className="space-y-2.5">
                    {activeGrantProductCatalog.modules
                      .filter((mod) => activeGrantCeiling.enabledModules.includes(mod.code))
                      .map((mod) => {
                        const allowedFeats = mod.features.filter((f) =>
                          activeGrantCeiling.enabledFeatures.includes(f.code)
                        );
                        const allowedFeatCodes = allowedFeats.map((f) => f.code);
                        const modChecked = grantModules.includes(mod.code);
                        return (
                          <fieldset
                            key={mod.code}
                            className="rounded-lg border border-[var(--border-subtle)] p-3 space-y-2"
                          >
                            <label className="flex items-center gap-2 text-sm font-semibold text-[var(--text-primary)] cursor-pointer">
                              <input
                                type="checkbox"
                                checked={modChecked}
                                onChange={() => {
                                  setGrantModules((prev) => {
                                    if (prev.includes(mod.code)) {
                                      setGrantFeatures((fPrev) =>
                                        fPrev.filter((f) => !allowedFeatCodes.includes(f))
                                      );
                                      return prev.filter((c) => c !== mod.code);
                                    }
                                    setGrantFeatures((fPrev) =>
                                      Array.from(new Set([...fPrev, ...allowedFeatCodes]))
                                    );
                                    return [...prev, mod.code];
                                  });
                                }}
                                className="h-4 w-4"
                              />
                              <span>{mod.name}</span>
                            </label>
                            <div className="grid gap-1.5 pl-6 sm:grid-cols-2">
                              {allowedFeats.map((feat) => (
                                <label
                                  key={feat.code}
                                  className="flex items-center gap-2 text-xs text-[var(--text-secondary)] cursor-pointer"
                                >
                                  <input
                                    type="checkbox"
                                    checked={grantFeatures.includes(feat.code)}
                                    onChange={() => {
                                      setGrantFeatures((prev) => {
                                        if (prev.includes(feat.code)) {
                                          return prev.filter((f) => f !== feat.code);
                                        }
                                        setGrantModules((mPrev) =>
                                          mPrev.includes(mod.code) ? mPrev : [...mPrev, mod.code]
                                        );
                                        return [...prev, feat.code];
                                      });
                                    }}
                                    className="h-3.5 w-3.5"
                                  />
                                  <span>{feat.name}</span>
                                </label>
                              ))}
                            </div>
                          </fieldset>
                        );
                      })}
                  </div>
                )}
              </>
            )}

            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setGrantEmployee(null)}
                className="wm-btn-secondary h-9 px-4 text-xs"
              >
                {m.common.cancel}
              </button>
              {entitledProducts.length > 0 && (
                <button
                  type="submit"
                  data-testid="save-user-grant-btn"
                  disabled={busy}
                  className="wm-btn-primary h-9 px-4 text-xs"
                >
                  {m.common.save}
                </button>
              )}
            </div>
          </form>
        )}
      </ModalDialog>
    </section>
  );
}
