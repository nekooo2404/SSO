import { type FormEvent, useEffect, useState } from "react";
import { apiClient } from "../../api/client";
import type { SiloDeploymentView, TenantHrmConfigView } from "../../api/types";
import { ConfirmDialog } from "../../components/ConfirmDialog";
import { StatusBadge } from "../../components/ui/StatusBadge";
import type { Locale } from "../../i18n/messages";

interface UnitIntegrationsTabProps {
  locale: Locale;
  tenantId: string;
  unitName: string;
  unitSlug: string;
  hrmConfig: TenantHrmConfigView | null;
  silo: SiloDeploymentView | null;
  onRefresh: () => Promise<void>;
  onNotice: (msg: string | null) => void;
  onError: (msg: string | null) => void;
}

function formatIntervalReadout(secondsRaw: string, isVi: boolean): string {
  const sec = Number(secondsRaw);
  if (!Number.isFinite(sec) || sec <= 0) return "";
  const mins = Math.floor(sec / 60);
  const rem = sec % 60;
  if (mins === 0) return isVi ? `${sec} giây` : `${sec}s`;
  if (rem === 0) return isVi ? `${mins} phút (${sec} giây)` : `${mins} min (${sec}s)`;
  return isVi ? `${mins} phút ${rem} giây` : `${mins}m ${rem}s`;
}

