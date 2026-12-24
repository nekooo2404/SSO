import { type FormEvent, useCallback, useEffect, useState } from "react";
import {
  AlertTriangle,
  ArrowRightLeft,
  Check,
  Copy,
  KeyRound,
  Network,
  Plus,
  RefreshCw,
  RotateCcw
} from "lucide-react";
import { apiClient } from "../api/client";
import type {
  AdminMeResponse,
  AppResponse,
  SecretHandoffResult,
  TenantResponse
} from "../api/types";
import { statusPillClass } from "../components/statusStyles";
import { messages, type Locale } from "../i18n/messages";

interface AppsPageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
}

function splitList(raw: string): string[] {
  return raw
    .split(/[\n,]/)
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
}

export function AppsPage({ locale, currentUser }: AppsPageProps) {
  const m = messages[locale];
  const [apps, setApps] = useState<AppResponse[]>([]);
  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);

  const [showRegister, setShowRegister] = useState(false);
  const [tenantId, setTenantId] = useState(currentUser?.tenantId ?? "");
  const [appCode, setAppCode] = useState("");
  const [environment, setEnvironment] = useState("prod");
  const [clientId, setClientId] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [ownerEmail, setOwnerEmail] = useState("");
  const [fqdn, setFqdn] = useState("");
  const [redirectUris, setRedirectUris] = useState("https://app.example.vn/callback");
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

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [appList, tenantList] = await Promise.all([
        apiClient.listApps(),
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
    void load();
  }, [load]);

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
      await load();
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
      await load();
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
      await load();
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
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Action failed");
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-xl font-semibold tracking-tight text-[#eef2f8]">{m.apps.title}</h2>
          <p className="mt-0.5 text-sm text-[#9fb0c9]">{m.apps.subtitle}</p>
        </div>
        <div className="flex items-center gap-2">
          <button type="button" onClick={() => void load()} className="obs-btn-secondary">
            <RefreshCw className={`h-4 w-4 text-[#9fb0c9] ${loading ? "animate-spin" : ""}`} />
            {m.common.refresh}
          </button>
          <button
            type="button"
            onClick={() => setShowRegister((prev) => !prev)}
            className="obs-btn-primary"
          >
            <Plus className="h-4 w-4" />
            {m.apps.registerButton}
          </button>
        </div>
      </div>

      {error && (
        <div
          role="alert"
          className="rounded-lg border border-rose-500/35 bg-rose-500/12 px-4 py-3 text-sm text-rose-200"
        >
          {error}
        </div>
      )}
      {feedback && (
        <div className="rounded-lg border border-emerald-500/35 bg-emerald-500/12 px-4 py-3 text-sm text-emerald-200">
          {feedback}
        </div>
      )}

      {showRegister && (
        <form
          onSubmit={(e) => void handleRegister(e)}
          className="rounded-xl border border-[#2d4061] bg-[#131b2b] p-5 space-y-4"
        >
          <h3 className="text-base font-semibold text-[#eef2f8]">{m.apps.registerTitle}</h3>
          <div className="grid gap-4 md:grid-cols-3">
            {currentUser?.global && (
              <label className="block text-sm">
                <span className="font-medium text-[#dbe4f3]">{m.common.tenant}</span>
                <select
                  required
                  value={tenantId}
                  onChange={(e) => setTenantId(e.target.value)}
                  className="obs-input mt-1.5"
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
              <span className="font-medium text-[#dbe4f3]">{m.apps.appCode}</span>
              <input
                required
                value={appCode}
                onChange={(e) => setAppCode(e.target.value)}
                placeholder="crm"
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.environment}</span>
              <select
                value={environment}
                onChange={(e) => setEnvironment(e.target.value)}
                className="obs-input mt-1.5"
              >
                <option value="dev">dev</option>
                <option value="uat">uat</option>
                <option value="prod">prod</option>
              </select>
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.displayName}</span>
              <input
                required
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                className="obs-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.ownerEmail}</span>
              <input
                required
                type="email"
                value={ownerEmail}
                onChange={(e) => setOwnerEmail(e.target.value)}
                className="obs-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.fqdn}</span>
              <input
                required
                value={fqdn}
                onChange={(e) => setFqdn(e.target.value)}
                placeholder="crm.acme.vn"
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.clientId}</span>
              <input
                value={clientId}
                onChange={(e) => setClientId(e.target.value)}
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.serviceCidrs}</span>
              <input
                required
                value={serviceCidrs}
                onChange={(e) => setServiceCidrs(e.target.value)}
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.egressCidrs}</span>
              <input
                value={egressCidrs}
                onChange={(e) => setEgressCidrs(e.target.value)}
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.port}</span>
              <input
                required
                type="number"
                value={port}
                onChange={(e) => setPort(e.target.value)}
                className="obs-input mt-1.5 tabular-nums"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.healthPath}</span>
              <input
                value={healthPath}
                onChange={(e) => setHealthPath(e.target.value)}
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.logoutUri}</span>
              <input
                value={logoutUri}
                onChange={(e) => setLogoutUri(e.target.value)}
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-[#dbe4f3]">{m.apps.redirectUris}</span>
              <textarea
                required
                rows={2}
                value={redirectUris}
                onChange={(e) => setRedirectUris(e.target.value)}
                className="obs-input mt-1.5 font-mono text-xs"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.backchannelLogoutUri}</span>
              <input
                value={backchannelLogoutUri}
                onChange={(e) => setBackchannelLogoutUri(e.target.value)}
                className="obs-input mt-1.5 font-mono"
              />
            </label>
          </div>
          <div className="flex flex-wrap gap-6 text-sm">
            <label className="inline-flex items-center gap-2 font-medium text-[#dbe4f3] cursor-pointer">
              <input
                type="checkbox"
                checked={probeExemptNa}
                onChange={(e) => setProbeExemptNa(e.target.checked)}
                className="h-4 w-4 rounded border-[#2d4061] bg-[#0b101b] accent-[#3b82f6]"
              />
              {m.apps.probeExemptNa}
            </label>
            <label className="inline-flex items-center gap-2 font-medium text-[#dbe4f3] cursor-pointer">
              <input
                type="checkbox"
                checked={sharedVipApproved}
                onChange={(e) => setSharedVipApproved(e.target.checked)}
                className="h-4 w-4 rounded border-[#2d4061] bg-[#0b101b] accent-[#3b82f6]"
              />
              {m.apps.sharedVipApproved}
            </label>
          </div>
          <div className="flex justify-end gap-2 border-t border-[#1e2b42] pt-4">
            <button
              type="button"
              onClick={() => setShowRegister(false)}
              className="obs-btn-secondary"
            >
              {m.common.cancel}
            </button>
            <button type="submit" className="obs-btn-primary">
              {m.common.submit}
            </button>
          </div>
        </form>
      )}

      {ipChangeApp && (
        <form
          onSubmit={(e) => void handleSubmitIpChange(e)}
          className="rounded-xl border border-[#3b82f6]/40 bg-[#131b2b] p-5 space-y-4"
        >
          <h3 className="text-base font-semibold text-[#eef2f8] tabular-nums">
            {m.apps.ipChangeTitle} — {ipChangeApp.displayName} (v{ipChangeApp.version})
          </h3>
          <div className="grid gap-4 md:grid-cols-2">
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.serviceCidrs}</span>
              <input
                required
                value={ipServiceCidrs}
                onChange={(e) => setIpServiceCidrs(e.target.value)}
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.egressCidrs}</span>
              <input
                value={ipEgressCidrs}
                onChange={(e) => setIpEgressCidrs(e.target.value)}
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.port}</span>
              <input
                required
                type="number"
                value={ipPort}
                onChange={(e) => setIpPort(e.target.value)}
                className="obs-input mt-1.5 tabular-nums"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.apps.healthPath}</span>
              <input
                value={ipHealthPath}
                onChange={(e) => setIpHealthPath(e.target.value)}
                className="obs-input mt-1.5 font-mono"
              />
            </label>
          </div>
          <label className="inline-flex items-center gap-2 text-sm font-medium text-[#dbe4f3] cursor-pointer">
            <input
              type="checkbox"
              checked={ipSharedVip}
              onChange={(e) => setIpSharedVip(e.target.checked)}
              className="h-4 w-4 rounded border-[#2d4061] bg-[#0b101b] accent-[#3b82f6]"
            />
            {m.apps.sharedVipApproved}
          </label>
          <div className="flex justify-end gap-2 border-t border-[#1e2b42] pt-4">
            <button type="button" onClick={() => setIpChangeApp(null)} className="obs-btn-secondary">
              {m.common.cancel}
            </button>
            <button type="submit" className="obs-btn-primary">
              {m.common.submit}
            </button>
          </div>
        </form>
      )}

      <div className="space-y-4">
        {apps.length === 0 ? (
          <div className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-8 text-center text-sm text-[#9fb0c9]">
            {loading ? m.common.loading : m.common.noData}
          </div>
        ) : (
          apps.map((app) => (
            <div
              key={app.id}
              data-testid={`app-card-${app.appCode}`}
              className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-5 space-y-4"
            >
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                  <div className="flex flex-wrap items-center gap-2">
                    <h3 className="text-base font-semibold text-[#eef2f8]">{app.displayName}</h3>
                    <span className="rounded-full border border-sky-500/30 bg-sky-500/15 px-2.5 py-0.5 font-mono text-xs font-semibold text-sky-300">
                      {app.appCode} · {app.environment}
                    </span>
                    <span
                      className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${statusPillClass(
                        app.status
                      )}`}
                    >
                      {app.status}
                    </span>
                    {app.probeExemptNa && (
                      <span className="rounded-full border border-amber-500/30 bg-amber-500/15 px-2 py-0.5 text-xs font-medium text-amber-300">
                        PROBE N/A
                      </span>
                    )}
                  </div>
                  <p className="mt-1.5 text-xs text-[#9fb0c9] tabular-nums">
                    Client: <span className="font-mono text-[#dbe4f3]">{app.clientId}</span> · FQDN:{" "}
                    <span className="font-mono text-[#dbe4f3]">{app.fqdn}</span> · v{app.version}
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
                      className="rounded-md bg-[#2563eb] px-2.5 py-1.5 text-xs font-medium text-white hover:bg-[#1d4ed8] transition-colors cursor-pointer"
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
                      className="rounded-md bg-[#2563eb] px-2.5 py-1.5 text-xs font-medium text-white hover:bg-[#1d4ed8] transition-colors cursor-pointer"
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
                      className="rounded-md bg-emerald-600 px-2.5 py-1.5 text-xs font-medium text-white hover:bg-emerald-500 transition-colors cursor-pointer"
                    >
                      {m.apps.activate}
                    </button>
                  )}
                  <button
                    type="button"
                    data-testid={`secret-handoff-btn-${app.id}`}
                    disabled={app.secretHandedOff}
                    onClick={() => void handleSecretHandoff(app)}
                    className="inline-flex items-center gap-1 rounded-md border border-amber-500/35 bg-amber-500/12 px-2.5 py-1.5 text-xs font-medium text-amber-200 hover:bg-amber-500/20 disabled:cursor-not-allowed disabled:opacity-45 transition-colors cursor-pointer"
                  >
                    <KeyRound className="h-3.5 w-3.5" />
                    {app.secretHandedOff ? m.apps.secretAlreadyHandedOff : m.apps.secretHandoff}
                  </button>
                  <button
                    type="button"
                    onClick={() => openIpChange(app)}
                    className="inline-flex items-center gap-1 rounded-md border border-[#2d4061] bg-[#0e1420] px-2.5 py-1.5 text-xs font-medium text-[#dbe4f3] hover:bg-[#192438] transition-colors cursor-pointer"
                  >
                    <Network className="h-3.5 w-3.5 text-[#9fb0c9]" />
                    {m.apps.ipChangeButton}
                  </button>
                  {app.status !== "DETACHED" && app.status !== "DELETED" && (
                    <button
                      type="button"
                      onClick={() =>
                        void runAction(
                          () =>
                            apiClient.requestAppOffboard(app.id, { expectedVersion: app.version }),
                          m.apps.offboardButton
                        )
                      }
                      className="rounded-md border border-rose-500/35 bg-rose-500/12 px-2.5 py-1.5 text-xs font-medium text-rose-300 hover:bg-rose-500/20 transition-colors cursor-pointer"
                    >
                      {m.apps.offboardButton}
                    </button>
                  )}
                  {app.status === "DETACHED" && (
                    <button
                      type="button"
                      onClick={() =>
                        void runAction(
                          () => apiClient.finalizeAppOffboard(app.id),
                          m.apps.finalizeOffboardButton
                        )
                      }
                      className="rounded-md bg-rose-600 px-2.5 py-1.5 text-xs font-medium text-white hover:bg-rose-500 transition-colors cursor-pointer"
                    >
                      {m.apps.finalizeOffboardButton}
                    </button>
                  )}
                </div>
              </div>

              {(app.activeIpConfig || app.stagedIpConfig) && (
                <div className="grid gap-4 border-t border-[#1e2b42] pt-4 md:grid-cols-2">
                  {app.activeIpConfig && (
                    <div className="space-y-1.5 text-xs">
                      <div className="flex items-center justify-between gap-2 font-semibold text-[#dbe4f3]">
                        <span className="tabular-nums">
                          {m.apps.activeIpLabel} (v{app.activeIpConfig.configVersion})
                        </span>
                        <span
                          className={`rounded px-1.5 py-0.5 text-[11px] font-semibold ${statusPillClass(
                            app.activeIpConfig.probeStatus
                          )}`}
                        >
                          {m.apps.probeLabel}: {app.activeIpConfig.probeStatus}
                        </span>
                      </div>
                      <div className="rounded-md bg-[#0b101b] px-3 py-2 font-mono text-[#9fb0c9] tabular-nums">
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
                      <div className="flex items-center justify-between gap-2 font-semibold text-amber-200">
                        <span className="tabular-nums">
                          {m.apps.stagedIpLabel} (v{app.stagedIpConfig.configVersion})
                        </span>
                        <span
                          className={`rounded px-1.5 py-0.5 text-[11px] font-semibold ${statusPillClass(
                            app.stagedIpConfig.probeStatus
                          )}`}
                        >
                          {m.apps.probeLabel}: {app.stagedIpConfig.probeStatus}
                        </span>
                      </div>
                      <div className="rounded-md border border-amber-500/30 bg-amber-500/10 px-3 py-2 font-mono text-amber-100 tabular-nums">
                        CIDR: {app.stagedIpConfig.serviceCidrs.join(", ")} · :
                        {app.stagedIpConfig.port}
                        {app.stagedIpConfig.healthPath ? ` (${app.stagedIpConfig.healthPath})` : ""}
                      </div>
                      <div className="flex flex-wrap gap-2">
                        <button
                          type="button"
                          data-testid={`ip-cutover-btn-${app.stagedIpConfig.id}`}
                          onClick={() =>
                            void runAction(
                              () =>
                                apiClient.cutoverAppIpConfig(app.id, app.stagedIpConfig!.id),
                              m.apps.cutoverButton
                            )
                          }
                          className="inline-flex items-center gap-1 rounded-md bg-[#2563eb] px-2.5 py-1 text-xs font-medium text-white hover:bg-[#1d4ed8] transition-colors cursor-pointer"
                        >
                          <ArrowRightLeft className="h-3.5 w-3.5" />
                          {m.apps.cutoverButton}
                        </button>
                        <button
                          type="button"
                          data-testid={`ip-rollback-btn-${app.stagedIpConfig.id}`}
                          onClick={() =>
                            void runAction(
                              () =>
                                apiClient.rollbackAppIpConfig(app.id, app.stagedIpConfig!.id),
                              m.apps.rollbackButton
                            )
                          }
                          className="inline-flex items-center gap-1 rounded-md border border-rose-500/35 bg-rose-500/12 px-2.5 py-1 text-xs font-medium text-rose-300 hover:bg-rose-500/20 transition-colors cursor-pointer"
                        >
                          <RotateCcw className="h-3.5 w-3.5" />
                          {m.apps.rollbackButton}
                        </button>
                      </div>
                    </div>
                  )}
                </div>
              )}
            </div>
          ))
        )}
      </div>

      {secretModal && (
        <div
          role="dialog"
          aria-modal="true"
          data-testid="secret-handoff-modal"
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4"
        >
          <div className="w-full max-w-lg rounded-2xl border border-[#2d4061] bg-[#131b2b] p-6 shadow-2xl space-y-4">
            <div className="flex items-start gap-3">
              <AlertTriangle className="h-5 w-5 shrink-0 text-amber-400 mt-0.5" />
              <div className="space-y-2">
                <h3 className="text-lg font-semibold text-[#eef2f8]">
                  {m.apps.secretModalTitle}
                </h3>
                <p className="rounded-lg border border-amber-500/35 bg-amber-500/12 p-3 text-xs leading-relaxed text-amber-200">
                  {m.apps.secretModalWarning}
                </p>
              </div>
            </div>

            <div className="space-y-3 text-sm">
              <div>
                <div className="text-xs font-medium text-[#9fb0c9]">Client ID</div>
                <div className="mt-0.5 font-mono text-[#eef2f8]">{secretModal.clientId}</div>
              </div>
              <div>
                <div className="text-xs font-medium text-[#9fb0c9]">{m.apps.issuerLabel}</div>
                <div className="mt-0.5 font-mono text-xs text-[#dbe4f3] break-all">
                  {secretModal.issuer}
                </div>
              </div>
              <div>
                <div className="text-xs font-medium text-[#9fb0c9]">
                  {m.apps.clientSecretLabel}
                </div>
                <div className="mt-1.5 flex items-center justify-between gap-2 rounded-lg border border-[#2d4061] bg-[#0b101b] px-3 py-2.5">
                  <code className="break-all font-mono text-sm font-semibold text-[#60a5fa]">
                    {secretModal.clientSecret}
                  </code>
                  <button
                    type="button"
                    onClick={() => void handleCopySecret()}
                    className="obs-btn-secondary py-1 px-2.5 text-xs shrink-0"
                  >
                    {copiedSecret ? (
                      <Check className="h-3.5 w-3.5 text-emerald-400" />
                    ) : (
                      <Copy className="h-3.5 w-3.5 text-[#9fb0c9]" />
                    )}
                    {copiedSecret ? m.common.copied : m.common.copy}
                  </button>
                </div>
              </div>
            </div>

            <div className="flex justify-end border-t border-[#1e2b42] pt-4">
              <button
                type="button"
                data-testid="close-secret-modal-btn"
                onClick={() => setSecretModal(null)}
                className="obs-btn-primary"
              >
                {m.common.close}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
