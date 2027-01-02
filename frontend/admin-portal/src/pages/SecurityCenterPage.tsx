import { useCallback, useEffect, useMemo, useState } from "react";
import { ApiError, apiClient } from "../api/client";
import type { UserSecurityOverviewResponse } from "../api/types";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { LogoutDoorIcon, RefreshArrowsIcon, ShieldMarkIcon } from "../components/Icons";
import { StatusBadge } from "../components/ui/StatusBadge";
import { formatVietnamDateTime } from "../domain/audit";
import { resolveSecuritySessions, resolveWebPushState } from "../domain/security";
import type { Locale } from "../i18n/messages";
import { isSafeHttpUrl } from "../utils/wcag";

interface SecurityCenterPageProps {
  locale: Locale;
}

export function SecurityCenterPage({ locale }: SecurityCenterPageProps) {
  const isVi = locale === "vi";
  const [data, setData] = useState<UserSecurityOverviewResponse | null>(null);
  const [pushSubscribedCount, setPushSubscribedCount] = useState<number>(0);
  const [pushVapidKey, setPushVapidKey] = useState<string | null>(null);
  const [pushPermission, setPushPermission] = useState<string>(() =>
    typeof Notification !== "undefined" ? Notification.permission : "unsupported"
  );
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [confirmMode, setConfirmMode] = useState<"others" | "all" | null>(null);
  const [confirmMfaDisable, setConfirmMfaDisable] = useState<
    | { kind: "totp" }
    | { kind: "credential"; id: string; label: string }
    | null
  >(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [res, pushCfg] = await Promise.all([
        apiClient.getSecurityOverview(),
        apiClient.getPushConfig().catch(() => null)
      ]);
      setData(res);
      if (pushCfg) {
        setPushSubscribedCount(pushCfg.subscribedDevices ?? 0);
        setPushVapidKey(pushCfg.vapidPublicKey ?? null);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load security overview");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const resolvedSessions = useMemo(
    () => resolveSecuritySessions(data?.sessions ?? [], data?.currentSessionId),
    [data]
  );
  const hasIdentifiedCurrent = resolvedSessions.some((s) => s.isCurrent);
  const otherSessionCount = resolvedSessions.filter((s) => !s.isCurrent).length;

  const browserPushSupported =
    typeof Notification !== "undefined" &&
    typeof navigator !== "undefined" &&
    "serviceWorker" in navigator;
  const pushState = resolveWebPushState(pushPermission, pushSubscribedCount, browserPushSupported);

  function urlBase64ToUint8Array(base64String: string): Uint8Array {
    const padding = "=".repeat((4 - (base64String.length % 4)) % 4);
    const base64 = (base64String + padding).replace(/-/g, "+").replace(/_/g, "/");
    const rawData = window.atob(base64);
    const outputArray = new Uint8Array(rawData.length);
    for (let i = 0; i < rawData.length; ++i) {
      outputArray[i] = rawData.charCodeAt(i);
    }
    return outputArray;
  }

  async function handleRegisterPushDevice() {
    if (!browserPushSupported) {
      setError(
        isVi
          ? "Trình duyệt này chưa hỗ trợ thông báo đẩy (trên iPhone/iPad hãy Thêm vào màn hình chính trước)."
          : "This browser does not support Web Push."
      );
      return;
    }
    setBusyId("PUSH");
    setError(null);
    setNotice(null);
    try {
      const perm = await Notification.requestPermission();
      setPushPermission(perm);
      if (perm !== "granted") {
        setError(
          isVi
            ? "Bạn chưa cấp quyền hiển thị thông báo trên trình duyệt."
            : "Browser notification permission was not granted."
        );
        return;
      }
      const reg = await navigator.serviceWorker.ready;
      if (!pushVapidKey || !("pushManager" in reg)) {
        setError(
          isVi
            ? "Máy chủ chưa cấu hình khóa Web Push VAPID hoặc trình duyệt không hỗ trợ PushManager."
            : "Web Push VAPID is not configured on the server or this browser does not support PushManager."
        );
        return;
      }
      let sub = await reg.pushManager.getSubscription();
      if (!sub) {
        sub = await reg.pushManager.subscribe({
          userVisibleOnly: true,
          applicationServerKey: urlBase64ToUint8Array(pushVapidKey) as BufferSource
        });
      }
      const json = sub.toJSON();
      if (!json.endpoint || !json.keys?.p256dh || !json.keys?.auth) {
        setError(
          isVi
            ? "Trình duyệt không trả về đủ khóa mã hóa Push subscription."
            : "Browser did not return complete Push subscription keys."
        );
        return;
      }
      await apiClient.subscribePush({
        endpoint: json.endpoint,
        p256dh: json.keys.p256dh,
        auth: json.keys.auth
      });
      setNotice(
        isVi
          ? "Đã đăng ký nhận thông báo đẩy bảo mật trên thiết bị này."
          : "Registered this device for security push alerts."
      );
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  async function handleTestPush() {
    setBusyId("PUSH_TEST");
    setError(null);
    setNotice(null);
    try {
      const res = await apiClient.sendTestPush();
      if (res.delivered > 0) {
        setNotice(
          isVi
            ? `Đã gửi thông báo thử tới ${res.delivered}/${res.attempted} thiết bị.`
            : `Sent test notification to ${res.delivered}/${res.attempted} device(s).`
        );
      } else {
        setError(
          isVi
            ? `Chưa gửi được thông báo thử (${res.error ?? `HTTP ${res.lastHttpStatus}`}).`
            : `Test push failed (${res.error ?? `HTTP ${res.lastHttpStatus}`}).`
        );
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  async function handleRevokeSession(sessionId: string) {
    setBusyId(sessionId);
    setError(null);
    setNotice(null);
    try {
      const isCurrent = Boolean(
        data?.currentSessionId && data.currentSessionId === sessionId
      ) || Boolean(data?.sessions.find((s) => s.id === sessionId)?.current);
      await apiClient.revokeOwnSession(sessionId);
      if (isCurrent) {
        await apiClient.logout().catch(() => undefined);
        window.location.assign("/?logged_out=1");
        return;
      }
      setNotice(isVi ? "Đã đăng xuất phiên thiết bị đã chọn." : "Selected session signed out.");
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  async function handleConfirmBulkRevoke() {
    if (!confirmMode) return;
    setBusyId(confirmMode === "others" ? "OTHERS" : "ALL");
    setError(null);
    setNotice(null);
    try {
      if (confirmMode === "others") {
        const res = await apiClient.revokeOtherOwnSessions();
        setNotice(
          isVi
            ? `Đã đăng xuất ${res.revokedCount} phiên trên các thiết bị khác (giữ nguyên phiên hiện tại).`
            : `Signed out ${res.revokedCount} other session(s), keeping this device signed in.`
        );
        setConfirmMode(null);
        await load();
      } else {
        await apiClient.revokeAllOwnSessions();
        setConfirmMode(null);
        await apiClient.logout().catch(() => undefined);
        window.location.assign("/?logged_out=1");
        return;
      }
    } catch (err) {
      setConfirmMode(null);
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  async function handleEnrollMfa(method: "PASSKEY" | "TOTP") {
    setBusyId(method);
    setError(null);
    setNotice(null);
    try {
      if (data?.realmSlug) {
        const kcAction =
          method === "PASSKEY" ? "webauthn-register-passwordless" : "CONFIGURE_TOTP";
        try {
          window.sessionStorage.setItem("qts_post_auth_nav", "security");
        } catch {
          // ignore
        }
        window.location.assign(
          `/oauth2/authorization/${encodeURIComponent(data.realmSlug)}?kc_action=${encodeURIComponent(kcAction)}`
        );
        return;
      }
      const res = await apiClient.requestMfaSetup(method);
      if (isSafeHttpUrl(res.redirectUrl)) {
        window.open(res.redirectUrl.trim(), "_blank", "noopener,noreferrer");
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  async function handleConfirmDisableMfa() {
    if (!confirmMfaDisable) return;
    setBusyId("MFA_DISABLE");
    setError(null);
    setNotice(null);
    try {
      if (confirmMfaDisable.kind === "totp") {
        await apiClient.disableOwnTotp();
        setNotice(
          isVi
            ? "Đã tắt xác thực 2 bước bằng ứng dụng OTP."
            : "Two-step verification via OTP app has been turned off."
        );
      } else {
        await apiClient.removeOwnMfaCredential(confirmMfaDisable.id);
        setNotice(
          isVi
            ? `Đã gỡ phương thức "${confirmMfaDisable.label}".`
            : `Removed "${confirmMfaDisable.label}".`
        );
      }
      setConfirmMfaDisable(null);
      await load();
    } catch (err) {
      setConfirmMfaDisable(null);
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  const passkeyCredentials = useMemo(
    () =>
      (data?.credentials ?? []).filter(
        (c) => c.type && c.type.toLowerCase().includes("webauthn")
      ),
    [data]
  );
  const canDisableTotp = Boolean(data && (!data.mfaRequiredForRole || data.hasPasskey));
  const totalMfaCount =
    (data?.hasTotp ? 1 : 0) + passkeyCredentials.length;

  const securityCriteriaText = (() => {
    if (!data) return "";
    if (data.hasPasskey && data.hasTotp) {
      return isVi
        ? "Đã bật Passkey và ứng dụng xác thực 2 lớp (OTP)."
        : "Passkey and authenticator app (OTP) are both enabled.";
    }
    if (data.hasPasskey) {
      return isVi
        ? "Đã bật Passkey. Nên thêm OTP dự phòng."
        : "Passkey enabled. Add OTP as backup.";
    }
    if (data.hasTotp) {
      return isVi
        ? "Đã bật OTP. Nên thêm Passkey để đăng nhập nhanh hơn."
        : "OTP enabled. Add a Passkey for faster sign-in.";
    }
    return isVi
      ? "Chưa bật Passkey hoặc xác thực 2 lớp."
      : "No Passkey or 2FA enabled yet.";
  })();

  const friendlyClientName = (clientId: string): string => {
    switch (clientId) {
      case "admin-portal":
        return isVi ? "Cổng quản trị SSO" : "SSO Admin Portal";
      case "account-console":
        return isVi ? "Trang tài khoản" : "Account Console";
      case "qsystem":
      case "qsystem-web":
      case "qsystem-pilot":
        return "QSystem";
      default:
        return clientId;
    }
  };

  return (
    <section data-testid="security-center-page" className="wm-enter space-y-6">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-[1.75rem]">
            {isVi ? "Bảo mật tài khoản" : "Personal Security"}
          </h1>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          className="wm-btn-secondary shrink-0 h-9 px-3 text-xs"
        >
          <RefreshArrowsIcon className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
          <span className="hidden sm:inline">{isVi ? "Làm mới" : "Refresh"}</span>
        </button>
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

      {data && (
        <div className="space-y-5">
          {/* Security Posture Summary with explicit criteria & SINGLE Account Console link */}
          <div className="wm-card p-5 flex flex-wrap items-center justify-between gap-4">
            <div className="flex items-start gap-3">
              <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-[var(--accent-soft-bg)] text-[var(--accent-primary)]">
                <ShieldMarkIcon className="h-5 w-5" />
              </div>
              <div className="space-y-1">
                <div className="flex flex-wrap items-center gap-2">
                  <span
                    data-testid="personal-security-score"
                    className="text-lg font-semibold text-[var(--text-primary)] tabular-nums"
                  >
                    {data.securityScore}/100
                  </span>
                  <StatusBadge
                    tone={data.securityScore >= 85 ? "green" : "amber"}
                    label={
                      data.hasPasskey && data.hasTotp
                        ? isVi
                          ? "Đã bật đầy đủ xác thực"
                          : "Fully protected"
                        : isVi
                          ? "Nên bổ sung xác thực"
                          : "Recommended upgrade"
                    }
                  />
                </div>
                <p className="m-0 text-xs text-[var(--text-secondary)]">{securityCriteriaText}</p>
              </div>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                disabled={busyId === "PASSKEY"}
                onClick={() => void handleEnrollMfa("PASSKEY")}
                className="wm-btn-primary h-9 px-3.5 text-xs"
              >
                {data.hasPasskey
                  ? isVi
                    ? "Thêm Passkey mới"
                    : "Add another Passkey"
                  : isVi
                    ? "Thiết lập Passkey"
                    : "Set up Passkey"}
              </button>
              <button
                type="button"
                disabled={busyId === "TOTP"}
                onClick={() => void handleEnrollMfa("TOTP")}
                className="wm-btn-secondary h-9 px-3.5 text-xs"
              >
                {data.hasTotp
                  ? isVi
                    ? "Cấu hình lại OTP"
                    : "Reconfigure OTP"
                  : isVi
                    ? "Thiết lập ứng dụng OTP"
                    : "Set up OTP app"}
              </button>
              {isSafeHttpUrl(data.enrollPasskeyUrl) && (
                <a
                  href={data.enrollPasskeyUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="sr-only"
                >
                  {isVi ? "Mở trực tiếp Passkey" : "Open directly (Passkey)"}
                </a>
              )}
              {isSafeHttpUrl(data.enrollTotpUrl) && (
                <a
                  href={data.enrollTotpUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="sr-only"
                >
                  {isVi ? "Mở trực tiếp OTP" : "Open directly (OTP)"}
                </a>
              )}
              {isSafeHttpUrl(data.accountConsoleUrl) && (
                <a
                  href={data.accountConsoleUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="wm-btn-secondary h-9 px-3 text-xs no-underline"
                >
                  {isVi ? "Trang tài khoản ↗" : "Account Console ↗"}
                </a>
              )}
            </div>
          </div>

          {/* Two-Step Verification (MFA) ON/OFF Controls */}
          <section data-testid="personal-mfa-controls" className="wm-card overflow-hidden">
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--border-subtle)] px-5 py-4">
              <div>
                <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                  {isVi ? "Xác thực 2 bước (Two-Step Verification)" : "Two-Step Verification (MFA)"}
                </h2>
              </div>
              {data.mfaRequiredForRole && (
                <StatusBadge
                  tone="blue"
                  label={isVi ? "Đơn vị đang yêu cầu tối thiểu 1 phương thức" : "At least 1 method required"}
                />
              )}
            </div>

            <div className="divide-y divide-[var(--border-subtle)]">
              {/* Row 1: OTP / Authenticator App */}
              <div className="flex flex-wrap items-center justify-between gap-3 px-5 py-4">
                <div className="min-w-0 space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-sm font-semibold text-[var(--text-primary)]">
                      {isVi ? "Ứng dụng xác thực (OTP)" : "Authenticator app (OTP)"}
                    </span>
                    <StatusBadge
                      tone={data.hasTotp ? "green" : "neutral"}
                      dot={data.hasTotp}
                      label={
                        data.hasTotp
                          ? isVi
                            ? "Đang bật"
                            : "Enabled"
                          : isVi
                            ? "Đang tắt"
                            : "Off"
                      }
                    />
                  </div>
                  <p className="m-0 text-xs text-[var(--text-secondary)]">
                    {data.hasTotp && !canDisableTotp
                      ? isVi
                        ? "Chính sách đơn vị đang bắt buộc 2 bước — thêm Passkey trước nếu muốn tắt OTP."
                        : "Required by unit policy — add a Passkey first to turn off OTP."
                      : isVi
                        ? "Nhập mã 6 số từ Google Authenticator hoặc Microsoft Authenticator."
                        : "6-digit code from Google or Microsoft Authenticator."}
                  </p>
                </div>
                <div className="flex items-center gap-2.5">
                  <button
                    type="button"
                    role="switch"
                    aria-checked={data.hasTotp}
                    aria-label={
                      data.hasTotp
                        ? isVi
                          ? "Tắt xác thực 2 bước OTP"
                          : "Turn off OTP"
                        : isVi
                          ? "Bật xác thực 2 bước OTP"
                          : "Turn on OTP"
                    }
                    data-testid="toggle-totp-switch"
                    disabled={busyId === "TOTP" || busyId === "MFA_DISABLE" || (data.hasTotp && !canDisableTotp)}
                    onClick={() => {
                      if (data.hasTotp) {
                        setConfirmMfaDisable({ kind: "totp" });
                      } else {
                        void handleEnrollMfa("TOTP");
                      }
                    }}
                    className="apple-switch"
                  >
                    <span className="apple-switch-thumb" aria-hidden="true" />
                  </button>
                </div>
              </div>

              {/* Row 2: Passkey (Windows Hello / Touch ID) */}
              <div className="px-5 py-4 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div className="min-w-0 space-y-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="text-sm font-semibold text-[var(--text-primary)]">
                        {isVi ? "Passkey (Windows Hello / Touch ID)" : "Passkey (Windows Hello / Touch ID)"}
                      </span>
                      <StatusBadge
                        tone={data.hasPasskey ? "green" : "neutral"}
                        dot={data.hasPasskey}
                        label={
                          data.hasPasskey
                            ? isVi
                              ? `Đang bật (${Math.max(1, passkeyCredentials.length)})`
                              : `Enabled (${Math.max(1, passkeyCredentials.length)})`
                            : isVi
                              ? "Đang tắt"
                              : "Off"
                        }
                      />
                    </div>
                    <p className="m-0 text-xs text-[var(--text-secondary)]">
                      {isVi
                        ? "Đăng nhập nhanh bằng vân tay, khuôn mặt hoặc mã PIN thiết bị."
                        : "Sign in with fingerprint, face recognition, or device PIN."}
                    </p>
                  </div>
                  <button
                    type="button"
                    disabled={busyId === "PASSKEY"}
                    onClick={() => void handleEnrollMfa("PASSKEY")}
                    className="wm-btn-secondary h-8 px-3 text-xs"
                  >
                    {isVi ? "+ Thêm Passkey" : "+ Add Passkey"}
                  </button>
                </div>

                {passkeyCredentials.length > 0 && (
                  <div className="space-y-2 pt-1">
                    {passkeyCredentials.map((cred) => {
                      const canRemove = !data.mfaRequiredForRole || totalMfaCount > 1;
                      return (
                        <div
                          key={cred.id}
                          className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-3.5 py-2.5 text-xs"
                        >
                          <div className="min-w-0">
                            <div className="font-medium text-[var(--text-primary)] truncate">
                              {cred.label || "Passkey"}
                            </div>
                            {cred.createdAt && (
                              <div className="text-[11px] text-[var(--text-muted)] tabular-nums">
                                {isVi ? "Đăng ký lúc: " : "Added: "}
                                {formatVietnamDateTime(cred.createdAt)}
                              </div>
                            )}
                          </div>
                          <button
                            type="button"
                            data-testid={`remove-credential-${cred.id}`}
                            disabled={!canRemove || busyId === "MFA_DISABLE"}
                            title={
                              !canRemove
                                ? isVi
                                  ? "Cần giữ tối thiểu 1 phương thức xác thực 2 bước"
                                  : "At least 1 MFA method is required"
                                : undefined
                            }
                            onClick={() =>
                              setConfirmMfaDisable({
                                kind: "credential",
                                id: cred.id,
                                label: cred.label || "Passkey"
                              })
                            }
                            className="wm-btn-danger h-7 px-2.5 text-xs"
                          >
                            {isVi ? "Tắt / Gỡ" : "Remove"}
                          </button>
                        </div>
                      );
                    })}
                  </div>
                )}
              </div>
            </div>
          </section>

          {/* Web Push Notifications — Explicitly Separated Browser Permission vs Device Subscription */}
          <section className="wm-card p-5 space-y-3">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div className="space-y-1.5">
                <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                  {isVi ? "Cảnh báo bảo mật trên trình duyệt" : "Security Push Notifications"}
                </h2>
                <div className="flex flex-wrap items-center gap-2 text-xs">
                  <StatusBadge
                    tone={
                      pushState.permissionState === "granted"
                        ? "green"
                        : pushState.permissionState === "denied"
                          ? "red"
                          : "neutral"
                    }
                    label={
                      pushState.permissionState === "granted"
                        ? isVi
                          ? "Quyền trình duyệt: Đã cấp quyền"
                          : "Browser permission: Granted"
                        : pushState.permissionState === "denied"
                          ? isVi
                            ? "Quyền trình duyệt: Đã chặn"
                            : "Browser permission: Blocked"
                          : isVi
                            ? "Quyền trình duyệt: Chưa cấp quyền"
                            : "Browser permission: Not granted"
                    }
                  />
                  <StatusBadge
                    tone={pushState.subscriptionState === "subscribed" ? "blue" : "neutral"}
                    label={
                      pushState.subscriptionState === "subscribed"
                        ? isVi
                          ? `Đăng ký thiết bị: Đang nhận tin (${pushSubscribedCount} thiết bị)`
                          : `Subscribed: ${pushSubscribedCount} device(s)`
                        : isVi
                          ? "Đăng ký thiết bị: 0 thiết bị đăng ký"
                          : "Subscribed: 0 devices"
                    }
                  />
                </div>
              </div>
              <div className="flex flex-wrap gap-2">
                {pushState.canRegisterDevice && (
                  <button
                    type="button"
                    disabled={busyId === "PUSH"}
                    onClick={() => void handleRegisterPushDevice()}
                    className="wm-btn-secondary h-9 px-3.5 text-xs"
                  >
                    {pushState.subscriptionState === "subscribed"
                      ? isVi
                        ? "Cập nhật đăng ký thiết bị này"
                        : "Refresh this device"
                      : isVi
                        ? "Đăng ký thiết bị này"
                        : "Register this device"}
                  </button>
                )}
                {pushState.canSendTest && (
                  <button
                    type="button"
                    disabled={busyId === "PUSH_TEST"}
                    onClick={() => void handleTestPush()}
                    className="wm-btn-secondary h-9 px-3.5 text-xs"
                  >
                    {isVi ? "Gửi thông báo thử" : "Send test alert"}
                  </button>
                )}
              </div>
            </div>
          </section>

          {/* Active Sessions — Exact `sid` Current Session Badge & Split Revoke Others vs All */}
          <section className="wm-card overflow-hidden">
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--border-subtle)] px-5 py-4">
              <div>
                <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                  {isVi
                    ? `Thiết bị đang đăng nhập (${resolvedSessions.length})`
                    : `Active Devices & Sessions (${resolvedSessions.length})`}
                </h2>
              </div>
              <div className="flex flex-wrap items-center gap-2">
                {hasIdentifiedCurrent && otherSessionCount > 0 && (
                  <button
                    type="button"
                    onClick={() => setConfirmMode("others")}
                    className="wm-btn-secondary h-9 px-3 text-xs"
                  >
                    {isVi ? `Đăng xuất các phiên khác (${otherSessionCount})` : `Sign out other sessions (${otherSessionCount})`}
                  </button>
                )}
                <button
                  type="button"
                  disabled={resolvedSessions.length === 0}
                  onClick={() => setConfirmMode("all")}
                  className="wm-btn-danger h-9 px-3 text-xs"
                >
                  <LogoutDoorIcon className="h-3.5 w-3.5" />
                  <span>{isVi ? "Đăng xuất tất cả (gồm thiết bị này)" : "Sign out all devices"}</span>
                </button>
              </div>
            </div>

            <div className="divide-y divide-[var(--border-subtle)]">
              {resolvedSessions.length === 0 ? (
                <div className="p-6 text-center text-xs text-[var(--text-secondary)]">
                  {isVi ? "Không có phiên hoạt động nào được ghi nhận." : "No active sessions found."}
                </div>
              ) : (
                resolvedSessions.map((sess) => {
                  const appLabels = sess.clients.map(friendlyClientName).join(", ");
                  return (
                    <div
                      key={sess.id}
                      data-testid={`active-session-${sess.id}`}
                      className="flex flex-wrap items-center justify-between gap-3 px-5 py-3.5"
                    >
                      <div className="min-w-0 space-y-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="text-sm font-semibold text-[var(--text-primary)]">
                            {appLabels || (isVi ? "Phiên SSO" : "SSO Session")}
                          </span>
                          {sess.isCurrent && (
                            <StatusBadge
                              tone="green"
                              dot
                              label={isVi ? "Phiên hiện tại" : "Current session"}
                            />
                          )}
                        </div>
                        <div className="flex flex-wrap items-center gap-x-4 gap-y-0.5 text-xs text-[var(--text-secondary)] tabular-nums">
                          <span>IP: {sess.ipAddress}</span>
                          <span>
                            {isVi ? "Hoạt động gần nhất:" : "Last active:"}{" "}
                            {formatVietnamDateTime(sess.lastAccessAt)}
                          </span>
                        </div>
                      </div>
                      <button
                        type="button"
                        data-testid={`revoke-session-${sess.id}`}
                        disabled={busyId === sess.id}
                        aria-label={
                          isVi
                            ? `Đăng xuất phiên ${appLabels || sess.id} (${sess.ipAddress})`
                            : `Sign out session ${sess.id}`
                        }
                        onClick={() => void handleRevokeSession(sess.id)}
                        className="wm-btn-secondary h-8 px-3 text-xs"
                      >
                        {busyId === sess.id
                          ? isVi
                            ? "Đang đăng xuất..."
                            : "Signing out..."
                          : sess.isCurrent
                            ? isVi
                              ? "Đăng xuất phiên này"
                              : "Sign out this session"
                            : isVi
                              ? "Đăng xuất"
                              : "Sign out"}
                      </button>
                    </div>
                  );
                })
              )}
            </div>
          </section>
        </div>
      )}

      <ConfirmDialog
        open={confirmMode !== null}
        title={
          confirmMode === "others"
            ? isVi
              ? "Đăng xuất tất cả các phiên khác?"
              : "Sign out all other sessions?"
            : isVi
              ? "Đăng xuất tất cả mọi thiết bị?"
              : "Sign out all devices including this one?"
        }
        description={
          confirmMode === "others"
            ? isVi
              ? "Đăng xuất tất cả thiết bị khác và giữ nguyên thiết bị này."
              : "Sign out all other devices while keeping this one active."
            : isVi
              ? "Đăng xuất toàn bộ thiết bị, bao gồm cả trình duyệt này."
              : "Sign out all devices including this browser."
        }
        confirmLabel={
          confirmMode === "others"
            ? isVi
              ? "Đăng xuất các phiên khác"
              : "Sign out others"
            : isVi
              ? "Đăng xuất tất cả"
              : "Sign out all"
        }
        cancelLabel={isVi ? "Hủy" : "Cancel"}
        destructive={confirmMode === "all"}
        busy={busyId === "OTHERS" || busyId === "ALL"}
        onCancel={() => setConfirmMode(null)}
        onConfirm={() => void handleConfirmBulkRevoke()}
      />
      <ConfirmDialog
        open={confirmMfaDisable !== null}
        title={
          confirmMfaDisable?.kind === "totp"
            ? isVi
              ? "Tắt xác thực 2 bước (OTP)?"
              : "Turn off OTP two-step verification?"
            : isVi
              ? `Gỡ "${confirmMfaDisable?.label ?? "Passkey"}"?`
              : `Remove "${confirmMfaDisable?.label ?? "Passkey"}"?`
        }
        description={
          confirmMfaDisable?.kind === "totp"
            ? isVi
              ? "Hệ thống sẽ gỡ mã xác thực 6 số (Authenticator) khỏi tài khoản của bạn. Bạn có thể bật lại bất cứ lúc nào."
              : "This removes your 6-digit authenticator app from your account. You can re-enable it anytime."
            : isVi
              ? "Thiết bị này sẽ không còn dùng được Passkey để đăng nhập cho tới khi bạn đăng ký lại."
              : "This device will no longer sign in with Passkey until you register it again."
        }
        confirmLabel={
          confirmMfaDisable?.kind === "totp"
            ? isVi
              ? "Tắt OTP"
              : "Turn off OTP"
            : isVi
              ? "Gỡ phương thức"
              : "Remove"
        }
        cancelLabel={isVi ? "Hủy" : "Cancel"}
        destructive
        busy={busyId === "MFA_DISABLE"}
        onCancel={() => setConfirmMfaDisable(null)}
        onConfirm={() => void handleConfirmDisableMfa()}
      />
    </section>
  );
}
