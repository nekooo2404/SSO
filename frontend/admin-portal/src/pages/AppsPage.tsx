import { type FormEvent, useCallback, useEffect, useId, useRef, useState } from "react";
import { apiClient } from "../api/client";
import type {
  AdminMeResponse,
  AppResponse,
  SecretHandoffResult,
  TenantResponse
} from "../api/types";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { ModalDialog } from "../components/ModalDialog";
import {
  AlertMarkIcon,
  CheckMarkIcon,
  CopyMarkIcon,
  KeyMarkIcon,
  PlusMarkIcon,
  RefreshArrowsIcon
} from "../components/Icons";
import { statusPillClass } from "../components/statusStyles";
import { messages, type Locale } from "../i18n/messages";

interface AppsPageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
}

interface PendingConfirm {
  title: string;
  description: string;
  confirmLabel: string;
  destructive?: boolean;
  onConfirm: () => Promise<void>;
}

function splitList(raw: string): string[] {
  return raw
    .split(/[\n,]/)
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
}

export function AppsPage({ locale, currentUser }: AppsPageProps) {
  const m = messages[locale];
  const secretTitleId = useId();
  const tenantFilterId = useId();
  const secretDialogRef = useRef<HTMLDialogElement>(null);

  const [apps, setApps] = useState<AppResponse[]>([]);
  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [selectedTenantFilter, setSelectedTenantFilter] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [confirmState, setConfirmState] = useState<PendingConfirm | null>(null);
  const [confirmBusy, setConfirmBusy] = useState(false);

  const [showRegister, setShowRegister] = useState(false);
  const [tenantId, setTenantId] = useState(currentUser?.tenantId ?? "");
  const [appCode, setAppCode] = useState("");
  const [environment, setEnvironment] = useState("prod");
  const [clientId, setClientId] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [ownerEmail, setOwnerEmail] = useState("");
  const [fqdn, setFqdn] = useState("");
  const [redirectUris, setRedirectUris] = useState("https://crm.qtsgroup.vn/callback");
  const [logoutUri, setLogoutUri] = useState("");
  const [backchannelLogoutUri, setBackchannelLogoutUri] = useState("");
  const [serviceCidrs, setServiceCidrs] = useState("10.10.0.0/24");
  const [egressCidrs, setEgressCidrs] = useState("");
  const [port, setPort] = useState("443");
  const [healthPath, setHealthPath] = useState("/healthz");
  const [probeExemptNa, setProbeExemptNa] = useState(false);
  const [sharedVipApproved, setSharedVipApproved] = useState(false);

  const [ipChangeApp, setIpChangeApp] = useState<AppResponse | null>(null);
  const [ipServiceCidrs, setIpServiceCidrs] = useState("");
  const [ipEgressCidrs, setIpEgressCidrs] = useState("");
  const [ipPort, setIpPort] = useState("443");
  const [ipHealthPath, setIpHealthPath] = useState("/healthz");
  const [ipSharedVip, setIpSharedVip] = useState(false);

  const [secretModal, setSecretModal] = useState<SecretHandoffResult | null>(null);
  const [copiedSecret, setCopiedSecret] = useState(false);

  const load = useCallback(async (filterTenantId?: string) => {
    setLoading(true);
    setError(null);
    try {
      const [appList, tenantList] = await Promise.all([
        apiClient.listApps(filterTenantId || undefined),
        apiClient.listTenants().catch(() => [])
      ]);
      setApps(appList);
      setTenants(tenantList);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load applications");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load(selectedTenantFilter);
  }, [load, selectedTenantFilter]);

  useEffect(() => {
    const el = secretDialogRef.current;
    if (!el) return;
    if (secretModal) {
      if (!el.open) {
        if (typeof el.showModal === "function") {
          el.showModal();
        } else {
          el.setAttribute("open", "");
        }
      }
    } else if (el.open) {
      if (typeof el.close === "function") {
        el.close();
      } else {
        el.removeAttribute("open");
      }
    }
  }, [secretModal]);

  async function handleRegister(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setFeedback(null);
    try {
      const res = await apiClient.registerApp({
        tenantId: tenantId || undefined,
        appCode: appCode.trim(),
        environment: environment.trim(),
        clientId: clientId.trim() || undefined,
        displayName: displayName.trim(),
        ownerEmail: ownerEmail.trim(),
        fqdn: fqdn.trim(),
        redirectUris: splitList(redirectUris),
        logoutUri: logoutUri.trim() || undefined,
        backchannelLogoutUri: backchannelLogoutUri.trim() || undefined,
        probeExemptNa,
        serviceCidrs: splitList(serviceCidrs),
        egressCidrs: splitList(egressCidrs),
        port: Number(port),
        healthPath: healthPath.trim() || undefined,
        sharedVipApproved
      });
      setFeedback(`APP_REGISTER: ${res.operationId} (${res.approvalStatus})`);
      setShowRegister(false);
      await load(selectedTenantFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to register app");
    }
  }

  async function handleSecretHandoff(app: AppResponse) {
    setError(null);
    setFeedback(null);
    try {
      const result = await apiClient.secretHandoff(app.id);
      setCopiedSecret(false);
      setSecretModal(result);
      await load(selectedTenantFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Secret handoff failed");
    }
  }

  async function handleCopySecret() {
    if (!secretModal) return;
    try {
      await navigator.clipboard?.writeText(secretModal.clientSecret);
      setCopiedSecret(true);
    } catch {
      setCopiedSecret(false);
    }
  }

  function openIpChange(app: AppResponse) {
    setError(null);
    setFeedback(null);
    setIpChangeApp(app);
    setIpServiceCidrs(app.activeIpConfig?.serviceCidrs.join(", ") ?? "10.20.0.0/24");
    setIpEgressCidrs(app.activeIpConfig?.egressCidrs.join(", ") ?? "");
    setIpPort(String(app.activeIpConfig?.port ?? 443));
    setIpHealthPath(app.activeIpConfig?.healthPath ?? "/healthz");
    setIpSharedVip(app.activeIpConfig?.sharedVipApproved ?? false);
  }

  async function handleSubmitIpChange(e: FormEvent) {
    e.preventDefault();
    if (!ipChangeApp) return;
    setError(null);
    setFeedback(null);
    try {
      const res = await apiClient.requestAppIpChange(ipChangeApp.id, {
        serviceCidrs: splitList(ipServiceCidrs),
        egressCidrs: splitList(ipEgressCidrs),
        port: Number(ipPort),
        healthPath: ipHealthPath.trim() || undefined,
        sharedVipApproved: ipSharedVip,
        expectedVersion: ipChangeApp.version
      });
      setFeedback(`APP_IP_CHANGE: ${res.operationId} (${res.approvalStatus})`);
      setIpChangeApp(null);
      await load(selectedTenantFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to request IP change");
    }
  }

  async function runAction(action: () => Promise<unknown>, successMsg: string) {
    setError(null);
    setFeedback(null);
    try {
      await action();
      setFeedback(successMsg);
      await load(selectedTenantFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Action failed");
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
      <div className="flex flex-wrap items-end justify-between gap-4 border-b border-[#EAEAEA] pb-5">
        <div>
          <h1 className="font-editorial m-0 text-3xl font-semibold text-[#111111]">
            {m.apps.title}
          </h1>
          <p className="mt-1.5 text-sm text-[#5F5E5B]">{m.apps.subtitle}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {currentUser?.global && tenants.length > 0 && (
            <div className="flex items-center gap-2">
              <label htmlFor={tenantFilterId} className="sr-only">
                {m.common.filterByTenant}
              </label>
              <select
                id={tenantFilterId}
                value={selectedTenantFilter}
                onChange={(e) => setSelectedTenantFilter(e.target.value)}
                className="wm-input w-auto py-1.5 px-2.5 text-xs"
              >
                <option value="">{m.common.allTenants}</option>
                {tenants.map((t) => (
                  <option key={t.id} value={t.id}>
                    {t.displayName} ({t.slug})
                  </option>
                ))}
              </select>
            </div>
          )}
          <button
            type="button"
            onClick={() => void load(selectedTenantFilter)}
            className="wm-btn-secondary"
          >
            <RefreshArrowsIcon className={`h-4 w-4 text-[#5F5E5B] ${loading ? "animate-spin" : ""}`} />
            {m.common.refresh}
          </button>
          <button
            type="button"
            aria-haspopup="dialog"
            data-testid="open-register-app-btn"
            onClick={() => {
              setError(null);
              setFeedback(null);
              setShowRegister(true);
            }}
            className="wm-btn-primary"
          >
            <PlusMarkIcon className="h-4 w-4" />
            {m.apps.registerButton}
          </button>
        </div>
      </div>

      {error && !showRegister && !ipChangeApp && (
        <div
          role="alert"
          className="rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
        >
          {error}
        </div>
      )}
      {feedback && (
        <div
          role="status"
          className="rounded-md border border-[#D2E3CF] bg-[#EDF3EC] px-4 py-3 text-sm text-[#27512B]"
        >
          {feedback}
        </div>
      )}

      <ModalDialog
        open={showRegister}
        title={m.apps.registerTitle}
        size="xl"
        closeLabel={m.common.close}
        testId="register-app-modal"
        onClose={() => {
          setShowRegister(false);
          setError(null);
        }}
      >
        <form onSubmit={(e) => void handleRegister(e)} className="space-y-5">
          {error && (
            <div
              role="alert"
              className="rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
            >
              {error}
            </div>
          )}
          <div className="grid gap-4 md:grid-cols-3">
            {currentUser?.global && (
              <label className="block text-sm">
                <span className="font-medium text-[#111111]">{m.common.tenant}</span>
                <select
                  required
                  value={tenantId}
                  onChange={(e) => setTenantId(e.target.value)}
                  className="wm-input mt-1.5"
                >
                  <option value="">--</option>
                  {tenants.map((t) => (
                    <option key={t.id} value={t.id}>
                      {t.displayName} ({t.slug})
                    </option>
                  ))}
                </select>
              </label>
            )}
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.appCode}</span>
              <input
                required
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={appCode}
                onChange={(e) => setAppCode(e.target.value)}
                placeholder="crm"
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.environment}</span>
              <select
                value={environment}
                onChange={(e) => setEnvironment(e.target.value)}
                className="wm-input mt-1.5 font-mono"
              >
                <option value="dev">dev</option>
                <option value="uat">uat</option>
                <option value="prod">prod</option>
              </select>
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.displayName}</span>
              <input
                required
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                className="wm-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.ownerEmail}</span>
              <input
                required
                type="email"
                autoComplete="email"
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={ownerEmail}
                onChange={(e) => setOwnerEmail(e.target.value)}
                className="wm-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.fqdn}</span>
              <input
                required
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={fqdn}
                onChange={(e) => setFqdn(e.target.value)}
                placeholder="crm.qtsgroup.vn"
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.clientId}</span>
              <input
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={clientId}
                onChange={(e) => setClientId(e.target.value)}
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.serviceCidrs}</span>
              <input
                required
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={serviceCidrs}
                onChange={(e) => setServiceCidrs(e.target.value)}
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.egressCidrs}</span>
              <input
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={egressCidrs}
                onChange={(e) => setEgressCidrs(e.target.value)}
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.port}</span>
              <input
                required
                type="number"
                value={port}
                onChange={(e) => setPort(e.target.value)}
                className="wm-input mt-1.5 tabular-nums"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.healthPath}</span>
              <input
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={healthPath}
                onChange={(e) => setHealthPath(e.target.value)}
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.logoutUri}</span>
              <input
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={logoutUri}
                onChange={(e) => setLogoutUri(e.target.value)}
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-[#111111]">{m.apps.redirectUris}</span>
              <textarea
                required
                rows={2}
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={redirectUris}
                onChange={(e) => setRedirectUris(e.target.value)}
                className="wm-input mt-1.5 font-mono text-xs"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.apps.backchannelLogoutUri}</span>
              <input
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={backchannelLogoutUri}
                onChange={(e) => setBackchannelLogoutUri(e.target.value)}
                className="wm-input mt-1.5 font-mono"
              />
            </label>
          </div>
          <div className="flex flex-wrap gap-6 text-sm">
            <label className="inline-flex items-center gap-2 font-medium text-[#2F3437] cursor-pointer">
              <input
                type="checkbox"
                checked={probeExemptNa}
                onChange={(e) => setProbeExemptNa(e.target.checked)}
                className="h-4 w-4 rounded border-[#D4D3CE]"
              />
              {m.apps.probeExemptNa}
            </label>
            <label className="inline-flex items-center gap-2 font-medium text-[#2F3437] cursor-pointer">
              <input
                type="checkbox"
                checked={sharedVipApproved}
                onChange={(e) => setSharedVipApproved(e.target.checked)}
                className="h-4 w-4 rounded border-[#D4D3CE]"
              />
              {m.apps.sharedVipApproved}
            </label>
          </div>
          <div className="flex justify-end gap-2 border-t border-[#EAEAEA] pt-4">
            <button
              type="button"
              onClick={() => {
                setShowRegister(false);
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
        open={ipChangeApp !== null}
        title={
          ipChangeApp
            ? `${m.apps.ipChangeTitle} — ${ipChangeApp.displayName} (v${ipChangeApp.version})`
            : m.apps.ipChangeTitle
        }
        size="md"
        closeLabel={m.common.close}
        testId="ip-change-modal"
        onClose={() => {
          setIpChangeApp(null);
          setError(null);
        }}
      >
        {ipChangeApp && (
          <form onSubmit={(e) => void handleSubmitIpChange(e)} className="space-y-5">
            {error && (
              <div
                role="alert"
                className="rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
              >
                {error}
              </div>
            )}
            <div className="grid gap-4 md:grid-cols-2">
              <label className="block text-sm">
                <span className="font-medium text-[#111111]">{m.apps.serviceCidrs}</span>
                <input
                  required
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={ipServiceCidrs}
                  onChange={(e) => setIpServiceCidrs(e.target.value)}
                  className="wm-input mt-1.5 font-mono"
                />
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[#111111]">{m.apps.egressCidrs}</span>
                <input
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={ipEgressCidrs}
                  onChange={(e) => setIpEgressCidrs(e.target.value)}
                  className="wm-input mt-1.5 font-mono"
                />
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[#111111]">{m.apps.port}</span>
                <input
                  required
                  type="number"
                  value={ipPort}
                  onChange={(e) => setIpPort(e.target.value)}
                  className="wm-input mt-1.5 tabular-nums"
                />
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[#111111]">{m.apps.healthPath}</span>
                <input
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={ipHealthPath}
                  onChange={(e) => setIpHealthPath(e.target.value)}
                  className="wm-input mt-1.5 font-mono"
                />
              </label>
            </div>
            <label className="inline-flex items-center gap-2 text-sm font-medium text-[#2F3437] cursor-pointer">
              <input
                type="checkbox"
                checked={ipSharedVip}
                onChange={(e) => setIpSharedVip(e.target.checked)}
                className="h-4 w-4 rounded border-[#D4D3CE]"
              />
              {m.apps.sharedVipApproved}
            </label>
            <div className="flex justify-end gap-2 border-t border-[#EAEAEA] pt-4">
              <button
                type="button"
                onClick={() => {
                  setIpChangeApp(null);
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
        )}
      </ModalDialog>

      <div className="space-y-4">
        {apps.length === 0 ? (
          <div className="wm-card p-10 text-center text-sm text-[#5F5E5B]">
            {loading ? m.common.loading : m.common.noData}
          </div>
        ) : (
          apps.map((app) => {
            const canManageSecretAndIp =
              app.status === "REGISTERED" || app.status === "PILOT" || app.status === "ACTIVE";
            return (
              <article
                key={app.id}
                data-testid={`app-card-${app.appCode}`}
                className="wm-card p-6 space-y-4"
              >
                <div className="flex flex-wrap items-start justify-between gap-4">
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <h2 className="m-0 text-base font-semibold text-[#111111]">
                        {app.displayName}
                      </h2>
                      <span className="wm-pill border border-[#C2E2F7] bg-[#E1F3FE] text-[#185882] font-mono">
                        {app.appCode} · {app.environment}
                      </span>
                      <span className={`wm-pill ${statusPillClass(app.status)}`}>{app.status}</span>
                      {app.probeExemptNa && (
                        <span className="wm-pill border border-[#EFE0B2] bg-[#FBF3DB] text-[#7A5100]">
                          PROBE N/A
                        </span>
                      )}
                    </div>
                    <p className="mt-2 mb-0 text-xs text-[#5F5E5B] tabular-nums">
                      Client: <span className="font-mono text-[#111111]">{app.clientId}</span> · FQDN:{" "}
                      <span className="font-mono text-[#111111]">{app.fqdn}</span> · v{app.version}
                    </p>
                  </div>

                  <div className="flex flex-wrap gap-1.5">
                    {app.status === "PENDING_NETWORK" && (
                      <button
                        type="button"
                        onClick={() =>
                          void runAction(
                            () => apiClient.finalizeAppRegistration(app.id),
                            m.apps.finalizeRegistration
                          )
                        }
                        className="wm-btn-primary py-1.5 px-3 text-xs"
                      >
                        {m.apps.finalizeRegistration}
                      </button>
                    )}
                    {app.status === "REGISTERED" && (
                      <button
                        type="button"
                        onClick={() =>
                          void runAction(
                            () => apiClient.promoteAppPilot(app.id, app.version),
                            m.apps.promotePilot
                          )
                        }
                        className="wm-btn-primary py-1.5 px-3 text-xs"
                      >
                        {m.apps.promotePilot}
                      </button>
                    )}
                    {app.status === "PILOT" && (
                      <button
                        type="button"
                        onClick={() =>
                          void runAction(
                            () => apiClient.activateApp(app.id, app.version),
                            m.apps.activate
                          )
                        }
                        className="wm-btn-primary py-1.5 px-3 text-xs"
                      >
                        {m.apps.activate}
                      </button>
                    )}
                    {canManageSecretAndIp && (
                      <>
                        <button
                          type="button"
                          data-testid={`secret-handoff-btn-${app.id}`}
                          disabled={app.secretHandedOff}
                          onClick={() => void handleSecretHandoff(app)}
                          className="wm-btn-secondary py-1.5 px-2.5 text-xs"
                        >
                          <KeyMarkIcon className="h-3.5 w-3.5 text-[#5F5E5B]" />
                          {app.secretHandedOff ? m.apps.secretAlreadyHandedOff : m.apps.secretHandoff}
                        </button>
                        <button
                          type="button"
                          onClick={() => openIpChange(app)}
                          className="wm-btn-secondary py-1.5 px-2.5 text-xs"
                        >
                          {m.apps.ipChangeButton}
                        </button>
                      </>
                    )}
                    {app.status !== "DETACHED" && app.status !== "DELETED" && app.status !== "DRAFT" && (
                      <button
                        type="button"
                        onClick={() =>
                          setConfirmState({
                            title: m.apps.confirmOffboardTitle,
                            description: m.apps.confirmOffboardBody(app.displayName),
                            confirmLabel: m.apps.offboardButton,
                            onConfirm: () =>
                              runAction(
                                () =>
                                  apiClient.requestAppOffboard(app.id, {
                                    expectedVersion: app.version
                                  }),
                                m.apps.offboardButton
                              )
                          })
                        }
                        className="wm-btn-danger py-1.5 px-2.5 text-xs"
                      >
                        {m.apps.offboardButton}
                      </button>
                    )}
                    {app.status === "DETACHED" && (
                      <button
                        type="button"
                        onClick={() =>
                          setConfirmState({
                            title: m.apps.confirmFinalizeOffboardTitle,
                            description: m.apps.confirmFinalizeOffboardBody(app.displayName),
                            confirmLabel: m.apps.finalizeOffboardButton,
                            onConfirm: () =>
                              runAction(
                                () => apiClient.finalizeAppOffboard(app.id),
                                m.apps.finalizeOffboardButton
                              )
                          })
                        }
                        className="wm-btn-danger-solid py-1.5 px-2.5 text-xs"
                      >
                        {m.apps.finalizeOffboardButton}
                      </button>
                    )}
                  </div>
                </div>

                {(app.activeIpConfig || app.stagedIpConfig) && (
                  <div className="grid gap-4 border-t border-[#EAEAEA] pt-4 md:grid-cols-2">
                    {app.activeIpConfig && (
                      <div className="space-y-1.5 text-xs">
                        <div className="flex items-center justify-between gap-2 font-medium text-[#111111]">
                          <span className="tabular-nums">
                            {m.apps.activeIpLabel} (v{app.activeIpConfig.configVersion})
                          </span>
                          <span className={`wm-pill ${statusPillClass(app.activeIpConfig.probeStatus)}`}>
                            {m.apps.probeLabel}: {app.activeIpConfig.probeStatus}
                          </span>
                        </div>
                        <div className="rounded-md border border-[#EAEAEA] bg-[#F7F6F3] px-3 py-2 font-mono text-[#2F3437] tabular-nums">
                          CIDR: {app.activeIpConfig.serviceCidrs.join(", ")} · :
                          {app.activeIpConfig.port}
                          {app.activeIpConfig.healthPath ? ` (${app.activeIpConfig.healthPath})` : ""}
                        </div>
                      </div>
                    )}

                    {app.stagedIpConfig && (
                      <div
                        data-testid={`staged-ip-box-${app.stagedIpConfig.id}`}
                        className="space-y-2 text-xs"
                      >
                        <div className="flex items-center justify-between gap-2 font-medium text-[#7A5100]">
                          <span className="tabular-nums">
                            {m.apps.stagedIpLabel} (v{app.stagedIpConfig.configVersion})
                          </span>
                          <span className={`wm-pill ${statusPillClass(app.stagedIpConfig.probeStatus)}`}>
                            {m.apps.probeLabel}: {app.stagedIpConfig.probeStatus}
                          </span>
                        </div>
                        <div className="rounded-md border border-[#EFE0B2] bg-[#FBF3DB]/60 px-3 py-2 font-mono text-[#2F3437] tabular-nums">
                          CIDR: {app.stagedIpConfig.serviceCidrs.join(", ")} · :
                          {app.stagedIpConfig.port}
                          {app.stagedIpConfig.healthPath ? ` (${app.stagedIpConfig.healthPath})` : ""}
                        </div>
                        <div className="flex flex-wrap gap-2">
                          <button
                            type="button"
                            data-testid={`ip-cutover-btn-${app.stagedIpConfig.id}`}
                            onClick={() => {
                              const stagedId = app.stagedIpConfig!.id;
                              setConfirmState({
                                title: m.apps.confirmCutoverTitle,
                                description: m.apps.confirmCutoverBody(app.displayName),
                                confirmLabel: m.apps.cutoverButton,
                                destructive: false,
                                onConfirm: () =>
                                  runAction(
                                    () => apiClient.cutoverAppIpConfig(app.id, stagedId),
                                    m.apps.cutoverButton
                                  )
                              });
                            }}
                            className="wm-btn-primary py-1 px-2.5 text-xs"
                          >
                            {m.apps.cutoverButton}
                          </button>
                          <button
                            type="button"
                            data-testid={`ip-rollback-btn-${app.stagedIpConfig.id}`}
                            onClick={() => {
                              const stagedId = app.stagedIpConfig!.id;
                              setConfirmState({
                                title: m.apps.confirmRollbackTitle,
                                description: m.apps.confirmRollbackBody(app.displayName),
                                confirmLabel: m.apps.rollbackButton,
                                onConfirm: () =>
                                  runAction(
                                    () => apiClient.rollbackAppIpConfig(app.id, stagedId),
                                    m.apps.rollbackButton
                                  )
                              });
                            }}
                            className="wm-btn-danger py-1 px-2.5 text-xs"
                          >
                            {m.apps.rollbackButton}
                          </button>
                        </div>
                      </div>
                    )}
                  </div>
                )}
              </article>
            );
          })
        )}
      </div>

      {/* Native <dialog> modal for one-time secret handoff (modern-web-guidance: dialog) */}
      {secretModal && (
        <dialog
          ref={secretDialogRef}
          {...({ closedby: "closerequest" } as Record<string, string>)}
          aria-labelledby={secretTitleId}
          data-testid="secret-handoff-modal"
          onCancel={(e) => {
            e.preventDefault();
            setSecretModal(null);
          }}
          className="wm-dialog"
        >
          <div className="p-6 space-y-5">
            <div className="flex items-start gap-3">
              <span className="mt-0.5 inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-md border border-[#EFE0B2] bg-[#FBF3DB] text-[#7A5100]">
                <AlertMarkIcon className="h-4 w-4" />
              </span>
              <div className="space-y-2">
                <h1 id={secretTitleId} className="m-0 text-base font-semibold text-[#111111]">
                  {m.apps.secretModalTitle}
                </h1>
                <p className="m-0 rounded-md border border-[#EFE0B2] bg-[#FBF3DB]/70 p-3 text-xs leading-relaxed text-[#7A5100]">
                  {m.apps.secretModalWarning}
                </p>
              </div>
            </div>

            <div className="space-y-3 text-sm">
              <div>
                <div className="text-xs font-medium text-[#5F5E5B]">Client ID</div>
                <div className="mt-0.5 font-mono text-[#111111]">{secretModal.clientId}</div>
              </div>
              <div>
                <div className="text-xs font-medium text-[#5F5E5B]">{m.apps.issuerLabel}</div>
                <div className="mt-0.5 break-all font-mono text-xs text-[#2F3437]">
                  {secretModal.issuer}
                </div>
              </div>
              <div>
                <div className="text-xs font-medium text-[#5F5E5B]">{m.apps.clientSecretLabel}</div>
                <div className="mt-1.5 flex items-center justify-between gap-2 rounded-md border border-[#EAEAEA] bg-[#F7F6F3] px-3 py-2.5">
                  <code className="break-all font-mono text-sm font-semibold text-[#111111] select-all">
                    {secretModal.clientSecret}
                  </code>
                  <button
                    type="button"
                    autoFocus
                    onClick={() => void handleCopySecret()}
                    className="wm-btn-secondary shrink-0 py-1 px-2.5 text-xs"
                  >
                    {copiedSecret ? (
                      <CheckMarkIcon className="h-3.5 w-3.5 text-[#27512B]" />
                    ) : (
                      <CopyMarkIcon className="h-3.5 w-3.5 text-[#5F5E5B]" />
                    )}
                    {copiedSecret ? m.common.copied : m.common.copy}
                  </button>
                </div>
              </div>
            </div>

            <div className="flex justify-end border-t border-[#EAEAEA] pt-4">
              <button
                type="button"
                data-testid="close-secret-modal-btn"
                onClick={() => setSecretModal(null)}
                className="wm-btn-primary"
              >
                {m.common.close}
              </button>
            </div>
          </div>
        </dialog>
      )}

      <ConfirmDialog
        open={confirmState !== null}
        title={confirmState?.title ?? ""}
        description={confirmState?.description ?? ""}
        confirmLabel={confirmState?.confirmLabel ?? m.common.confirm}
        cancelLabel={m.common.cancel}
        destructive={confirmState?.destructive ?? true}
        busy={confirmBusy}
        onConfirm={() => void handleConfirmAccept()}
        onCancel={() => setConfirmState(null)}
      />
    </div>
  );
}
