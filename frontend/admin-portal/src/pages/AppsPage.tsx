import { type FormEvent, useCallback, useEffect, useId, useRef, useState } from "react";
import { apiClient } from "../api/client";
import type {
  AdminMeResponse,
  AppResponse,
  SecretHandoffResult,
  TenantResponse
} from "../api/types";
import { ConfirmDialog } from "../components/ConfirmDialog";
import {
  AlertMarkIcon,
  CheckMarkIcon,
  CopyMarkIcon,
  KeyMarkIcon,
  PlusMarkIcon,
  RefreshArrowsIcon
} from "../components/Icons";
import { ModalDialog } from "../components/ModalDialog";
import { ActionMenu } from "../components/ui/ActionMenu";
import { SelectMenu } from "../components/ui/SelectMenu";
import { StatusBadge } from "../components/ui/StatusBadge";
import { statusDotClass, statusLabel, statusPillClass } from "../components/statusStyles";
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

function describeProbeErrorHint(rawError: string | null | undefined, locale: Locale): string | null {
  if (!rawError) return null;
  const lower = rawError.toLowerCase();
  if (lower.includes("internal_error") || lower.includes("handshake") || lower.includes("ssl") || lower.includes("certificate")) {
    return locale === "vi"
      ? "Máy chủ đích chưa cấu hình chứng chỉ SSL/HTTPS (Reverse Proxy) cho tên miền này trên cổng 443."
      : "The target server does not have a valid SSL/HTTPS certificate (Reverse Proxy) configured for this domain on port 443.";
  }
  if (lower.includes("outside approved service cidrs")) {
    return locale === "vi"
      ? "IP thực tế mà tên miền đang trỏ tới không nằm trong dải IP/CIDR đã khai báo."
      : "The DNS-resolved IP of this domain is outside the declared service CIDRs.";
  }
  if (lower.includes("dns resolution")) {
    return locale === "vi"
      ? "Chưa phân giải được DNS của tên miền ứng dụng."
      : "Unable to resolve DNS for the application domain.";
  }
  if (lower.includes("timed out") || lower.includes("refused")) {
    return locale === "vi"
      ? "Không thể kết nối tới cổng dịch vụ (kiểm tra firewall hoặc ứng dụng đã chạy chưa)."
      : "Cannot connect to the service port (check firewall or ensure the app is running).";
  }
  if (lower.includes("http 404") || lower.includes("http 5")) {
    return locale === "vi"
      ? "Đường dẫn kiểm tra sức khỏe (health path) không trả về HTTP 200."
      : "The health check endpoint did not return HTTP 200.";
  }
  if (lower.includes("redirect")) {
    return locale === "vi"
      ? "Đường dẫn health check đang chuyển hướng (HTTP 3xx); hãy trỏ thẳng tới endpoint trả về 200 OK."
      : "The health endpoint returned an HTTP 3xx redirect; point directly to a 200 OK endpoint.";
  }
  return null;
}