export function UnitIntegrationsTab({
  locale,
  tenantId,
  unitName,
  unitSlug,
  hrmConfig,
  silo,
  onRefresh,
  onNotice,
  onError
}: UnitIntegrationsTabProps) {
  const isVi = locale === "vi";

  // HRM form state (NO HMAC rotate checkbox mixed into normal save!)
  const [hrmUrl, setHrmUrl] = useState(hrmConfig?.baseUrl ?? "");
  const [hrmInterval, setHrmInterval] = useState(String(hrmConfig?.reconcileIntervalSeconds ?? 300));
  const [hrmEnabled, setHrmEnabled] = useState(hrmConfig?.enabled ?? true);
  const [savingHrm, setSavingHrm] = useState(false);

  // Silo form state (NO HMAC rotate checkbox mixed into normal save!)
  const [siloDomain, setSiloDomain] = useState(silo?.publicDomain ?? `${unitSlug}.qsystem.vn`);
  const [siloApiUrl, setSiloApiUrl] = useState(silo?.apiBaseUrl ?? hrmConfig?.baseUrl ?? "");
  const [savingSilo, setSavingSilo] = useState(false);
  const [probing, setProbing] = useState(false);
  const [pushing, setPushing] = useState(false);

  // Isolated HMAC Key Rotation confirmation & one-time handoff
  const [confirmRotateOpen, setConfirmRotateOpen] = useState(false);
  const [rotatingSecret, setRotatingSecret] = useState(false);
  const [newSecretValue, setNewSecretValue] = useState<string | null>(null);
  const [secretCopied, setSecretCopied] = useState(false);

  // Sync form inputs whenever unit/hrmConfig/silo props refresh
  useEffect(() => {
    setHrmUrl(hrmConfig?.baseUrl ?? "");
    setHrmInterval(String(hrmConfig?.reconcileIntervalSeconds ?? 300));
    setHrmEnabled(hrmConfig?.enabled ?? true);
  }, [tenantId, hrmConfig?.baseUrl, hrmConfig?.reconcileIntervalSeconds, hrmConfig?.enabled]);

  useEffect(() => {
    setSiloDomain(silo?.publicDomain ?? `${unitSlug}.qsystem.vn`);
    setSiloApiUrl(silo?.apiBaseUrl ?? hrmConfig?.baseUrl ?? "");
  }, [tenantId, unitSlug, silo?.publicDomain, silo?.apiBaseUrl, hrmConfig?.baseUrl]);

  const hasSavedSiloOrHrm = Boolean(silo || hrmConfig);
  const siloDirty =
    siloDomain.trim() !== (silo?.publicDomain ?? `${unitSlug}.qsystem.vn`) ||
    siloApiUrl.trim() !== (silo?.apiBaseUrl ?? hrmConfig?.baseUrl ?? "");

  async function handleSaveHrm(e: FormEvent) {
    e.preventDefault();
    setSavingHrm(true);
    onError(null);
    onNotice(null);
    try {
      await apiClient.upsertTenantHrmConfig(tenantId, {
        baseUrl: hrmUrl.trim(),
        externalTenantSlug: unitSlug,
        enabled: hrmEnabled,
        reconcileIntervalSeconds: Number(hrmInterval) || 300,
        rotateSecret: false
      });
      onNotice(isVi ? "Đã lưu cấu hình đồng bộ HRM." : "HRM sync configuration saved.");
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : "Failed to save HRM config");
    } finally {
      setSavingHrm(false);
    }
  }

  async function handleSaveSilo(e: FormEvent) {
    e.preventDefault();
    setSavingSilo(true);
    onError(null);
    onNotice(null);
    try {
      await apiClient.bootstrapSilo(tenantId, {
        publicDomain: siloDomain.trim(),
        apiBaseUrl: siloApiUrl.trim(),
        rotateHmacSecret: false
      });
      onNotice(isVi ? "Đã lưu cấu hình kết nối Silo." : "Silo configuration saved.");
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : "Failed to save Silo config");
    } finally {
      setSavingSilo(false);
    }
  }

  async function handleProbe() {
    setProbing(true);
    onError(null);
    onNotice(null);
    try {
      const res = await apiClient.probeSilo(tenantId);
      if (res.healthStatus === "HEALTHY") {
        onNotice(
          isVi
            ? `Kiểm tra kết nối thành công (${res.lastProbeLatencyMs ?? 1}ms).`
            : `Connection test passed (${res.lastProbeLatencyMs ?? 1}ms).`
        );
      } else {
        onError(
          isVi
            ? `Không thể kết nối tới Silo (${res.lastProbeSummary ?? res.healthStatus}).`
            : `Silo unreachable (${res.lastProbeSummary ?? res.healthStatus}).`
        );
      }
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : "Probe failed");
    } finally {
      setProbing(false);
    }
  }

  async function handlePushEntitlements() {
    setPushing(true);
    onError(null);
    onNotice(null);
    try {
      const res = await apiClient.pushSiloEntitlements(tenantId);
      if (res.pushed) {
        onNotice(isVi ? "Đã đẩy bản quyền phân hệ sang Silo thành công." : "Entitlements pushed to Silo.");
      } else {
        onError(
          res.detail ||
            (isVi
              ? "Chưa thể đẩy bản quyền sang Silo. Vui lòng kiểm tra kết nối máy chủ đích."
              : "Could not push entitlements to Silo. Please check target server connectivity.")
        );
      }
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : "Push failed");
    } finally {
      setPushing(false);
    }
  }

  async function executeRotateHmac() {
    setRotatingSecret(true);
    onError(null);
    onNotice(null);
    try {
      const res = silo
        ? await apiClient.rotateSiloSecret(tenantId)
        : await apiClient.rotateTenantHrmSecret(tenantId);
      setNewSecretValue(res.oneTimeHmacSecret);
      setSecretCopied(false);
      setConfirmRotateOpen(false);
      onNotice(
        isVi
          ? `Đã xoay khóa HMAC mới cho ${unitName}. Hãy cập nhật khóa này lên QSystem ngay và bấm Kiểm tra kết nối.`
          : `Rotated HMAC secret for ${unitName}. Update QSystem immediately and run Connection Test.`
      );
      await onRefresh();
    } catch (err) {
      setConfirmRotateOpen(false);
      onError(err instanceof Error ? err.message : "HMAC key rotation failed");
    } finally {
      setRotatingSecret(false);
    }
  }

  const healthLabel =
    silo?.healthStatus === "HEALTHY"
      ? isVi
        ? "Hoạt động tốt"
        : "Healthy"
      : silo?.healthStatus === "UNREACHABLE"
        ? isVi
          ? "Không kết nối được"
          : "Unreachable"
        : isVi
          ? "Chưa kiểm tra"
          : "Not checked";

  return (
    <div className="space-y-5">
      <div className="grid gap-5 lg:grid-cols-2">
        {/* HRM Configuration */}
        <section className="wm-card p-5 space-y-4">
          <div className="flex items-center justify-between gap-2">
            <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
              {isVi ? "Đồng bộ nhân sự HRM" : "HRM Directory Sync"}
            </h2>
            <StatusBadge
              tone={hrmEnabled ? "green" : "neutral"}
              dot={hrmEnabled}
              label={hrmEnabled ? (isVi ? "Đang bật" : "Enabled") : isVi ? "Đang tắt" : "Disabled"}
            />
          </div>

          <form onSubmit={(e) => void handleSaveHrm(e)} className="space-y-3.5">
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Địa chỉ API nguồn HRM" : "HRM API Base URL"}
              </span>
              <input
                type="url"
                required
                value={hrmUrl}
                onChange={(e) => setHrmUrl(e.target.value)}
                placeholder="http://qsystem-api:3001"
                className="wm-input h-9 text-xs font-mono"
              />
            </label>

            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Chu kỳ đối soát (giây)" : "Reconciliation interval (seconds)"}
              </span>
              <input
                type="number"
                min={60}
                max={86400}
                value={hrmInterval}
                onChange={(e) => setHrmInterval(e.target.value)}
                className="wm-input h-9 text-xs tabular-nums"
              />
              <span className="block text-[11px] text-[var(--text-muted)]">
                {isVi ? "Quy đổi:" : "Converted:"} {formatIntervalReadout(hrmInterval, isVi)}
              </span>
            </label>

            <label className="flex items-center gap-2 text-xs cursor-pointer">
              <input
                type="checkbox"
                checked={hrmEnabled}
                onChange={(e) => setHrmEnabled(e.target.checked)}
                className="h-4 w-4 rounded"
              />
              <span>{isVi ? "Bật đồng bộ định kỳ tự động" : "Enable scheduled reconciliation"}</span>
            </label>

            <div className="flex justify-end pt-1">
              <button
                type="submit"
                disabled={savingHrm}
                className="wm-btn-primary h-9 px-4 text-xs"
              >
                {savingHrm
                  ? isVi
                    ? "Đang lưu..."
                    : "Saving..."
                  : isVi
                    ? "Lưu cấu hình HRM"
                    : "Save HRM config"}
              </button>
            </div>
          </form>
        </section>

        {/* Silo Connection Configuration (Single Primary CTA hierarchy + Unsaved guard on Push) */}
        <section className="wm-card p-5 space-y-4">
          <div className="flex items-center justify-between gap-2">
            <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
              {isVi ? "Kết nối ứng dụng Silo" : "Dedicated Silo Connection"}
            </h2>
            <StatusBadge
              tone={silo?.healthStatus === "HEALTHY" ? "green" : silo?.healthStatus === "UNREACHABLE" ? "red" : "neutral"}
              dot
              label={healthLabel}
            />
          </div>

          <form onSubmit={(e) => void handleSaveSilo(e)} className="space-y-3.5">
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Tên miền công khai ứng dụng" : "Public application domain"}
              </span>
              <input
                type="text"
                required
                value={siloDomain}
                onChange={(e) => setSiloDomain(e.target.value)}
                className="wm-input h-9 text-xs font-mono"
              />
            </label>

            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Địa chỉ API nội bộ Silo" : "Internal Silo API URL"}
              </span>
              <input
                type="url"
                required
                value={siloApiUrl}
                onChange={(e) => setSiloApiUrl(e.target.value)}
                className="wm-input h-9 text-xs font-mono"
              />
            </label>

            {siloDirty && (
              <div className="wm-alert-warning px-3 py-2 text-xs">
                {isVi
                  ? "Bạn vừa sửa cấu hình Silo — hãy lưu cấu hình trước khi đẩy quyền tức thì."
                  : "Unsaved Silo changes — save configuration before pushing entitlements."}
              </div>
            )}

            <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
              <div className="flex flex-wrap gap-2">
                <button
                  type="button"
                  disabled={probing || !hasSavedSiloOrHrm}
                  onClick={() => void handleProbe()}
                  className="wm-btn-secondary h-9 px-3 text-xs disabled:opacity-50"
                >
                  {probing
                    ? isVi
                      ? "Đang kiểm tra..."
                      : "Testing..."
                    : isVi
                      ? "Kiểm tra kết nối"
                      : "Test connection"}
                </button>
                <button
                  type="button"
                  disabled={pushing || siloDirty || !hasSavedSiloOrHrm}
                  onClick={() => void handlePushEntitlements()}
                  className="wm-btn-secondary h-9 px-3 text-xs disabled:opacity-50"
                >
                  {pushing
                    ? isVi
                      ? "Đang đẩy quyền..."
                      : "Pushing..."
                    : isVi
                      ? "Đẩy quyền tức thì"
                      : "Push entitlements"}
                </button>
              </div>
              <button
                type="submit"
                disabled={savingSilo}
                className="wm-btn-primary h-9 px-4 text-xs"
              >
                {savingSilo
                  ? isVi
                    ? "Đang lưu..."
                    : "Saving..."
                  : isVi
                    ? "Lưu cấu hình Silo"
                    : "Save Silo config"}
              </button>
            </div>
          </form>
        </section>
      </div>

        {/* Isolated Dangerous Operation: HMAC Key Rotation */}
      <section className="wm-card border border-[var(--sem-red-border)] p-4 sm:p-5 space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="space-y-0.5 max-w-xl">
            <h2 className="m-0 text-sm font-semibold text-[var(--sem-red-text)]">
              {isVi ? "Đổi khóa kết nối bảo mật" : "Rotate HMAC Secret"}
            </h2>
            <p className="m-0 text-xs text-[var(--text-secondary)]">
              {isVi
                ? "Khóa cũ mất hiệu lực ngay; cần cập nhật lại trên QSystem."
                : "Old key stops immediately; update QSystem right away."}
            </p>
          </div>
          <button
            type="button"
            disabled={!hasSavedSiloOrHrm}
            onClick={() => setConfirmRotateOpen(true)}
            className="wm-btn-danger h-9 px-3.5 text-xs shrink-0 disabled:opacity-50"
          >
            {isVi ? "Xoay khóa HMAC" : "Rotate HMAC key"}
          </button>
        </div>

        {newSecretValue && (
          <div className="rounded-xl border border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] p-3.5 space-y-2 text-xs">
            <div className="font-semibold text-[var(--sem-amber-text)]">
              {isVi
                ? "Khóa HMAC mới (chỉ hiển thị 1 lần duy nhất — sao chép ngay):"
                : "New one-time HMAC secret (copy now):"}
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <code className="flex-1 rounded bg-[var(--surface-card)] px-2.5 py-1.5 font-mono text-xs text-[var(--text-primary)] break-all">
                {newSecretValue}
              </code>
              <button
                type="button"
                onClick={() => {
                  void navigator.clipboard?.writeText(newSecretValue);
                  setSecretCopied(true);
                }}
                className="wm-btn-secondary h-8 px-3 text-xs"
              >
                {secretCopied ? (isVi ? "Đã sao chép" : "Copied") : isVi ? "Sao chép" : "Copy"}
              </button>
            </div>
          </div>
        )}
      </section>

      <ConfirmDialog
        open={confirmRotateOpen}
        title={isVi ? `Xác nhận xoay khóa HMAC cho ${unitName}` : `Confirm HMAC key rotation for ${unitName}`}
        description={
          isVi
            ? `Khóa ký hiện tại của đơn vị ${unitName} (${unitSlug}) sẽ bị vô hiệu hóa ngay lập tức. Hãy sẵn sàng cập nhật khóa mới vào QSystem và chạy Kiểm tra kết nối sau khi hoàn tất.`
            : `The active HMAC key for ${unitName} (${unitSlug}) will be invalidated immediately. Update QSystem and test connection right after.`
        }
        confirmLabel={isVi ? "Xác nhận xoay khóa HMAC" : "Rotate HMAC key"}
        cancelLabel={isVi ? "Hủy" : "Cancel"}
        destructive
        busy={rotatingSecret}
        onCancel={() => setConfirmRotateOpen(false)}
        onConfirm={() => void executeRotateHmac()}
      />
    </div>
  );
}
