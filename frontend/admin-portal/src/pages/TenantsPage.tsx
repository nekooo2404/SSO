import { type FormEvent, useCallback, useEffect, useId, useState } from "react";
import { apiClient } from "../api/client";
import type {
  IsolationMode,
  SiloBootstrapResult,
  SiloDeploymentView,
  TenantHrmConfigView,
  TenantResponse
} from "../api/types";
import { ConfirmDialog } from "../components/ConfirmDialog";
import {
  AlertMarkIcon,
  PlusMarkIcon,
  RefreshArrowsIcon
} from "../components/Icons";
import { ModalDialog } from "../components/ModalDialog";
import {
  isolationModeLabel,
  statusDotClass,
  statusLabel,
  statusPillClass
} from "../components/statusStyles";
import { messages, type Locale } from "../i18n/messages";

interface TenantsPageProps {
  locale: Locale;
}

interface PendingConfirm {
  title: string;
  description: string;
  confirmLabel: string;
  onConfirm: () => Promise<void>;
}

const SLUG_REGEX = /^[a-z0-9][a-z0-9-]{1,48}$/;
const RESERVED_SLUGS = new Set(["master", "platform"]);

export function TenantsPage({ locale }: TenantsPageProps) {
  const m = messages[locale];
  const headingId = useId();
  const hrmUrlId = useId();
  const hrmUrlHintId = useId();
  const hrmIntervalId = useId();
  const hrmIntervalHintId = useId();
  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [hrmConfigs, setHrmConfigs] = useState<Record<string, TenantHrmConfigView>>({});
  const [silos, setSilos] = useState<Record<string, SiloDeploymentView>>({});
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [confirmState, setConfirmState] = useState<PendingConfirm | null>(null);
  const [confirmBusy, setConfirmBusy] = useState(false);

  const [managingSilo, setManagingSilo] = useState<TenantResponse | null>(null);
  const [siloDomain, setSiloDomain] = useState("");
  const [siloApiUrl, setSiloApiUrl] = useState("");
  const [siloAdminEmail, setSiloAdminEmail] = useState("");
  const [siloRotateHmac, setSiloRotateHmac] = useState(false);
  const [siloBusy, setSiloBusy] = useState(false);
  const [siloBootstrapResult, setSiloBootstrapResult] = useState<SiloBootstrapResult | null>(null);
  const [siloCmdCopied, setSiloCmdCopied] = useState(false);

  const [showCreate, setShowCreate] = useState(false);
  const [slug, setSlug] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [isolationMode, setIsolationMode] = useState<IsolationMode>("LOGICAL_REALM");
  const [initialAdminUsername, setInitialAdminUsername] = useState("");
  const [initialAdminEmail, setInitialAdminEmail] = useState("");

  const [editing, setEditing] = useState<TenantResponse | null>(null);
  const [editSlug, setEditSlug] = useState("");
  const [editDisplayName, setEditDisplayName] = useState("");
  const [editLegalHold, setEditLegalHold] = useState(false);

  const [configuringHrm, setConfiguringHrm] = useState<TenantResponse | null>(null);
  const [hrmBaseUrl, setHrmBaseUrl] = useState("");
  const [hrmIntervalSeconds, setHrmIntervalSeconds] = useState("300");
  const [hrmEnabled, setHrmEnabled] = useState(true);
  const [hrmRotateSecret, setHrmRotateSecret] = useState(false);
  const [hrmSaving, setHrmSaving] = useState(false);
  const [oneTimeHmacSecret, setOneTimeHmacSecret] = useState<string | null>(null);
  const [secretCopied, setSecretCopied] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [list, configs, siloList] = await Promise.all([
        apiClient.listTenants(),
        apiClient.listHrmConfigs().catch(() => []),
        apiClient.listSilos().catch(() => [])
      ]);
      setTenants(list);
      const byTenant: Record<string, TenantHrmConfigView> = {};
      if (Array.isArray(configs)) {
        for (const cfg of configs) {
          if (cfg && cfg.tenantId) {
            byTenant[cfg.tenantId] = cfg;
          }
        }
      }
      setHrmConfigs(byTenant);
      const silosByTenant: Record<string, SiloDeploymentView> = {};
      if (Array.isArray(siloList)) {
        for (const s of siloList) {
          if (s && s.tenantId) {
            silosByTenant[s.tenantId] = s;
          }
        }
      }
      setSilos(silosByTenant);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load units");
    } finally {
      setLoading(false);
    }
  }, []);

  function startManageSilo(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    setSiloBootstrapResult(null);
    setSiloCmdCopied(false);
    const existingSilo = silos[tenant.id];
    const existingHrm = hrmConfigs[tenant.id];
    setManagingSilo(tenant);
    setSiloDomain(existingSilo?.publicDomain ?? `${tenant.slug}.qsystem.vn`);
    setSiloApiUrl(existingSilo?.apiBaseUrl ?? existingHrm?.baseUrl ?? `http://qsystem-${tenant.slug}-api:3001`);
    setSiloAdminEmail(`director@${existingSilo?.publicDomain ?? `${tenant.slug}.qsystem.vn`}`);
    setSiloRotateHmac(false);
  }

  async function handleBootstrapSilo(e: FormEvent) {
    e.preventDefault();
    if (!managingSilo) return;
    setError(null);
    setFeedback(null);
    setSiloBusy(true);
    try {
      const result = await apiClient.bootstrapSilo(managingSilo.id, {
        publicDomain: siloDomain.trim(),
        apiBaseUrl: siloApiUrl.trim(),
        adminEmail: siloAdminEmail.trim() || undefined,
        rotateHmacSecret: siloRotateHmac
      });
      setSilos((prev) => ({ ...prev, [managingSilo.id]: result.deployment }));
      setSiloBootstrapResult(result);
      setFeedback(
        locale === "vi"
          ? `Đã khởi tạo bản thiết kế Silo cho ${managingSilo.slug} (${result.deployment.healthStatus}).`
          : `Bootstrapped Silo blueprint for ${managingSilo.slug} (${result.deployment.healthStatus}).`
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to bootstrap Silo");
    } finally {
      setSiloBusy(false);
    }
  }

  async function handleProbeSilo(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    setSiloBusy(true);
    try {
      const updated = await apiClient.probeSilo(tenant.id);
      setSilos((prev) => ({ ...prev, [tenant.id]: updated }));
      setFeedback(
        locale === "vi"
          ? `Silo ${tenant.slug}: ${updated.healthStatus}${updated.lastProbeLatencyMs ? ` (${updated.lastProbeLatencyMs}ms)` : ""}`
          : `Silo ${tenant.slug}: ${updated.healthStatus}${updated.lastProbeLatencyMs ? ` (${updated.lastProbeLatencyMs}ms)` : ""}`
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : "Silo health probe failed");
    } finally {
      setSiloBusy(false);
    }
  }

  async function handlePushSiloEntitlements(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    setSiloBusy(true);
    try {
      const res = await apiClient.pushSiloEntitlements(tenant.id, "qsystem");
      if (res.pushed) {
        setFeedback(
          locale === "vi"
            ? `Đã đẩy bản quyền tức thì tới Silo ${tenant.slug}.`
            : `Pushed live entitlements to Silo ${tenant.slug}.`
        );
      } else {
        setError(res.detail || "Push failed");
      }
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Entitlement push failed");
    } finally {
      setSiloBusy(false);
    }
  }

  function startConfigureHrm(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    setOneTimeHmacSecret(null);
    setSecretCopied(false);
    const existing = hrmConfigs[tenant.id];
    setConfiguringHrm(tenant);
    setHrmBaseUrl(existing?.baseUrl ?? `http://qsystem-${tenant.slug}-api:3001`);
    setHrmIntervalSeconds(String(existing?.reconcileIntervalSeconds ?? 300));
    setHrmEnabled(existing ? existing.enabled : true);
    setHrmRotateSecret(false);
  }

  async function handleSaveHrmConfig(e: FormEvent) {
    e.preventDefault();
    if (!configuringHrm) return;
    setError(null);
    setFeedback(null);
    setHrmSaving(true);
    try {
      const interval = Number(hrmIntervalSeconds);
      const res = await apiClient.upsertTenantHrmConfig(configuringHrm.id, {
        baseUrl: hrmBaseUrl.trim(),
        externalTenantSlug: configuringHrm.slug,
        enabled: hrmEnabled,
        reconcileIntervalSeconds: Number.isFinite(interval) ? interval : 300,
        rotateSecret: hrmRotateSecret
      });
      setHrmConfigs((prev) => ({ ...prev, [configuringHrm.id]: res.config }));
      setFeedback(m.tenants.hrmSavedSuccess);
      if (res.oneTimeHmacSecret) {
        setOneTimeHmacSecret(res.oneTimeHmacSecret);
      } else {
        setConfiguringHrm(null);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to save HRM configuration");
    } finally {
      setHrmSaving(false);
    }
  }

  async function handleCopyHmacSecret() {
    if (!oneTimeHmacSecret) return;
    try {
      await navigator.clipboard.writeText(oneTimeHmacSecret);
      setSecretCopied(true);
    } catch {
      setSecretCopied(false);
    }
  }

  useEffect(() => {
    void load();
  }, [load]);

  async function handleCreate(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setFeedback(null);
    const trimmedSlug = slug.trim();
    if (trimmedSlug && (!SLUG_REGEX.test(trimmedSlug) || RESERVED_SLUGS.has(trimmedSlug))) {
      setError(m.tenants.slugInvalid);
      return;
    }
    try {
      const res = await apiClient.createTenant({
        ...(trimmedSlug ? { slug: trimmedSlug } : {}),
        displayName: displayName.trim(),
        isolationMode,
        initialAdminUsername: initialAdminUsername.trim(),
        initialAdminEmail: initialAdminEmail.trim()
      });
      setFeedback(`${m.tenants.approvalCreated}: ${res.tenant.slug}`);
      setShowCreate(false);
      setSlug("");
      setDisplayName("");
      setInitialAdminUsername("");
      setInitialAdminEmail("");
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create unit");
    }
  }

  function startEdit(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    setEditing(tenant);
    setEditSlug(tenant.slug);
    setEditDisplayName(tenant.displayName);
    setEditLegalHold(tenant.legalHold);
  }

  async function executeSaveEdit(
    target: TenantResponse,
    nextSlug: string,
    nextDisplayName: string,
    nextLegalHold: boolean
  ) {
    setError(null);
    setFeedback(null);
    try {
      const slugChanged = nextSlug !== target.slug;
      await apiClient.updateTenant(target.id, {
        ...(slugChanged ? { slug: nextSlug } : {}),
        displayName: nextDisplayName,
        legalHold: nextLegalHold,
        expectedVersion: target.version
      });
      setFeedback(m.tenants.updatedSuccess);
      setEditing(null);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to update unit");
    }
  }

  async function handleSaveEdit(e: FormEvent) {
    e.preventDefault();
    if (!editing) return;
    setError(null);
    setFeedback(null);

    const nextSlug = editing.status === "ACTIVE" ? editSlug.trim() : editing.slug;
    const nextDisplayName = editDisplayName.trim();
    const slugChanged = nextSlug !== editing.slug;

    if (slugChanged) {
      if (!SLUG_REGEX.test(nextSlug) || RESERVED_SLUGS.has(nextSlug)) {
        setError(m.tenants.slugInvalid);
        return;
      }
      const target = editing;
      setConfirmState({
        title: m.tenants.confirmRenameSlugTitle,
        description: m.tenants.confirmRenameSlugBody(target.slug, nextSlug),
        confirmLabel: m.tenants.confirmRenameSlugButton,
        onConfirm: () => executeSaveEdit(target, nextSlug, nextDisplayName, editLegalHold)
      });
      return;
    }

    await executeSaveEdit(editing, nextSlug, nextDisplayName, editLegalHold);
  }

  async function executeDecommission(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    try {
      await apiClient.decommissionTenant(tenant.id);
      setFeedback(`${m.tenants.decommissionRequested}: ${tenant.displayName}`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to request deactivation");
    }
  }

  async function executeFinalizeDecommission(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    try {
      const res = await apiClient.finalizeDecommissionTenant(tenant.id);
      setFeedback(`${m.tenants.finalizedSuccess}: ${statusLabel(res.status, locale)}`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to finalize removal");
    }
  }

  async function handleConfirmAccept() {
    if (!confirmState) return;
    setConfirmBusy(true);
    try {
      await confirmState.onConfirm();
    } finally {
      setConfirmBusy(false);
      setConfirmState(null);
    }
  }

  return (
    <div className="wm-enter space-y-6">
      <div className="flex flex-col gap-3 border-b border-[var(--border-subtle)] pb-4 sm:flex-row sm:flex-wrap sm:items-end sm:justify-between sm:pb-5">
        <div className="min-w-0">
          <h1
            id={headingId}
            className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl"
          >
            {m.tenants.title}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">{m.tenants.subtitle}</p>
        </div>
        <div className="grid grid-cols-2 gap-2 sm:flex sm:items-center">
          <button type="button" onClick={() => void load()} className="wm-btn-secondary w-full sm:w-auto text-xs sm:text-sm">
            <RefreshArrowsIcon
              className={`h-4 w-4 text-[var(--text-secondary)] ${loading ? "animate-spin" : ""}`}
            />
            {m.common.refresh}
          </button>
          <button
            type="button"
            aria-haspopup="dialog"
            data-testid="open-create-tenant-btn"
            onClick={() => {
              setError(null);
              setFeedback(null);
              setShowCreate(true);
            }}
            className="wm-btn-primary w-full sm:w-auto text-xs sm:text-sm"
          >
            <PlusMarkIcon className="h-4 w-4" />
            {m.tenants.createButton}
          </button>
        </div>
      </div>

      {error && !showCreate && !editing && !configuringHrm && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}
      {feedback && (
        <div role="status" className="wm-alert-success px-4 py-3 text-sm">
          {feedback}
        </div>
      )}

      <ModalDialog
        open={showCreate}
        title={m.tenants.createTitle}
        subtitle={m.tenants.unitIdAutoNote}
        size="md"
        closeLabel={m.common.close}
        testId="create-tenant-modal"
        onClose={() => {
          setShowCreate(false);
          setError(null);
        }}
      >
        <form onSubmit={(e) => void handleCreate(e)} className="space-y-5">
          {error && (
            <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
              {error}
            </div>
          )}
          <div className="grid gap-4 md:grid-cols-2">
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-[var(--text-primary)]">{m.tenants.displayName}</span>
              <input
                required
                name="displayName"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="Công ty Thành viên QTS"
                className="wm-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">
                {m.tenants.initialAdminUsername}
              </span>
              <input
                required
                name="initialAdminUsername"
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={initialAdminUsername}
                onChange={(e) => setInitialAdminUsername(e.target.value)}
                placeholder="quantri.donvi"
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">
                {m.tenants.initialAdminEmail}
              </span>
              <input
                required
                name="initialAdminEmail"
                type="email"
                autoComplete="email"
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={initialAdminEmail}
                onChange={(e) => setInitialAdminEmail(e.target.value)}
                placeholder="admin@qtsgroup.vn"
                className="wm-input mt-1.5"
              />
            </label>
          </div>

          <details className="qts-details">
            <summary>{m.tenants.advancedSection}</summary>
            <div className="grid gap-4 md:grid-cols-2">
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">
                  {m.tenants.unitIdOptionalLabel}
                </span>
                <input
                  name="slug"
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={slug}
                  onChange={(e) => setSlug(e.target.value)}
                  placeholder={m.tenants.unitIdOptionalPlaceholder}
                  className="wm-input mt-1.5 font-mono"
                />
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">
                  {m.tenants.isolationMode}
                </span>
                <select
                  name="isolationMode"
                  value={isolationMode}
                  onChange={(e) => setIsolationMode(e.target.value as IsolationMode)}
                  className="wm-input mt-1.5"
                >
                  <option value="LOGICAL_REALM">
                    {isolationModeLabel("LOGICAL_REALM", locale)}
                  </option>
                  <option value="PHYSICAL_INSTANCE">
                    {isolationModeLabel("PHYSICAL_INSTANCE", locale)}
                  </option>
                </select>
              </label>
            </div>
          </details>

          <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
            <button
              type="button"
              onClick={() => {
                setShowCreate(false);
                setError(null);
              }}
              className="wm-btn-secondary"
            >
              {m.common.cancel}
            </button>
            <button type="submit" className="wm-btn-primary">
              {m.common.submit}
            </button>
          </div>
        </form>
      </ModalDialog>

      <ModalDialog
        open={editing !== null}
        title={
          editing ? (
            <>
              {m.tenants.editButton}: {editing.displayName}
            </>
          ) : (
            m.tenants.editButton
          )
        }
        subtitle={editing ? `${m.tenants.unitId}: ${editing.slug}` : undefined}
        size="md"
        closeLabel={m.common.close}
        testId="edit-tenant-modal"
        onClose={() => {
          setEditing(null);
          setError(null);
        }}
      >
        {editing && (
          <form onSubmit={(e) => void handleSaveEdit(e)} className="space-y-5">
            {error && (
              <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
                {error}
              </div>
            )}
            <div className="grid gap-4 md:grid-cols-2">
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">{m.tenants.unitId}</span>
                <input
                  required
                  name="editSlug"
                  data-testid="edit-tenant-slug-input"
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  disabled={editing.status !== "ACTIVE"}
                  value={editSlug}
                  onChange={(e) => setEditSlug(e.target.value)}
                  className="wm-input mt-1.5 font-mono"
                />
                {editing.status !== "ACTIVE" && (
                  <span className="mt-1 block text-xs text-[var(--text-muted)]">
                    {m.tenants.slugRenameOnlyActiveHint}
                  </span>
                )}
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">
                  {m.tenants.displayName}
                </span>
                <input
                  required
                  name="editDisplayName"
                  data-testid="edit-tenant-displayname-input"
                  value={editDisplayName}
                  onChange={(e) => setEditDisplayName(e.target.value)}
                  className="wm-input mt-1.5"
                />
              </label>
              <label className="flex items-start gap-2.5 text-sm text-[var(--text-primary)] cursor-pointer md:col-span-2">
                <input
                  type="checkbox"
                  checked={editLegalHold}
                  onChange={(e) => setEditLegalHold(e.target.checked)}
                  className="mt-0.5 h-4 w-4 rounded"
                />
                <span>
                  <span className="font-medium block">{m.common.legalHold}</span>
                  <span className="text-xs text-[var(--text-muted)]">{m.common.legalHoldHint}</span>
                </span>
              </label>
            </div>
            {editing.status === "ACTIVE" &&
              editSlug.trim() !== "" &&
              editSlug.trim() !== editing.slug && (
                <div
                  role="note"
                  data-testid="edit-tenant-slug-warning"
                  className="wm-alert-warning flex items-start gap-2.5 px-4 py-3 text-xs"
                >
                  <AlertMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>{m.tenants.slugRenameWarning(editing.slug, editSlug.trim())}</span>
                </div>
              )}
            <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
              <button
                type="button"
                onClick={() => {
                  setEditing(null);
                  setError(null);
                }}
                className="wm-btn-secondary"
              >
                {m.common.cancel}
              </button>
              <button type="submit" data-testid="save-tenant-edit-btn" className="wm-btn-primary">
                {m.common.save}
              </button>
            </div>
          </form>
        )}
      </ModalDialog>

      <ModalDialog
        open={configuringHrm !== null}
        title={
          configuringHrm
            ? `${m.tenants.hrmConfigTitle}: ${configuringHrm.displayName}`
            : m.tenants.hrmConfigTitle
        }
        subtitle={configuringHrm ? `${m.tenants.unitId}: ${configuringHrm.slug}` : undefined}
        size="md"
        closeLabel={m.common.close}
        testId="tenant-hrm-config-modal"
        onClose={() => {
          setConfiguringHrm(null);
          setOneTimeHmacSecret(null);
          setSecretCopied(false);
          setError(null);
        }}
      >
        {configuringHrm && (
          oneTimeHmacSecret ? (
            <div data-testid="hrm-one-time-secret-panel" className="space-y-4">
              <div className="wm-alert-warning flex items-start gap-2.5 px-4 py-3 text-xs leading-relaxed">
                <AlertMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
                <div>
                  <div className="font-semibold text-[var(--text-primary)]">
                    {m.tenants.hrmOneTimeSecretTitle}
                  </div>
                  <p className="mt-1 mb-0">{m.tenants.hrmOneTimeSecretWarning}</p>
                </div>
              </div>
              <div className="rounded-lg border border-[var(--border-strong)] bg-[var(--surface-inset)] p-3">
                <code
                  data-testid="hrm-one-time-secret-value"
                  className="block break-all font-mono text-xs text-[var(--text-primary)] select-all"
                >
                  {oneTimeHmacSecret}
                </code>
              </div>
              <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
                <button
                  type="button"
                  data-testid="copy-hrm-secret-btn"
                  onClick={() => void handleCopyHmacSecret()}
                  className="wm-btn-secondary"
                >
                  {secretCopied ? m.common.copied : m.common.copy}
                </button>
                <button
                  type="button"
                  data-testid="close-hrm-secret-btn"
                  onClick={() => {
                    setConfiguringHrm(null);
                    setOneTimeHmacSecret(null);
                    setSecretCopied(false);
                  }}
                  className="wm-btn-primary"
                >
                  {m.common.close}
                </button>
              </div>
            </div>
          ) : (
            <form onSubmit={(e) => void handleSaveHrmConfig(e)} className="space-y-5">
              {error && (
                <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
                  {error}
                </div>
              )}
              <div className="space-y-4">
                <div>
                  <label
                    htmlFor={hrmUrlId}
                    className="block text-sm font-medium text-[var(--text-primary)]"
                  >
                    {m.tenants.hrmBaseUrlLabel}
                  </label>
                  <span id={hrmUrlHintId} className="mt-0.5 block text-xs text-[var(--text-muted)]">
                    {m.tenants.hrmBaseUrlHint}
                  </span>
                  <input
                    id={hrmUrlId}
                    name="hrmBaseUrl"
                    type="url"
                    required
                    autoCorrect="off"
                    autoCapitalize="none"
                    spellCheck={false}
                    aria-describedby={hrmUrlHintId}
                    data-testid="hrm-base-url-input"
                    value={hrmBaseUrl}
                    onChange={(e) => setHrmBaseUrl(e.target.value)}
                    placeholder={`http://qsystem-${configuringHrm.slug}-api:3001`}
                    className="wm-input mt-1.5 font-mono"
                  />
                </div>
                <div>
                  <label
                    htmlFor={hrmIntervalId}
                    className="block text-sm font-medium text-[var(--text-primary)]"
                  >
                    {m.tenants.hrmIntervalLabel}
                  </label>
                  <span id={hrmIntervalHintId} className="mt-0.5 block text-xs text-[var(--text-muted)]">
                    {m.tenants.hrmIntervalHint}
                  </span>
                  <input
                    id={hrmIntervalId}
                    name="hrmIntervalSeconds"
                    type="number"
                    required
                    min={30}
                    max={86400}
                    inputMode="numeric"
                    aria-describedby={hrmIntervalHintId}
                    value={hrmIntervalSeconds}
                    onChange={(e) => setHrmIntervalSeconds(e.target.value)}
                    className="wm-input mt-1.5 font-mono tabular-nums"
                  />
                </div>
                <label className="flex items-start gap-2.5 text-sm text-[var(--text-primary)] cursor-pointer">
                  <input
                    type="checkbox"
                    name="hrmEnabled"
                    checked={hrmEnabled}
                    onChange={(e) => setHrmEnabled(e.target.checked)}
                    className="mt-0.5 h-4 w-4 rounded"
                  />
                  <span>
                    <span className="font-medium block">{m.tenants.hrmEnabledLabel}</span>
                    <span className="text-xs text-[var(--text-muted)]">{m.tenants.hrmEnabledHint}</span>
                  </span>
                </label>
                {hrmConfigs[configuringHrm.id] && (
                  <label className="flex items-start gap-2.5 text-sm text-[var(--text-primary)] cursor-pointer">
                    <input
                      type="checkbox"
                      name="hrmRotateSecret"
                      checked={hrmRotateSecret}
                      onChange={(e) => setHrmRotateSecret(e.target.checked)}
                      className="mt-0.5 h-4 w-4 rounded"
                    />
                    <span>
                      <span className="font-medium block">{m.tenants.hrmRotateSecretLabel}</span>
                      <span className="text-xs text-[var(--text-muted)]">{m.tenants.hrmRotateSecretHint}</span>
                    </span>
                  </label>
                )}
              </div>
              <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
                <button
                  type="button"
                  onClick={() => {
                    setConfiguringHrm(null);
                    setError(null);
                  }}
                  className="wm-btn-secondary"
                >
                  {m.common.cancel}
                </button>
                <button
                  type="submit"
                  disabled={hrmSaving}
                  data-testid="save-hrm-config-btn"
                  className="wm-btn-primary"
                >
                  {m.common.save}
                </button>
              </div>
            </form>
          )
        )}
      </ModalDialog>

      {/* Native Mobile Card List (< md) — eliminates crushed horizontal tables on phones */}
      <div className="space-y-3 md:hidden">
        {tenants.length === 0 ? (
          <div className="wm-card px-4 py-8 text-center text-sm text-[var(--text-secondary)]">
            {loading ? m.common.loading : m.common.noData}
          </div>
        ) : (
          tenants.map((tenant) => {
            const hrmCfg = hrmConfigs[tenant.id];
            return (
              <article
                key={`mobile-${tenant.id}`}
                data-testid={`mobile-tenant-card-${tenant.slug}`}
                className="wm-card p-4 space-y-3"
              >
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <h2 className="m-0 truncate text-base font-semibold text-[var(--text-primary)]">
                      {tenant.displayName}
                    </h2>
                    <div className="mt-0.5 font-mono text-xs text-[var(--text-secondary)]">
                      {tenant.slug}
                    </div>
                  </div>
                  <span
                    title={tenant.status}
                    className={`wm-pill shrink-0 ${statusPillClass(tenant.status)}`}
                  >
                    <span className={`wm-dot ${statusDotClass(tenant.status)}`} aria-hidden="true" />
                    {statusLabel(tenant.status, locale)}
                  </span>
                </div>

                <div className="flex flex-wrap items-center gap-2 text-xs">
                  <span className="wm-pill wm-pill-neutral">
                    {isolationModeLabel(tenant.isolationMode, locale)}
                  </span>
                  {hrmCfg ? (
                    <span
                      className={`wm-pill ${
                        !hrmCfg.enabled
                          ? "wm-pill-neutral"
                          : hrmCfg.lastSyncOutcome === "FAILED"
                            ? "wm-pill-red"
                            : "wm-pill-green"
                      }`}
                    >
                      <span
                        className={`wm-dot ${
                          !hrmCfg.enabled
                            ? "wm-dot-neutral"
                            : hrmCfg.lastSyncOutcome === "FAILED"
                              ? "wm-dot-red"
                              : "wm-dot-green"
                        }`}
                        aria-hidden="true"
                      />
                      HRM: {hrmCfg.enabled ? m.tenants.hrmConfiguredBadge : m.tenants.hrmDisabledBadge}
                    </span>
                  ) : (
                    <span className="wm-pill wm-pill-neutral">
                      HRM: {m.tenants.hrmUnconfiguredBadge}
                    </span>
                  )}
                  {tenant.legalHold && (
                    <span className="wm-pill wm-pill-amber">
                      <span className="wm-dot wm-dot-amber" aria-hidden="true" />
                      {m.common.legalHold}
                    </span>
                  )}
                </div>

                <div className="grid grid-cols-2 gap-2 border-t border-[var(--border-subtle)] pt-3">
                  {tenant.status === "ACTIVE" && (
                    <>
                      <button
                        type="button"
                        onClick={() => startManageSilo(tenant)}
                        className="wm-btn-secondary w-full text-xs"
                      >
                        {locale === "vi" ? "Silo & Sức khỏe" : "Silo & Health"}
                      </button>
                      <button
                        type="button"
                        onClick={() => startConfigureHrm(tenant)}
                        className="wm-btn-secondary w-full text-xs"
                      >
                        {m.tenants.hrmConfigButton}
                      </button>
                    </>
                  )}
                  <button
                    type="button"
                    onClick={() => startEdit(tenant)}
                    className="wm-btn-secondary w-full text-xs"
                  >
                    {m.tenants.editButton}
                  </button>
                  {tenant.status === "ACTIVE" && (
                    <button
                      type="button"
                      onClick={() =>
                        setConfirmState({
                          title: m.tenants.confirmDecommissionTitle,
                          description: m.tenants.confirmDecommissionBody(tenant.displayName),
                          confirmLabel: m.tenants.decommissionButton,
                          onConfirm: () => executeDecommission(tenant)
                        })
                      }
                      className="wm-btn-danger w-full text-xs"
                    >
                      {m.tenants.decommissionButton}
                    </button>
                  )}
                  {tenant.status === "DECOMMISSIONING" && (
                    <button
                      type="button"
                      onClick={() =>
                        setConfirmState({
                          title: m.tenants.confirmFinalizeTitle,
                          description: m.tenants.confirmFinalizeBody(tenant.displayName),
                          confirmLabel: m.tenants.finalizeDecommissionButton,
                          onConfirm: () => executeFinalizeDecommission(tenant)
                        })
                      }
                      className="wm-btn-danger-solid col-span-2 w-full text-xs"
                    >
                      {m.tenants.finalizeDecommissionButton}
                    </button>
                  )}
                </div>
              </article>
            );
          })
        )}
      </div>

      <div tabIndex={0} role="region" aria-labelledby={headingId} className="wm-table-region hidden md:block">
        <table className="min-w-full text-sm">
          <thead className="text-left text-xs font-medium">
            <tr>
              <th scope="col" className="px-4 py-3">
                {m.tenants.displayName}
              </th>
              <th scope="col" className="px-4 py-3">
                {m.tenants.unitId}
              </th>
              <th scope="col" className="px-4 py-3">
                {m.tenants.isolationMode}
              </th>
              <th scope="col" className="px-4 py-3">
                {m.tenants.hrmColumn}
              </th>
              <th scope="col" className="px-4 py-3">
                {m.common.status}
              </th>
              <th scope="col" className="px-4 py-3">
                {m.common.legalHold}
              </th>
              <th scope="col" className="px-4 py-3 text-right">
                {m.common.actions}
              </th>
            </tr>
          </thead>
          <tbody>
            {tenants.length === 0 ? (
              <tr>
                <td colSpan={7} className="px-4 py-10 text-center text-[var(--text-secondary)]">
                  {loading ? m.common.loading : m.common.noData}
                </td>
              </tr>
            ) : (
              tenants.map((tenant) => {
                const hrmCfg = hrmConfigs[tenant.id];
                return (
                <tr key={tenant.id}>
                  <th
                    scope="row"
                    className="px-4 py-3.5 text-left font-medium text-[var(--text-primary)]"
                  >
                    {tenant.displayName}
                  </th>
                  <td className="px-4 py-3.5 font-mono text-xs text-[var(--text-secondary)] tabular-nums">
                    {tenant.slug}
                  </td>
                  <td className="px-4 py-3.5 text-xs text-[var(--text-secondary)]">
                    {isolationModeLabel(tenant.isolationMode, locale)}
                  </td>
                  <td className="px-4 py-3.5">
                    {hrmCfg ? (
                      <span
                        title={hrmCfg.baseUrl}
                        className={`wm-pill ${
                          !hrmCfg.enabled
                            ? "wm-pill-neutral"
                            : hrmCfg.lastSyncOutcome === "FAILED"
                              ? "wm-pill-red"
                              : "wm-pill-green"
                        }`}
                      >
                        <span
                          className={`wm-dot ${
                            !hrmCfg.enabled
                              ? "wm-dot-neutral"
                              : hrmCfg.lastSyncOutcome === "FAILED"
                                ? "wm-dot-red"
                                : "wm-dot-green"
                          }`}
                          aria-hidden="true"
                        />
                        {hrmCfg.enabled ? m.tenants.hrmConfiguredBadge : m.tenants.hrmDisabledBadge}
                      </span>
                    ) : (
                      <span className="text-xs text-[var(--text-muted)]">
                        {m.tenants.hrmUnconfiguredBadge}
                      </span>
                    )}
                  </td>
                  <td className="px-4 py-3.5">
                    <span
                      title={tenant.status}
                      className={`wm-pill ${statusPillClass(tenant.status)}`}
                    >
                      <span className={`wm-dot ${statusDotClass(tenant.status)}`} aria-hidden="true" />
                      {statusLabel(tenant.status, locale)}
                    </span>
                  </td>
                  <td className="px-4 py-3.5">
                    {tenant.legalHold ? (
                      <span className="wm-pill wm-pill-amber">
                        <span className="wm-dot wm-dot-amber" aria-hidden="true" />
                        {m.common.yes}
                      </span>
                    ) : (
                      <span className="text-xs text-[var(--text-muted)]">{m.common.no}</span>
                    )}
                  </td>
                  <td className="px-4 py-3.5 text-right">
                    <div className="inline-flex flex-wrap justify-end gap-1.5">
                      {tenant.status === "ACTIVE" && (
                        <>
                          <button
                            type="button"
                            aria-haspopup="dialog"
                            data-testid={`silo-control-btn-${tenant.slug}`}
                            onClick={() => startManageSilo(tenant)}
                            className="wm-btn-secondary py-1 px-2.5 text-xs"
                          >
                            {locale === "vi" ? "Silo & Sức khỏe" : "Silo & Health"}
                          </button>
                          <button
                            type="button"
                            aria-haspopup="dialog"
                            data-testid={`config-hrm-btn-${tenant.slug}`}
                            onClick={() => startConfigureHrm(tenant)}
                            className="wm-btn-secondary py-1 px-2.5 text-xs"
                          >
                            {m.tenants.hrmConfigButton}
                          </button>
                        </>
                      )}
                      <button
                        type="button"
                        data-testid={`edit-tenant-btn-${tenant.slug}`}
                        onClick={() => startEdit(tenant)}
                        className="wm-btn-secondary py-1 px-2.5 text-xs"
                      >
                        {m.tenants.editButton}
                      </button>
                      {tenant.status === "ACTIVE" && (
                        <button
                          type="button"
                          onClick={() =>
                            setConfirmState({
                              title: m.tenants.confirmDecommissionTitle,
                              description: m.tenants.confirmDecommissionBody(tenant.displayName),
                              confirmLabel: m.tenants.decommissionButton,
                              onConfirm: () => executeDecommission(tenant)
                            })
                          }
                          className="wm-btn-danger py-1 px-2.5 text-xs"
                        >
                          {m.tenants.decommissionButton}
                        </button>
                      )}
                      {tenant.status === "DECOMMISSIONING" && (
                        <button
                          type="button"
                          onClick={() =>
                            setConfirmState({
                              title: m.tenants.confirmFinalizeTitle,
                              description: m.tenants.confirmFinalizeBody(tenant.displayName),
                              confirmLabel: m.tenants.finalizeDecommissionButton,
                              onConfirm: () => executeFinalizeDecommission(tenant)
                            })
                          }
                          className="wm-btn-danger-solid py-1 px-2.5 text-xs"
                        >
                          {m.tenants.finalizeDecommissionButton}
                        </button>
                      )}
                    </div>
                  </td>
                </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>

      <ModalDialog
        open={managingSilo !== null}
        title={
          managingSilo
            ? locale === "vi"
              ? `Điều phối Silo: ${managingSilo.displayName}`
              : `Silo Control Plane: ${managingSilo.displayName}`
            : "Silo Control Plane"
        }
        subtitle={managingSilo ? `${m.tenants.unitId}: ${managingSilo.slug}` : undefined}
        size="lg"
        closeLabel={m.common.close}
        testId="silo-control-modal"
        onClose={() => {
          setManagingSilo(null);
          setSiloBootstrapResult(null);
          setSiloCmdCopied(false);
          setError(null);
        }}
      >
        {managingSilo && (() => {
          const activeSilo = silos[managingSilo.id];
          return (
            <div className="space-y-5">
              {error && (
                <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
                  {error}
                </div>
              )}

              {activeSilo && (
                <div className="rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-4 space-y-2.5">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <span
                        className={`wm-pill ${
                          activeSilo.healthStatus === "HEALTHY"
                            ? "wm-pill-green"
                            : activeSilo.healthStatus === "UNREACHABLE"
                              ? "wm-pill-red"
                              : "wm-pill-neutral"
                        }`}
                      >
                        <span
                          className={`wm-dot ${
                            activeSilo.healthStatus === "HEALTHY"
                              ? "wm-dot-green"
                              : activeSilo.healthStatus === "UNREACHABLE"
                                ? "wm-dot-red"
                                : "wm-dot-neutral"
                          }`}
                          aria-hidden="true"
                        />
                        {activeSilo.healthStatus}
                      </span>
                      {activeSilo.lastProbeLatencyMs !== null && (
                        <span className="font-mono text-xs text-[var(--text-secondary)] tabular-nums">
                          {activeSilo.lastProbeLatencyMs} ms
                        </span>
                      )}
                    </div>
                    <div className="flex flex-wrap gap-2">
                      <button
                        type="button"
                        disabled={siloBusy}
                        data-testid="silo-probe-now-btn"
                        onClick={() => void handleProbeSilo(managingSilo)}
                        className="wm-btn-secondary py-1 px-2.5 text-xs"
                      >
                        {locale === "vi" ? "Kiểm tra sức khỏe ngay" : "Probe Health Now"}
                      </button>
                      <button
                        type="button"
                        disabled={siloBusy}
                        data-testid="silo-push-now-btn"
                        onClick={() => void handlePushSiloEntitlements(managingSilo)}
                        className="wm-btn-primary py-1 px-2.5 text-xs"
                      >
                        {locale === "vi" ? "Đẩy quyền tức thì" : "Push Entitlements Now"}
                      </button>
                    </div>
                  </div>
                  {activeSilo.lastProbeSummary && (
                    <p className="m-0 font-mono text-xs text-[var(--text-secondary)] break-all">
                      {activeSilo.lastProbeSummary}
                    </p>
                  )}
                </div>
              )}

              <form onSubmit={(e) => void handleBootstrapSilo(e)} className="space-y-4">
                <div className="grid gap-4 md:grid-cols-2">
                  <label className="block text-sm">
                    <span className="font-medium text-[var(--text-primary)]">
                      {locale === "vi" ? "Tên miền Silo công khai" : "Public Silo Domain"}
                    </span>
                    <input
                      required
                      name="siloDomain"
                      data-testid="silo-domain-input"
                      value={siloDomain}
                      onChange={(e) => setSiloDomain(e.target.value)}
                      placeholder={`${managingSilo.slug}.qsystem.vn`}
                      className="wm-input mt-1.5 font-mono"
                    />
                  </label>
                  <label className="block text-sm">
                    <span className="font-medium text-[var(--text-primary)]">
                      {locale === "vi" ? "Địa chỉ nội bộ QSystem API" : "Internal QSystem API URL"}
                    </span>
                    <input
                      required
                      type="url"
                      name="siloApiUrl"
                      data-testid="silo-api-url-input"
                      value={siloApiUrl}
                      onChange={(e) => setSiloApiUrl(e.target.value)}
                      placeholder={`http://qsystem-${managingSilo.slug}-api:3001`}
                      className="wm-input mt-1.5 font-mono"
                    />
                  </label>
                  <label className="block text-sm md:col-span-2">
                    <span className="font-medium text-[var(--text-primary)]">
                      {locale === "vi" ? "Email Giám đốc / Chủ doanh nghiệp" : "Enterprise Admin Email"}
                    </span>
                    <input
                      type="email"
                      name="siloAdminEmail"
                      value={siloAdminEmail}
                      onChange={(e) => setSiloAdminEmail(e.target.value)}
                      className="wm-input mt-1.5"
                    />
                  </label>
                  <label className="flex items-center gap-2 text-xs text-[var(--text-secondary)] md:col-span-2 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={siloRotateHmac}
                      onChange={(e) => setSiloRotateHmac(e.target.checked)}
                    />
                    {locale === "vi"
                      ? "Xoay vòng (rotate) khóa HMAC Vault mới cho doanh nghiệp này"
                      : "Rotate per-tenant Vault HMAC key"}
                  </label>
                </div>

                {siloBootstrapResult && (
                  <div
                    data-testid="silo-bootstrap-blueprint"
                    className="rounded-xl border border-[var(--border-strong)] bg-[var(--surface-inset)] p-4 space-y-3"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-xs font-semibold text-[var(--text-primary)]">
                        {locale === "vi" ? "Lệnh dựng Silo trên máy chủ" : "Server Provision Command"}
                      </span>
                      <button
                        type="button"
                        onClick={async () => {
                          try {
                            await navigator.clipboard.writeText(siloBootstrapResult.provisionCommand);
                            setSiloCmdCopied(true);
                          } catch {
                            setSiloCmdCopied(false);
                          }
                        }}
                        className="wm-btn-secondary py-1 px-2 text-xs"
                      >
                        {siloCmdCopied ? m.common.copied : m.common.copy}
                      </button>
                    </div>
                    <pre className="m-0 overflow-x-auto rounded-lg bg-[var(--surface-card)] p-3 font-mono text-[11px] text-[var(--text-primary)]">
                      {siloBootstrapResult.provisionCommand}
                    </pre>
                    {siloBootstrapResult.oneTimeHmacSecret && (
                      <div className="wm-alert-warning px-3 py-2 text-xs">
                        <div className="font-semibold">
                          {locale === "vi" ? "Khóa HMAC hiển thị 1 lần:" : "One-time HMAC Secret:"}
                        </div>
                        <code className="block break-all font-mono mt-1 select-all">
                          {siloBootstrapResult.oneTimeHmacSecret}
                        </code>
                      </div>
                    )}
                  </div>
                )}

                <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
                  <button
                    type="button"
                    onClick={() => {
                      setManagingSilo(null);
                      setSiloBootstrapResult(null);
                    }}
                    className="wm-btn-secondary"
                  >
                    {m.common.close}
                  </button>
                  <button
                    type="submit"
                    disabled={siloBusy}
                    data-testid="silo-bootstrap-submit-btn"
                    className="wm-btn-primary"
                  >
                    {locale === "vi" ? "Lưu cấu hình & Sinh lệnh Silo" : "Bootstrap Silo Blueprint"}
                  </button>
                </div>
              </form>
            </div>
          );
        })()}
      </ModalDialog>

      <ConfirmDialog
        open={confirmState !== null}
        title={confirmState?.title ?? ""}
        description={confirmState?.description ?? ""}
        confirmLabel={confirmState?.confirmLabel ?? m.common.confirm}
        cancelLabel={m.common.cancel}
        busy={confirmBusy}
        onConfirm={() => void handleConfirmAccept()}
        onCancel={() => setConfirmState(null)}
      />
    </div>
  );
}
