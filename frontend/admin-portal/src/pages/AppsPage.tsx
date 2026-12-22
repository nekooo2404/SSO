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
          <h2 className="text-xl font-semibold text-slate-900">{m.apps.title}</h2>
          <p className="text-sm text-slate-600">{m.apps.subtitle}</p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => void load()}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
            {m.common.refresh}
          </button>
          <button
            type="button"
            onClick={() => setShowRegister((prev) => !prev)}
            className="inline-flex items-center gap-1.5 rounded-lg bg-[#0f4c81] px-3.5 py-2 text-sm font-medium text-white hover:bg-[#0a3860]"
          >
            <Plus className="h-4 w-4" />
            {m.apps.registerButton}
          </button>
        </div>
      </div>

      {error && (
        <div className="rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800">
          {error}
        </div>
      )}
      {feedback && (
        <div className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
          {feedback}
        </div>
      )}

      {showRegister && (
        <form
          onSubmit={(e) => void handleRegister(e)}
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
        >
          <h3 className="text-base font-semibold text-slate-900">{m.apps.registerTitle}</h3>
          <div className="grid gap-4 md:grid-cols-3">
            {currentUser?.global && (
              <label className="block text-sm">
                <span className="font-medium text-slate-700">{m.common.tenant}</span>
                <select
                  required
                  value={tenantId}
                  onChange={(e) => setTenantId(e.target.value)}
                  className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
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
              <span className="font-medium text-slate-700">{m.apps.appCode}</span>
              <input
                required
                value={appCode}
                onChange={(e) => setAppCode(e.target.value)}
                placeholder="crm"
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.environment}</span>
              <select
                value={environment}
                onChange={(e) => setEnvironment(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              >
                <option value="dev">dev</option>
                <option value="uat">uat</option>
                <option value="prod">prod</option>
              </select>
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.displayName}</span>
              <input
                required
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.ownerEmail}</span>
              <input
                required
                type="email"
                value={ownerEmail}
                onChange={(e) => setOwnerEmail(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.fqdn}</span>
              <input
                required
                value={fqdn}
                onChange={(e) => setFqdn(e.target.value)}
                placeholder="crm.acme.vn"
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.clientId}</span>
              <input
                value={clientId}
                onChange={(e) => setClientId(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.serviceCidrs}</span>
              <input
                required
                value={serviceCidrs}
                onChange={(e) => setServiceCidrs(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.egressCidrs}</span>
              <input
                value={egressCidrs}
                onChange={(e) => setEgressCidrs(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.port}</span>
              <input
                required
                type="number"
                value={port}
                onChange={(e) => setPort(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.healthPath}</span>
              <input
                value={healthPath}
                onChange={(e) => setHealthPath(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.logoutUri}</span>
              <input
                value={logoutUri}
                onChange={(e) => setLogoutUri(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-slate-700">{m.apps.redirectUris}</span>
              <textarea
                required
                rows={2}
                value={redirectUris}
                onChange={(e) => setRedirectUris(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-xs"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.backchannelLogoutUri}</span>
              <input
                value={backchannelLogoutUri}
                onChange={(e) => setBackchannelLogoutUri(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
          </div>
          <div className="flex flex-wrap gap-6 text-sm">
            <label className="inline-flex items-center gap-2 font-medium text-slate-700">
              <input
                type="checkbox"
                checked={probeExemptNa}
                onChange={(e) => setProbeExemptNa(e.target.checked)}
              />
              {m.apps.probeExemptNa}
            </label>
            <label className="inline-flex items-center gap-2 font-medium text-slate-700">
              <input
                type="checkbox"
                checked={sharedVipApproved}
                onChange={(e) => setSharedVipApproved(e.target.checked)}
              />
              {m.apps.sharedVipApproved}
            </label>
          </div>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setShowRegister(false)}
              className="rounded-lg border border-slate-300 px-3.5 py-2 text-sm font-medium text-slate-700"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              className="rounded-lg bg-[#0f4c81] px-4 py-2 text-sm font-medium text-white hover:bg-[#0a3860]"
            >
              {m.common.submit}
            </button>
          </div>
        </form>
      )}

      {ipChangeApp && (
        <form
          onSubmit={(e) => void handleSubmitIpChange(e)}
          className="rounded-xl border border-[#0f4c81]/30 bg-white p-5 shadow-xs space-y-4"
        >
          <h3 className="text-base font-semibold text-slate-900">
            {m.apps.ipChangeTitle} — {ipChangeApp.displayName} (v{ipChangeApp.version})
          </h3>
          <div className="grid gap-4 md:grid-cols-2">
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.serviceCidrs}</span>
              <input
                required
                value={ipServiceCidrs}
                onChange={(e) => setIpServiceCidrs(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.egressCidrs}</span>
              <input
                value={ipEgressCidrs}
                onChange={(e) => setIpEgressCidrs(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.port}</span>
              <input
                required
                type="number"
                value={ipPort}
                onChange={(e) => setIpPort(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.apps.healthPath}</span>
              <input
                value={ipHealthPath}
                onChange={(e) => setIpHealthPath(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm"
              />
            </label>
          </div>
          <label className="inline-flex items-center gap-2 text-sm font-medium text-slate-700">
            <input
              type="checkbox"
              checked={ipSharedVip}
              onChange={(e) => setIpSharedVip(e.target.checked)}
            />
            {m.apps.sharedVipApproved}
          </label>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setIpChangeApp(null)}
              className="rounded-lg border border-slate-300 px-3.5 py-2 text-sm font-medium text-slate-700"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              className="rounded-lg bg-[#0f4c81] px-4 py-2 text-sm font-medium text-white hover:bg-[#0a3860]"
            >
              {m.common.submit}
            </button>
          </div>
        </form>
      )}

      <div className="space-y-4">
        {apps.length === 0 ? (
          <div className="rounded-xl border border-slate-200 bg-white p-8 text-center text-sm text-slate-500">
            {loading ? m.common.loading : m.common.noData}
          </div>
        ) : (
          apps.map((app) => (
            <div
              key={app.id}
              data-testid={`app-card-${app.appCode}`}
              className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
            >
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                  <div className="flex flex-wrap items-center gap-2">
                    <h3 className="text-base font-semibold text-slate-900">{app.displayName}</h3>
                    <span className="rounded-full bg-[#e6eff8] px-2.5 py-0.5 font-mono text-xs font-semibold text-[#0f4c81]">
                      {app.appCode} · {app.environment}
                    </span>
                    <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-semibold text-slate-800">
                      {app.status}
                    </span>
                    {app.probeExemptNa && (
                      <span className="rounded-full bg-amber-50 px-2 py-0.5 text-xs font-medium text-amber-700">
                        PROBE N/A
                      </span>
                    )}
                  </div>
                  <p className="mt-1 text-xs text-slate-500">
                    Client: <span className="font-mono text-slate-700">{app.clientId}</span> · FQDN:{" "}
                    <span className="font-mono text-slate-700">{app.fqdn}</span> · v{app.version}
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
                      className="rounded-md bg-[#0f4c81] px-2.5 py-1.5 text-xs font-medium text-white hover:bg-[#0a3860]"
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
                      className="rounded-md bg-[#0f4c81] px-2.5 py-1.5 text-xs font-medium text-white hover:bg-[#0a3860]"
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
                      className="rounded-md bg-emerald-700 px-2.5 py-1.5 text-xs font-medium text-white hover:bg-emerald-800"
                    >
                      {m.apps.activate}
                    </button>
                  )}
                  <button
                    type="button"
                    data-testid={`secret-handoff-btn-${app.id}`}
                    disabled={app.secretHandedOff}
                    onClick={() => void handleSecretHandoff(app)}
                    className="inline-flex items-center gap-1 rounded-md border border-amber-300 bg-amber-50 px-2.5 py-1.5 text-xs font-medium text-amber-900 hover:bg-amber-100 disabled:cursor-not-allowed disabled:opacity-50"
                  >
                    <KeyRound className="h-3.5 w-3.5" />
                    {app.secretHandedOff ? m.apps.secretAlreadyHandedOff : m.apps.secretHandoff}
                  </button>
                  <button
                    type="button"
                    onClick={() => openIpChange(app)}
                    className="inline-flex items-center gap-1 rounded-md border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                  >
                    <Network className="h-3.5 w-3.5" />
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
                      className="rounded-md border border-rose-200 bg-rose-50 px-2.5 py-1.5 text-xs font-medium text-rose-700 hover:bg-rose-100"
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
                      className="rounded-md bg-rose-700 px-2.5 py-1.5 text-xs font-medium text-white hover:bg-rose-800"
                    >
                      {m.apps.finalizeOffboardButton}
                    </button>
                  )}
                </div>
              </div>

              <div className="grid gap-3 md:grid-cols-2">
                {app.activeIpConfig && (
                  <div className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs">
                    <div className="flex items-center justify-between font-semibold text-slate-800">
                      <span>
                        {m.apps.activeIpLabel} (v{app.activeIpConfig.configVersion})
                      </span>
                      <span className="rounded bg-emerald-100 px-1.5 py-0.5 text-emerald-800">
                        {m.apps.probeLabel}: {app.activeIpConfig.probeStatus}
                      </span>
                    </div>
                    <div className="mt-1.5 font-mono text-slate-700">
                      CIDR: {app.activeIpConfig.serviceCidrs.join(", ")} · :{app.activeIpConfig.port}
                      {app.activeIpConfig.healthPath ? ` (${app.activeIpConfig.healthPath})` : ""}
                    </div>
                  </div>
                )}

                {app.stagedIpConfig && (
                  <div
                    data-testid={`staged-ip-box-${app.stagedIpConfig.id}`}
                    className="rounded-lg border border-amber-300 bg-amber-50/70 p-3 text-xs space-y-2"
                  >
                    <div className="flex items-center justify-between font-semibold text-amber-950">
                      <span>
                        {m.apps.stagedIpLabel} (v{app.stagedIpConfig.configVersion})
                      </span>
                      <span className="rounded bg-white px-1.5 py-0.5 text-amber-900">
                        {m.apps.probeLabel}: {app.stagedIpConfig.probeStatus}
                      </span>
                    </div>
                    <div className="font-mono text-amber-950">
                      CIDR: {app.stagedIpConfig.serviceCidrs.join(", ")} · :{app.stagedIpConfig.port}
                      {app.stagedIpConfig.healthPath ? ` (${app.stagedIpConfig.healthPath})` : ""}
                    </div>
                    <div className="flex flex-wrap gap-2 pt-1">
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
                        className="inline-flex items-center gap-1 rounded-md bg-[#0f4c81] px-2.5 py-1 text-xs font-medium text-white hover:bg-[#0a3860]"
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
                        className="inline-flex items-center gap-1 rounded-md border border-rose-300 bg-white px-2.5 py-1 text-xs font-medium text-rose-700 hover:bg-rose-50"
                      >
                        <RotateCcw className="h-3.5 w-3.5" />
                        {m.apps.rollbackButton}
                      </button>
                    </div>
                  </div>
                )}
              </div>
            </div>
          ))
        )}
      </div>

      {secretModal && (
        <div
          role="dialog"
          aria-modal="true"
          data-testid="secret-handoff-modal"
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4"
        >
          <div className="w-full max-w-lg rounded-xl bg-white p-6 shadow-xl space-y-4">
            <div className="flex items-start gap-3">
              <AlertTriangle className="h-6 w-6 shrink-0 text-amber-600" />
              <div>
                <h3 className="text-lg font-semibold text-slate-900">{m.apps.secretModalTitle}</h3>
                <p className="mt-1 text-xs text-amber-900 bg-amber-50 border border-amber-200 rounded-lg p-2.5">
                  {m.apps.secretModalWarning}
                </p>
              </div>
            </div>

            <div className="space-y-3 text-sm">
              <div>
                <div className="text-xs font-medium text-slate-500">Client ID</div>
                <div className="mt-0.5 font-mono text-slate-900">{secretModal.clientId}</div>
              </div>
              <div>
                <div className="text-xs font-medium text-slate-500">{m.apps.issuerLabel}</div>
                <div className="mt-0.5 font-mono text-xs text-slate-800">{secretModal.issuer}</div>
              </div>
              <div>
                <div className="text-xs font-medium text-slate-500">{m.apps.clientSecretLabel}</div>
                <div className="mt-1 flex items-center justify-between gap-2 rounded-lg border border-slate-300 bg-slate-50 px-3 py-2">
                  <code className="break-all font-mono text-sm font-semibold text-[#0f4c81]">
                    {secretModal.clientSecret}
                  </code>
                  <button
                    type="button"
                    onClick={() => void handleCopySecret()}
                    className="inline-flex shrink-0 items-center gap-1 rounded-md border border-slate-300 bg-white px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-100"
                  >
                    {copiedSecret ? <Check className="h-3.5 w-3.5 text-emerald-600" /> : <Copy className="h-3.5 w-3.5" />}
                    {copiedSecret ? m.common.copied : m.common.copy}
                  </button>
                </div>
              </div>
            </div>

            <div className="flex justify-end pt-2">
              <button
                type="button"
                data-testid="close-secret-modal-btn"
                onClick={() => setSecretModal(null)}
                className="rounded-lg bg-[#0f4c81] px-4 py-2 text-sm font-medium text-white hover:bg-[#0a3860]"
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