export function AppsPage({ locale, currentUser }: AppsPageProps) {
  const m = messages[locale];
  const canProvisionApps =
    currentUser?.role === "GLOBAL_ADMIN" || currentUser?.role === "TENANT_ADMIN";
  const canExemptNetworkProbe =
    currentUser?.role === "GLOBAL_ADMIN" || currentUser?.role === "SECURITY_APPROVER";
  const canRetryNetworkProbe =
    canProvisionApps || currentUser?.role === "SECURITY_APPROVER";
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
  const [redirectUris, setRedirectUris] = useState("https://app.qtsgroup.vn/callback");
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
      setFeedback(`${m.apps.registerTitle}: ${res.app.displayName}`);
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
      setError(err instanceof Error ? err.message : "Secret retrieval failed");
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
      await apiClient.requestAppIpChange(ipChangeApp.id, {
        serviceCidrs: splitList(ipServiceCidrs),
        egressCidrs: splitList(ipEgressCidrs),
        port: Number(ipPort),
        healthPath: ipHealthPath.trim() || undefined,
        sharedVipApproved: ipSharedVip,
        expectedVersion: ipChangeApp.version
      });
      setFeedback(`${m.apps.ipChangeTitle}: ${ipChangeApp.displayName}`);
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
    <div className="wm-enter space-y-5 sm:space-y-6">
      <div className="flex flex-col gap-3 border-b border-[var(--border-subtle)] pb-4 sm:flex-row sm:flex-wrap sm:items-end sm:justify-between sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {m.apps.title}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">{m.apps.subtitle}</p>
        </div>
        <div className="flex flex-col gap-2 sm:flex-row sm:flex-wrap sm:items-center">
          {currentUser?.global && tenants.length > 0 && (
            <div className="w-full sm:w-auto">
              <SelectMenu
                id={tenantFilterId}
                ariaLabel={m.common.filterByTenant}
                value={selectedTenantFilter}
                onChange={(val) => setSelectedTenantFilter(val)}
                options={[
                  { value: "", label: m.common.allTenants },
                  ...tenants.map((t) => ({
                    value: t.id,
                    label: `${t.displayName} (${t.slug})`
                  }))
                ]}
                className="h-9 sm:!w-auto min-w-[10.5rem] text-xs"
              />
            </div>
          )}
          <div className="grid grid-cols-2 gap-2 sm:flex sm:items-center">
            <button
              type="button"
              onClick={() => void load(selectedTenantFilter)}
              className="wm-btn-secondary w-full sm:w-auto text-xs sm:text-sm"
            >
              <RefreshArrowsIcon
                className={`h-4 w-4 text-[var(--text-secondary)] ${loading ? "animate-spin" : ""}`}
              />
              {m.common.refresh}
            </button>
            {canProvisionApps && (
              <button
                type="button"
                aria-haspopup="dialog"
                data-testid="open-register-app-btn"
                onClick={() => {
                  setError(null);
                  setFeedback(null);
                  setShowRegister(true);
                }}
                className="wm-btn-primary w-full sm:w-auto text-xs sm:text-sm"
              >
                <PlusMarkIcon className="h-4 w-4" />
                {m.apps.registerButton}
              </button>
            )}
          </div>
        </div>
      </div>

      {error && !showRegister && !ipChangeApp && (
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
            <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
              {error}
            </div>
          )}
          <div className="grid gap-4 md:grid-cols-2">
            {currentUser?.global && (
              <div className="text-sm md:col-span-2">
                <span className="block font-medium text-[var(--text-primary)]">{m.common.tenant}</span>
                <SelectMenu
                  ariaLabel={m.common.tenant}
                  value={tenantId}
                  onChange={(val) => setTenantId(val)}
                  placeholder="--"
                  options={[
                    { value: "", label: "--" },
                    ...tenants.map((t) => ({
                      value: t.id,
                      label: `${t.displayName} (${t.slug})`
                    }))
                  ]}
                  className="mt-1.5"
                />
              </div>
            )}
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">{m.apps.displayName}</span>
              <input
                required
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="Phần mềm Quản lý QSystem"
                className="wm-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">{m.apps.ownerEmail}</span>
              <input
                required
                type="email"
                autoComplete="email"
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={ownerEmail}
                onChange={(e) => setOwnerEmail(e.target.value)}
                placeholder="it@qtsgroup.vn"
                className="wm-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">{m.apps.appCode}</span>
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
            <div className="text-sm">
              <span className="block font-medium text-[var(--text-primary)]">{m.apps.environment}</span>
              <SelectMenu
                ariaLabel={m.apps.environment}
                value={environment}
                onChange={(val) => setEnvironment(val)}
                options={[
                  { value: "prod", label: locale === "vi" ? "Vận hành" : "Production" },
                  { value: "uat", label: locale === "vi" ? "Kiểm thử" : "UAT" },
                  { value: "dev", label: locale === "vi" ? "Phát triển" : "Development" }
                ]}
                className="mt-1.5"
              />
            </div>
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-[var(--text-primary)]">{m.apps.fqdn}</span>
              <input
                required
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={fqdn}
                onChange={(e) => setFqdn(e.target.value)}
                placeholder="app.qtsgroup.vn"
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-[var(--text-primary)]">{m.apps.redirectUris}</span>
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
          </div>

          <details className="qts-details">
            <summary>{m.apps.advancedNetworkSection}</summary>
            <div className="grid gap-4 md:grid-cols-3">
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">{m.apps.serviceCidrs}</span>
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
                <span className="font-medium text-[var(--text-primary)]">{m.apps.port}</span>
                <input
                  required
                  type="number"
                  value={port}
                  onChange={(e) => setPort(e.target.value)}
                  className="wm-input mt-1.5 tabular-nums"
                />
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">{m.apps.healthPath}</span>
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
                <span className="font-medium text-[var(--text-primary)]">{m.apps.clientId}</span>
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
                <span className="font-medium text-[var(--text-primary)]">{m.apps.egressCidrs}</span>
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
                <span className="font-medium text-[var(--text-primary)]">{m.apps.logoutUri}</span>
                <input
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={logoutUri}
                  onChange={(e) => setLogoutUri(e.target.value)}
                  className="wm-input mt-1.5 font-mono"
                />
              </label>
              <label className="block text-sm md:col-span-3">
                <span className="font-medium text-[var(--text-primary)]">
                  {m.apps.backchannelLogoutUri}
                </span>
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
            <div className="mt-4 flex flex-wrap gap-6 text-sm">
              <label className="inline-flex items-center gap-2 font-medium text-[var(--text-primary)] cursor-pointer">
                <input
                  type="checkbox"
                  checked={probeExemptNa}
                  onChange={(e) => setProbeExemptNa(e.target.checked)}
                  className="h-4 w-4 rounded"
                />
                {m.apps.probeExemptNa}
              </label>
              <label className="inline-flex items-center gap-2 font-medium text-[var(--text-primary)] cursor-pointer">
                <input
                  type="checkbox"
                  checked={sharedVipApproved}
                  onChange={(e) => setSharedVipApproved(e.target.checked)}
                  className="h-4 w-4 rounded"
                />
                {m.apps.sharedVipApproved}
              </label>
            </div>
          </details>

          <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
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
        title={ipChangeApp ? `${m.apps.ipChangeTitle} — ${ipChangeApp.displayName}` : m.apps.ipChangeTitle}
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
              <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
                {error}
              </div>
            )}
            <div className="grid gap-4 md:grid-cols-2">
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">{m.apps.serviceCidrs}</span>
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
                <span className="font-medium text-[var(--text-primary)]">{m.apps.egressCidrs}</span>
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
                <span className="font-medium text-[var(--text-primary)]">{m.apps.port}</span>
                <input
                  required
                  type="number"
                  value={ipPort}
                  onChange={(e) => setIpPort(e.target.value)}
                  className="wm-input mt-1.5 tabular-nums"
                />
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">{m.apps.healthPath}</span>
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
            <label className="inline-flex items-center gap-2 text-sm font-medium text-[var(--text-primary)] cursor-pointer">
              <input
                type="checkbox"
                checked={ipSharedVip}
                onChange={(e) => setIpSharedVip(e.target.checked)}
                className="h-4 w-4 rounded"
              />
              {m.apps.sharedVipApproved}
            </label>
            <div className="wm-alert-info px-3 py-2 text-xs">
              {locale === "vi"
                ? "Thay đổi IP/CIDR sẽ được gửi sang hàng đợi Phê duyệt 2 lớp (chưa áp dụng ngay cho tới khi được phê duyệt và chuyển đổi)."
                : "IP/CIDR changes are submitted for 4-eyes approval and do not take effect until approved and cut over."}
            </div>
            {ipChangeApp.activeIpConfig && (
              <div className="rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3 text-xs space-y-1">
                <div className="font-medium text-[var(--text-secondary)]">
                  {locale === "vi" ? "So sánh CIDR hiện tại → dự kiến:" : "Current → Proposed CIDR diff:"}
                </div>
                <div className="font-mono text-[var(--text-muted)]">
                  − {ipChangeApp.activeIpConfig.serviceCidrs.join(", ")} :{ipChangeApp.activeIpConfig.port}
                </div>
                <div className="font-mono font-semibold text-[var(--text-primary)]">
                  + {splitList(ipServiceCidrs).join(", ") || "—"} :{ipPort || "443"}
                </div>
              </div>
            )}
            <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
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
                {locale === "vi" ? "Gửi yêu cầu đổi IP" : m.common.submit}
              </button>
            </div>
          </form>
        )}
      </ModalDialog>

      <div className="ws-ledger">
        {apps.length === 0 ? (
          <div className="p-10 text-center text-sm text-[var(--text-secondary)]">
            {loading ? m.common.loading : m.common.noData}
          </div>
        ) : (
          apps.map((app) => {
            const canManageSecretAndIp =
              app.status === "REGISTERED" || app.status === "PILOT" || app.status === "ACTIVE";
            const unitName =
              tenants.find((t) => t.id === app.tenantId)?.displayName ??
              tenants.find((t) => t.id === app.tenantId)?.slug ??
              app.tenantId;
            const looksLikeIp = /^\d{1,3}(\.\d{1,3}){3}(:\d+)?$/.test(app.fqdn.trim());
            const addressLabel = looksLikeIp
              ? locale === "vi"
                ? "Địa chỉ máy chủ (IP)"
                : "Host IP"
              : m.apps.fqdn;
            return (
              <article
                key={app.id}
                data-testid={`app-card-${app.appCode}`}
                className="ws-ledger-item p-4 sm:p-6 space-y-4"
              >
                <div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-start sm:justify-between sm:gap-4">
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
                        {app.displayName}
                      </h2>
                      <StatusBadge tone="neutral" label={unitName} />
                      <StatusBadge tone="blue" label={app.environment.toUpperCase()} />
                      <span
                        title={app.status}
                        className={`wm-pill shrink-0 ${statusPillClass(app.status)}`}
                      >
                        <span className={`wm-dot ${statusDotClass(app.status)}`} aria-hidden="true" />
                        {statusLabel(app.status, locale)}
                      </span>
                      {canManageSecretAndIp && app.secretHandedOff && (
                        <StatusBadge
                          tone="green"
                          label={locale === "vi" ? "Đã bàn giao khóa bí mật" : "Secret handed off"}
                        />
                      )}
                    </div>
                    <div className="mt-2 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-[var(--text-secondary)] tabular-nums">
                      <span className="break-all">
                        {addressLabel}:{" "}
                        <span className="font-mono text-[var(--text-primary)]">{app.fqdn}</span>
                      </span>
                      <span className="break-all">
                        Client ID:{" "}
                        <span className="font-mono text-[var(--text-primary)]">{app.clientId}</span>
                      </span>
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center gap-2">
                    {canProvisionApps && app.status === "PENDING_NETWORK" && (() => {
                      const probeReady =
                        !app.stagedIpConfig ||
                        app.stagedIpConfig.probeStatus === "PASSED" ||
                        app.stagedIpConfig.probeStatus === "EXEMPT_NA";
                      return (
                        <button
                          type="button"
                          data-testid={`finalize-registration-btn-${app.id}`}
                          disabled={!probeReady}
                          title={
                            probeReady
                              ? undefined
                              : locale === "vi"
                                ? "Cần kiểm tra kết nối mạng thành công hoặc bỏ qua kiểm tra (N/A) trước khi hoàn tất."
                                : "Network probe must pass or be marked exempt (N/A) before finalizing."
                          }
                          onClick={() =>
                            void runAction(
                              () => apiClient.finalizeAppRegistration(app.id),
                              m.apps.finalizeRegistration
                            )
                          }
                          className="wm-btn-primary py-1.5 px-3 text-xs disabled:opacity-50 disabled:cursor-not-allowed"
                        >
                          {m.apps.finalizeRegistration}
                        </button>
                      );
                    })()}
                    {canProvisionApps && app.status === "REGISTERED" && (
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
                    {canProvisionApps && app.status === "PILOT" && (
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
                    {canProvisionApps && canManageSecretAndIp && !app.secretHandedOff && (
                      <button
                        type="button"
                        data-testid={`secret-handoff-btn-${app.id}`}
                        onClick={() => void handleSecretHandoff(app)}
                        className="wm-btn-primary py-1.5 px-3 text-xs"
                      >
                        <KeyMarkIcon className="h-3.5 w-3.5" />
                        {m.apps.secretHandoff}
                      </button>
                    )}
                    {canManageSecretAndIp && (
                      <button
                        type="button"
                        onClick={() => openIpChange(app)}
                        className="wm-btn-secondary py-1.5 px-3 text-xs"
                      >
                        {m.apps.ipChangeButton}
                      </button>
                    )}
                    {canProvisionApps && app.status === "DETACHED" && (
                      <button
                        type="button"
                        onClick={() =>
                          setConfirmState({
                            title: m.apps.confirmFinalizeOffboardTitle,
                            description: m.apps.confirmFinalizeOffboardBody(app.displayName),
                            confirmLabel: m.apps.finalizeOffboardButton,
                            destructive: true,
                            onConfirm: () =>
                              runAction(
                                () => apiClient.finalizeAppOffboard(app.id),
                                m.apps.finalizeOffboardButton
                              )
                          })
                        }
                        className="wm-btn-danger-solid py-1.5 px-3 text-xs"
                      >
                        {m.apps.finalizeOffboardButton}
                      </button>
                    )}
                    {app.status === "DRAFT" && currentUser?.role === "GLOBAL_ADMIN" && (
                      <button
                        type="button"
                        data-testid={`delete-draft-app-btn-${app.id}`}
                        onClick={() =>
                          setConfirmState({
                            title: locale === "vi" ? "Xóa ứng dụng nháp" : "Delete draft application",
                            description:
                              locale === "vi"
                                ? `Xóa vĩnh viễn ứng dụng nháp "${app.displayName}" (${app.clientId})? Mọi yêu cầu phê duyệt đăng ký đang chờ của ứng dụng này cũng sẽ được thu hồi.`
                                : `Permanently delete draft application "${app.displayName}" (${app.clientId})? Any pending registration approval will also be withdrawn.`,
                            confirmLabel: locale === "vi" ? "Xóa bản nháp" : "Delete draft",
                            destructive: true,
                            onConfirm: () =>
                              runAction(
                                () => apiClient.deleteDraftApp(app.id),
                                locale === "vi"
                                  ? `Đã xóa ứng dụng nháp "${app.displayName}".`
                                  : `Deleted draft application "${app.displayName}".`
                              )
                          })
                        }
                        className="wm-btn-danger-solid py-1.5 px-3 text-xs"
                      >
                        {locale === "vi" ? "Xóa bản nháp" : "Delete draft"}
                      </button>
                    )}
                    {canProvisionApps && canManageSecretAndIp && (
                      <ActionMenu
                        ariaLabel={
                          locale === "vi"
                            ? `Thao tác nâng cao cho ${app.displayName}`
                            : `More actions for ${app.displayName}`
                        }
                        items={[
                          {
                            id: "offboard",
                            label: m.apps.offboardButton,
                            danger: true,
                            onSelect: () =>
                              setConfirmState({
                                title: m.apps.confirmOffboardTitle,
                                description: m.apps.confirmOffboardBody(app.displayName),
                                confirmLabel: m.apps.offboardButton,
                                destructive: true,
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
                        ]}
                      />
                    )}
                  </div>
                </div>

                {(app.activeIpConfig || app.stagedIpConfig) && (
                  <div className="space-y-3 border-t border-[var(--border-subtle)] pt-3.5">
                    {app.stagedIpConfig && (() => {
                      const staged = app.stagedIpConfig;
                      const isInitialNetworkCheck = app.status === "PENDING_NETWORK";
                      const isDraftNetworkPreview = app.status === "DRAFT";
                      const isIpCutoverAllowed = canManageSecretAndIp;
                      const stagedProbeReady =
                        staged.probeStatus === "PASSED" || staged.probeStatus === "EXEMPT_NA";
                      const stagedProbeFailed = staged.probeStatus === "FAILED";
                      const errorHint = stagedProbeFailed
                        ? describeProbeErrorHint(staged.probeLastError, locale)
                        : null;
                      const sectionHeading = isInitialNetworkCheck
                        ? locale === "vi"
                          ? "Kiểm tra kết nối mạng ban đầu"
                          : "Initial network check"
                        : isDraftNetworkPreview
                          ? locale === "vi"
                            ? "Cấu hình mạng đã khai báo"
                            : "Declared network config"
                          : m.apps.stagedIpLabel;

                      return (
                        <div
                          data-testid={`staged-ip-box-${staged.id}`}
                          className="space-y-2 text-xs"
                        >
                          <div
                            className={`flex items-center justify-between gap-2 font-medium ${
                              stagedProbeFailed
                                ? "text-[var(--sem-red-text)]"
                                : "text-[var(--sem-amber-text)]"
                            }`}
                          >
                            <span className="tabular-nums">{sectionHeading}</span>
                            <span className={`wm-pill ${statusPillClass(staged.probeStatus)}`}>
                              <span
                                className={`wm-dot ${statusDotClass(staged.probeStatus)}`}
                                aria-hidden="true"
                              />
                              {statusLabel(staged.probeStatus, locale)}
                            </span>
                          </div>
                          <div
                            className={`${
                              stagedProbeFailed ? "wm-alert-danger" : "wm-alert-warning"
                            } px-3 py-2 space-y-1`}
                          >
                            <div className="font-mono tabular-nums">
                              {staged.serviceCidrs.join(", ")} :{staged.port}
                              {staged.healthPath ? ` (${staged.healthPath})` : ""}
                            </div>
                            {stagedProbeFailed && (
                              <div
                                data-testid={`staged-ip-error-${staged.id}`}
                                className="space-y-0.5 text-[11px] leading-relaxed"
                              >
                                {errorHint && <div className="font-medium">{errorHint}</div>}
                                {staged.probeLastError && (
                                  <div className="font-mono opacity-85 break-all">
                                    {locale === "vi" ? "Chi tiết kỹ thuật: " : "Details: "}
                                    {staged.probeLastError}
                                  </div>
                                )}
                              </div>
                            )}
                          </div>
                          {(isIpCutoverAllowed ||
                            (isInitialNetworkCheck &&
                              ((stagedProbeFailed && canRetryNetworkProbe) ||
                                (!stagedProbeReady && canExemptNetworkProbe)))) && (
                            <div className="flex flex-wrap gap-2">
                              {isIpCutoverAllowed && (
                                <>
                                  <button
                                    type="button"
                                    data-testid={`ip-cutover-btn-${staged.id}`}
                                    disabled={!stagedProbeReady}
                                    title={
                                      stagedProbeReady
                                        ? undefined
                                        : locale === "vi"
                                          ? "Cần kiểm tra kết nối IP mới thành công trước khi áp dụng."
                                          : "New IP probe must pass before cutover."
                                    }
                                    onClick={() => {
                                      const stagedId = staged.id;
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
                                    className="wm-btn-primary py-1 px-2.5 text-xs disabled:opacity-50 disabled:cursor-not-allowed"
                                  >
                                    {m.apps.cutoverButton}
                                  </button>
                                  <button
                                    type="button"
                                    data-testid={`ip-rollback-btn-${staged.id}`}
                                    onClick={() => {
                                      const stagedId = staged.id;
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
                                    className="wm-btn-secondary py-1 px-2.5 text-xs"
                                  >
                                    {m.apps.rollbackButton}
                                  </button>
                                </>
                              )}
                              {(isInitialNetworkCheck || isIpCutoverAllowed) &&
                                stagedProbeFailed &&
                                canRetryNetworkProbe && (
                                  <button
                                    type="button"
                                    data-testid={`ip-retry-probe-btn-${staged.id}`}
                                    onClick={() =>
                                      void runAction(
                                        () => apiClient.retryAppIpProbe(app.id, staged.id, false),
                                        locale === "vi"
                                          ? "Đã gửi yêu cầu kiểm tra lại kết nối mạng (hệ thống sẽ thử lại trong vài giây)."
                                          : "Network probe requeued (will retry within a few seconds)."
                                      )
                                    }
                                    className="wm-btn-primary py-1 px-2.5 text-xs"
                                  >
                                    {locale === "vi" ? "Kiểm tra lại kết nối" : "Retry network check"}
                                  </button>
                                )}
                              {(isInitialNetworkCheck || isIpCutoverAllowed) &&
                                !stagedProbeReady &&
                                canExemptNetworkProbe && (
                                  <button
                                    type="button"
                                    data-testid={`ip-exempt-probe-btn-${staged.id}`}
                                    onClick={() => {
                                      const stagedId = staged.id;
                                      setConfirmState({
                                        title:
                                          locale === "vi"
                                            ? "Bỏ qua kiểm tra kết nối mạng (N/A)"
                                            : "Skip network probe (N/A)",
                                        description:
                                          locale === "vi"
                                            ? `Đánh dấu cấu hình mạng của "${app.displayName}" là miễn kiểm tra tự động (N/A) để cho phép hoàn tất kết nối ngay cả khi HTTPS/healthz chưa mở công khai?`
                                            : `Mark "${app.displayName}" as exempt from automated network probing (N/A) so registration can be finalized before HTTPS/healthz is reachable?`,
                                        confirmLabel:
                                          locale === "vi" ? "Xác nhận bỏ qua (N/A)" : "Confirm skip (N/A)",
                                        destructive: false,
                                        onConfirm: () =>
                                          runAction(
                                            () => apiClient.retryAppIpProbe(app.id, stagedId, true),
                                            locale === "vi"
                                              ? `Đã đánh dấu miễn kiểm tra mạng (N/A) cho "${app.displayName}". Giờ bạn có thể bấm "Hoàn tất kết nối".`
                                              : `Marked "${app.displayName}" as probe-exempt (N/A). You can now finalize registration.`
                                          )
                                      });
                                    }}
                                    className="wm-btn-secondary py-1 px-2.5 text-xs"
                                  >
                                    {locale === "vi"
                                      ? "Bỏ qua kiểm tra mạng (N/A)"
                                      : "Skip network check (N/A)"}
                                  </button>
                                )}
                            </div>
                          )}
                        </div>
                      );
                    })()}

                    {app.activeIpConfig && (
                      <details className="qts-details">
                        <summary>
                          <span>
                            {locale === "vi" ? "Thông tin kết nối & mạng" : "Network & connection details"}
                          </span>
                        </summary>
                        <div className="space-y-1.5 text-xs">
                          <div className="flex items-center justify-between gap-2 font-medium text-[var(--text-primary)]">
                            <span className="tabular-nums">{m.apps.activeIpLabel}</span>
                            <span className={`wm-pill ${statusPillClass(app.activeIpConfig.probeStatus)}`}>
                              <span
                                className={`wm-dot ${statusDotClass(app.activeIpConfig.probeStatus)}`}
                                aria-hidden="true"
                              />
                              {statusLabel(app.activeIpConfig.probeStatus, locale)}
                            </span>
                          </div>
                          <div className="qts-inset rounded-lg px-3 py-2 font-mono text-[var(--text-primary)] tabular-nums">
                            {app.activeIpConfig.serviceCidrs.join(", ")} :{app.activeIpConfig.port}
                            {app.activeIpConfig.healthPath ? ` (${app.activeIpConfig.healthPath})` : ""}
                          </div>
                        </div>
                      </details>
                    )}
                  </div>
                )}
              </article>
            );
          })
        )}
      </div>

      {/* One-Time Client Secret Modal */}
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
          className="wm-dialog wm-dialog-md"
        >
          <div className="p-6 space-y-4">
            <h1 id={secretTitleId} className="m-0 text-base font-semibold text-[var(--text-primary)]">
              {m.apps.secretModalTitle}
            </h1>
            <div role="alert" className="wm-alert-warning flex items-start gap-2.5 px-4 py-3 text-xs">
              <AlertMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
              <span>{m.apps.secretModalWarning}</span>
            </div>

            <div className="space-y-3 text-xs">
              <div>
                <div className="font-medium text-[var(--text-secondary)]">Client ID</div>
                <div className="qts-inset mt-1 rounded-lg px-3 py-2 font-mono text-[var(--text-primary)] break-all">
                  {secretModal.clientId}
                </div>
              </div>
              <div>
                <div className="font-medium text-[var(--text-secondary)]">{m.apps.issuerLabel}</div>
                <div className="qts-inset mt-1 rounded-lg px-3 py-2 font-mono text-[var(--text-primary)] break-all">
                  {secretModal.issuer}
                </div>
              </div>
              <div>
                <div className="flex items-center justify-between gap-2">
                  <span className="font-medium text-[var(--text-secondary)]">
                    {m.apps.clientSecretLabel}
                  </span>
                  <button
                    type="button"
                    onClick={() => void handleCopySecret()}
                    className="wm-btn-secondary py-1 px-2.5 text-xs"
                  >
                    {copiedSecret ? (
                      <>
                        <CheckMarkIcon className="h-3.5 w-3.5" />
                        {m.common.copied}
                      </>
                    ) : (
                      <>
                        <CopyMarkIcon className="h-3.5 w-3.5" />
                        {m.common.copy}
                      </>
                    )}
                  </button>
                </div>
                <div className="qts-inset mt-1 rounded-lg px-3 py-2.5 font-mono text-sm font-medium text-[var(--text-primary)] break-all select-all">
                  {secretModal.clientSecret}
                </div>
              </div>
            </div>

            <div className="flex justify-end border-t border-[var(--border-subtle)] pt-4">
              <button
                type="button"
                autoFocus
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
