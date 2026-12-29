import { useCallback, useEffect, useState } from "react";
import { ApiError, apiClient } from "../api/client";
import type { UserSecurityOverviewResponse } from "../api/types";
import {
  AlertMarkIcon,
  LogoutDoorIcon,
  RefreshArrowsIcon,
  ShieldMarkIcon
} from "../components/Icons";
import { ModalDialog } from "../components/ModalDialog";
import type { Locale } from "../i18n/messages";
import { isSafeHttpUrl } from "../utils/wcag";

function formatDateSafe(value: string | null | undefined, localeTag: string): string {
  if (!value) return "—";
  const d = new Date(value);
  return Number.isNaN(d.getTime()) ? "—" : d.toLocaleString(localeTag);
}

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
  const [confirmRevokeAll, setConfirmRevokeAll] = useState(false);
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

  async function handleTestPush() {
    setBusyId("PUSH_TEST");
    setError(null);
    setNotice(null);
    try {
      const res = await apiClient.sendTestPush();
      if (res.delivered > 0) {
        setNotice(
          isVi
            ? `Đã gửi thành công thông báo đẩy thử tới ${res.delivered}/${res.attempted} thiết bị.`
            : `Delivered test push notification to ${res.delivered}/${res.attempted} device(s).`
        );
      } else if (res.attempted === 0) {
        setError(
          isVi
            ? "Thiết bị này chưa đăng ký Web Push. Hãy bấm 'Bật thông báo đẩy' trước."
            : "No Web Push device registered yet. Click 'Enable Push Alerts' first."
        );
      } else {
        setError(
          isVi
            ? `Chưa gửi được thông báo đẩy (${res.error ?? `HTTP ${res.lastHttpStatus}`}).`
            : `Push delivery did not succeed (${res.error ?? `HTTP ${res.lastHttpStatus}`}).`
        );
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  async function handleEnablePush() {
    if (typeof Notification === "undefined" || !("serviceWorker" in navigator)) {
      setError(
        isVi
          ? "Trình duyệt này chưa hỗ trợ Thông báo đẩy (trên iOS, hãy thêm ứng dụng ra Màn hình chính trước)."
          : "This browser does not support Web Push (on iOS, Add to Home Screen first)."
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
      if (pushVapidKey && "pushManager" in reg) {
        let sub = await reg.pushManager.getSubscription();
        if (!sub) {
          sub = await reg.pushManager.subscribe({
            userVisibleOnly: true,
            applicationServerKey: urlBase64ToUint8Array(pushVapidKey) as BufferSource
          });
        }
        const json = sub.toJSON();
        if (json.endpoint && json.keys?.p256dh && json.keys?.auth) {
          await apiClient.subscribePush({
            endpoint: json.endpoint,
            p256dh: json.keys.p256dh,
            auth: json.keys.auth
          });
        }
      }
      setNotice(
        isVi
          ? "Đã kích hoạt thông báo đẩy bảo mật & phê duyệt trên thiết bị này."
          : "Real-time security and approval push alerts enabled on this device."
      );
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  useEffect(() => {
    void load();
  }, [load]);

  async function handleRevokeSession(sessionId: string) {
    setBusyId(sessionId);
    setError(null);
    setNotice(null);
    try {
      await apiClient.revokeOwnSession(sessionId);
      setNotice(
        isVi
          ? "Đã đăng xuất phiên thiết bị thành công."
          : "Device session signed out successfully."
      );
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  async function handleRevokeAll() {
    setBusyId("ALL");
    setError(null);
    setNotice(null);
    try {
      await apiClient.revokeAllOwnSessions();
      setConfirmRevokeAll(false);
      setNotice(
        isVi
          ? "Đã thu hồi toàn bộ phiên đăng nhập trên mọi thiết bị. Bạn sẽ cần đăng nhập lại khi làm mới."
          : "All active sessions have been signed out across your devices."
      );
      await load();
    } catch (err) {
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
      // Trigger direct 1-click OIDC Application-Initiated Action (AIA) for native Windows Hello / macOS Touch ID Passkey or TOTP enrollment
      if (data?.realmSlug) {
        const kcAction = method === "PASSKEY" ? "webauthn-register-passwordless" : "CONFIGURE_TOTP";
        try {
          window.sessionStorage.setItem("qts_post_auth_nav", "security");
        } catch {
          // Ignore storage restrictions
        }
        window.location.assign(
          `/oauth2/authorization/${encodeURIComponent(data.realmSlug)}?kc_action=${encodeURIComponent(kcAction)}`
        );
        return;
      }

      const res = await apiClient.requestMfaSetup(method);
      if (res.emailSent) {
        setNotice(
          isVi
            ? `Đã gửi hướng dẫn thiết lập ${method === "PASSKEY" ? "Passkey (Windows Hello / Touch ID)" : "mã OTP"} vào email của bạn.`
            : `Setup link for ${method} was sent to your email.`
        );
      } else if (isSafeHttpUrl(res.redirectUrl)) {
        window.open(res.redirectUrl.trim(), "_blank", "noopener,noreferrer");
        setNotice(
          isVi
            ? "Đã mở trang thiết lập xác thực bảo mật QTS trong tab mới."
            : "Opened QTS security enrollment in a new tab."
        );
      } else if (res.redirectUrl) {
        setError(
          isVi
            ? "Đường dẫn thiết lập xác thực không hợp lệ."
            : "Invalid security enrollment redirect URL."
        );
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusyId(null);
    }
  }

  const mfaPolicyLabel = (policy?: string, realmSlug?: string) => {
    const isPlatform = realmSlug === "platform";
    switch (policy) {
      case "REQUIRED_ALL":
        return isPlatform
          ? isVi
            ? "Bắt buộc 100% quản trị nền tảng"
            : "Mandatory for all platform admins"
          : isVi
            ? "Bắt buộc 100% toàn đơn vị"
            : "Mandatory organization-wide";
      case "OPTIONAL":
        return isVi ? "Tùy chọn (Quản trị viên vẫn bắt buộc MFA)" : "Optional (Mandatory for Admins)";
      default:
        return isVi ? "Phân tầng theo rủi ro (Bắt buộc cho Quản trị)" : "Risk-based (Mandatory for Admins)";
    }
  };

  const friendlyClientName = (clientId: string): string => {
    switch (clientId) {
      case "admin-portal":
        return isVi ? "Cổng quản trị SSO" : "SSO Admin Portal";
      case "account-console":
        return isVi ? "Trang tài khoản" : "Account Console";
      case "qsystem":
      case "qsystem-web":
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
            {isVi ? "Trung tâm Bảo mật Cá nhân" : "Personal Security Center"}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">
            {isVi
              ? "Quản lý thiết bị đang đăng nhập, thiết lập Passkey (FaceID/Vân tay) và xác thực 2 lớp OTP."
              : "Manage active device sessions, enroll Passkeys (biometrics), and configure 2FA authenticator apps."}
          </p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          className="wm-btn-secondary shrink-0 px-3 text-xs sm:text-sm"
        >
          <RefreshArrowsIcon className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
          <span className="hidden sm:inline">{isVi ? "Làm mới" : "Refresh"}</span>
        </button>
      </div>

      {notice && (
        <div role="status" className="wm-alert-success px-4 py-3 text-sm">
          {notice}
        </div>
      )}
      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}

      {loading && !data ? (
        <div className="space-y-4">
          <div className="wm-skeleton h-28 w-full" />
          <div className="wm-skeleton h-40 w-full" />
        </div>
      ) : data ? (
        <div className="space-y-6">
          {/* Account Security Health Score + MFA Policy Banner */}
          <div className="wm-card p-5 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-4">
              <div className="flex items-center gap-3">
                <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-[var(--accent-soft-bg)] text-[var(--accent-primary)]">
                  <ShieldMarkIcon className="h-5 w-5" />
                </div>
                <div>
                  <div className="text-xs font-medium text-[var(--text-secondary)]">
                    {isVi ? "Điểm an toàn tài khoản" : "Account Security Score"}
                  </div>
                  <div className="flex items-baseline gap-2">
                    <span
                      data-testid="personal-security-score"
                      className="text-2xl font-semibold text-[var(--text-primary)] tabular-nums"
                    >
                      {data.securityScore}/100
                    </span>
                    <span
                      className={
                        data.securityScore >= 75 ? "wm-pill wm-pill-green" : "wm-pill wm-pill-amber"
                      }
                    >
                      {data.securityScore >= 90
                        ? isVi
                          ? "An toàn tối đa"
                          : "Maximum"
                        : data.securityScore >= 75
                          ? isVi
                            ? "An toàn tốt"
                            : "Strong"
                          : isVi
                            ? "Nên bật thêm MFA"
                            : "Needs MFA"}
                    </span>
                  </div>
                </div>
              </div>
              <div className="text-left sm:text-right">
                <div className="text-xs text-[var(--text-muted)]">
                  {data.realmSlug === "platform"
                    ? isVi
                      ? "Chính sách MFA nền tảng"
                      : "Platform MFA Policy"
                    : isVi
                      ? "Chính sách MFA đơn vị"
                      : "Enterprise MFA Policy"}
                </div>
                <div className="mt-0.5 text-xs font-medium text-[var(--text-primary)]">
                  {mfaPolicyLabel(data.mfaPolicy, data.realmSlug)}
                </div>
              </div>
            </div>

            <div
              className="h-2 w-full overflow-hidden rounded-full bg-[var(--surface-inset)]"
              role="progressbar"
              aria-valuenow={data.securityScore}
              aria-valuemin={0}
              aria-valuemax={100}
            >
              <div
                className="h-full rounded-full transition-all duration-300"
                style={{
                  width: `${data.securityScore}%`,
                  backgroundColor:
                    data.securityScore >= 75 ? "var(--sem-green-dot)" : "var(--sem-amber-dot)"
                }}
              />
            </div>

            {data.mfaRequiredForRole && !data.hasPasskey && !data.hasTotp && (
              <div role="alert" className="wm-alert-warning flex items-start gap-2.5 px-3.5 py-2.5 text-xs">
                <AlertMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
                <span>
                  {isVi
                    ? "Vai trò của bạn thuộc nhóm bắt buộc xác thực 2 lớp (MFA). Hãy bật Passkey hoặc ứng dụng OTP ngay bên dưới."
                    : "Your role requires Multi-Factor Authentication. Please enroll a Passkey or OTP authenticator below."}
                </span>
              </div>
            )}
          </div>

          {/* MFA & Passkey Cards */}
          <div className="grid gap-4 sm:grid-cols-2">
            <article className="wm-card p-5 flex flex-col justify-between gap-4">
              <div className="space-y-2">
                <div className="flex items-center justify-between gap-2">
                  <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                    {isVi ? "Passkey (Windows Hello / Touch ID)" : "Passkey (Windows Hello / Touch ID)"}
                  </h2>
                  <span className={data.hasPasskey ? "wm-pill wm-pill-green" : "wm-pill wm-pill-neutral"}>
                    {data.hasPasskey
                      ? isVi
                        ? "Đã kích hoạt"
                        : "Enabled"
                      : isVi
                        ? "Chưa bật"
                        : "Not set"}
                  </span>
                </div>
                <p className="m-0 text-xs leading-relaxed text-[var(--text-secondary)]">
                  {isVi
                    ? "Chuẩn FIDO2/Passkey cho Windows Hello (PIN/Vân tay/Khuôn mặt) và macOS Touch ID / Face ID / iCloud Keychain."
                    : "Standard FIDO2 Passkey for Windows Hello (PIN/Biometrics) and macOS Touch ID / Face ID / iCloud Keychain."}
                </p>
              </div>
              <div className="flex flex-wrap gap-2">
                <button
                  type="button"
                  data-testid="enroll-passkey-btn"
                  disabled={busyId === "PASSKEY"}
                  onClick={() => void handleEnrollMfa("PASSKEY")}
                  className={`${data.hasPasskey ? "wm-btn-secondary" : "wm-btn-primary"} min-h-[42px] flex-1 px-3.5 text-xs`}
                >
                  {data.hasPasskey
                    ? isVi
                      ? "Quản lý Passkey"
                      : "Manage Passkey"
                    : isVi
                      ? "Thiết lập Passkey"
                      : "Enroll Passkey"}
                </button>
                {isSafeHttpUrl(data.enrollPasskeyUrl) && (
                  <a
                    href={data.enrollPasskeyUrl.trim()}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="wm-btn-secondary min-h-[42px] px-3 text-xs no-underline"
                  >
                    {isVi ? "Trang tài khoản" : "Open directly"}
                  </a>
                )}
              </div>
            </article>

            <article className="wm-card p-5 flex flex-col justify-between gap-4">
              <div className="space-y-2">
                <div className="flex items-center justify-between gap-2">
                  <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                    {isVi ? "Ứng dụng xác thực (OTP / TOTP)" : "Authenticator App (OTP / TOTP)"}
                  </h2>
                  <span className={data.hasTotp ? "wm-pill wm-pill-green" : "wm-pill wm-pill-neutral"}>
                    {data.hasTotp
                      ? isVi
                        ? "Đã kích hoạt"
                        : "Enabled"
                      : isVi
                        ? "Chưa bật"
                        : "Not set"}
                  </span>
                </div>
                <p className="m-0 text-xs leading-relaxed text-[var(--text-secondary)]">
                  {isVi
                    ? "Dùng Google Authenticator, Microsoft Authenticator hoặc 1Password để tạo mã xác thực 6 số."
                    : "Use Google Authenticator, Microsoft Authenticator, or 1Password to generate 6-digit verification codes."}
                </p>
              </div>
              <div className="flex flex-wrap gap-2">
                <button
                  type="button"
                  data-testid="enroll-totp-btn"
                  disabled={busyId === "TOTP"}
                  onClick={() => void handleEnrollMfa("TOTP")}
                  className={`${data.hasTotp ? "wm-btn-secondary" : "wm-btn-primary"} min-h-[42px] flex-1 px-3.5 text-xs`}
                >
                  {data.hasTotp
                    ? isVi
                      ? "Quản lý mã OTP"
                      : "Manage OTP"
                    : isVi
                      ? "Thiết lập mã OTP"
                      : "Enroll OTP"}
                </button>
                {isSafeHttpUrl(data.enrollTotpUrl) && (
                  <a
                    href={data.enrollTotpUrl.trim()}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="wm-btn-secondary min-h-[42px] px-3 text-xs no-underline"
                  >
                    {isVi ? "Trang tài khoản" : "Open directly"}
                  </a>
                )}
              </div>
            </article>
          </div>

          {/* Web Push Notification Card */}
          <article className="wm-card p-5 flex flex-wrap items-center justify-between gap-4">
            <div className="min-w-0 space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                  {isVi ? "Thông báo đẩy Bảo mật & Phê duyệt (Web Push)" : "Security & Approval Push Alerts"}
                </h2>
                <span
                  className={
                    pushSubscribedCount > 0 ? "wm-pill wm-pill-green" : "wm-pill wm-pill-neutral"
                  }
                >
                  {pushSubscribedCount > 0
                    ? isVi
                      ? `Đang bật (${pushSubscribedCount} thiết bị)`
                      : `Active (${pushSubscribedCount} device${pushSubscribedCount === 1 ? "" : "s"})`
                    : pushPermission === "granted"
                      ? isVi
                        ? "Đã cấp quyền (0 thiết bị đăng ký)"
                        : "Permitted (0 devices registered)"
                      : isVi
                        ? "Chưa bật"
                        : "Off"}
                </span>
              </div>
              <p className="m-0 text-xs text-[var(--text-secondary)]">
                {isVi
                  ? "Nhận cảnh báo tức thì trên điện thoại/máy tính khi có yêu cầu phê duyệt 4-mắt hoặc đăng nhập mới."
                  : "Receive instant device alerts for 4-eyes approval requests and new sign-in events."}
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-2 shrink-0">
              <button
                type="button"
                data-testid="enable-web-push-btn"
                disabled={busyId === "PUSH"}
                onClick={() => void handleEnablePush()}
                className="wm-btn-secondary min-h-[42px] px-4 text-xs shrink-0"
              >
                {pushPermission === "granted"
                  ? isVi
                    ? "Đồng bộ lại thiết bị này"
                    : "Sync this device"
                  : isVi
                    ? "Bật thông báo đẩy"
                    : "Enable Push Alerts"}
              </button>
              {pushSubscribedCount > 0 && (
                <button
                  type="button"
                  data-testid="test-web-push-btn"
                  disabled={busyId === "PUSH_TEST"}
                  onClick={() => void handleTestPush()}
                  className="wm-btn-primary min-h-[42px] px-4 text-xs shrink-0"
                >
                  {isVi ? "Gửi thử thông báo" : "Send Test Push"}
                </button>
              )}
            </div>
          </article>

          {/* Active Sessions */}
          <section className="wm-card overflow-hidden">
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--border-subtle)] bg-[var(--surface-inset)] px-5 py-3.5">
              <div>
                <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                  {isVi ? "Phiên & Thiết bị đang đăng nhập" : "Active Sessions & Devices"} (
                  {data.sessions.length})
                </h2>
                <p className="m-0 mt-0.5 text-xs text-[var(--text-secondary)]">
                  {isVi
                    ? "Đăng xuất ngay thiết bị lạ nếu bạn không nhận ra phiên truy cập."
                    : "Sign out any unfamiliar session immediately to revoke access across all apps."}
                </p>
              </div>
              <button
                type="button"
                data-testid="revoke-all-sessions-btn"
                disabled={busyId !== null}
                onClick={() => setConfirmRevokeAll(true)}
                className="wm-btn-danger min-h-[40px] px-3.5 text-xs"
              >
                <LogoutDoorIcon className="h-3.5 w-3.5" />
                <span>{isVi ? "Đăng xuất mọi thiết bị" : "Sign out all devices"}</span>
              </button>
            </div>

            {data.sessions.length === 0 ? (
              <div className="px-5 py-8 text-center text-sm text-[var(--text-secondary)]">
                {data.keycloakSynced
                  ? isVi
                    ? "Chưa ghi nhận phiên bổ sung nào khác."
                    : "No additional active sessions reported."
                  : isVi
                    ? "Đang đồng bộ danh sách phiên từ máy chủ xác thực."
                    : "Synchronizing active sessions from identity server."}
              </div>
            ) : (
              <div className="divide-y divide-[var(--border-subtle)]">
                {data.sessions.map((sess) => (
                  <div
                    key={sess.id}
                    data-testid={`active-session-${sess.id}`}
                    className="flex flex-wrap items-center justify-between gap-3 px-5 py-3.5"
                  >
                    <div className="min-w-0 space-y-1">
                      <div className="flex flex-wrap items-center gap-2 text-sm font-medium text-[var(--text-primary)]">
                        <span className="font-mono text-xs">{sess.ipAddress}</span>
                        {(sess.clients ?? []).map((cl) => (
                          <span key={cl} className="wm-pill wm-pill-blue text-[11px]">
                            {friendlyClientName(cl)}
                          </span>
                        ))}
                      </div>
                      <div className="text-xs text-[var(--text-secondary)] tabular-nums">
                        {isVi ? "Hoạt động gần nhất: " : "Last active: "}
                        {formatDateSafe(sess.lastAccessAt, isVi ? "vi-VN" : "en-US")}
                      </div>
                    </div>
                    <button
                      type="button"
                      data-testid={`revoke-session-${sess.id}`}
                      disabled={busyId === sess.id}
                      onClick={() => void handleRevokeSession(sess.id)}
                      className="wm-btn-secondary min-h-[40px] px-3 text-xs text-[var(--sem-red-text)]"
                    >
                      {isVi ? "Đăng xuất phiên này" : "Revoke session"}
                    </button>
                  </div>
                ))}
              </div>
            )}
          </section>
        </div>
      ) : null}

      <ModalDialog
        open={confirmRevokeAll}
        title={isVi ? "Đăng xuất khỏi tất cả thiết bị?" : "Sign out from all devices?"}
        subtitle={
          isVi
            ? "Toàn bộ phiên SSO trên QSystem và các ứng dụng kết nối sẽ bị thu hồi ngay lập tức."
            : "All active SSO sessions across QSystem and connected apps will be terminated immediately."
        }
        testId="confirm-revoke-all-modal"
        onClose={() => setConfirmRevokeAll(false)}
      >
        <div className="flex flex-col-reverse gap-2 sm:flex-row sm:justify-end">
          <button
            type="button"
            onClick={() => setConfirmRevokeAll(false)}
            className="wm-btn-secondary min-h-[44px] px-4 text-sm"
          >
            {isVi ? "Hủy" : "Cancel"}
          </button>
          <button
            type="button"
            data-testid="confirm-revoke-all-submit"
            disabled={busyId === "ALL"}
            onClick={() => void handleRevokeAll()}
            className="wm-btn-danger min-h-[44px] px-4 text-sm"
          >
            {isVi ? "Xác nhận đăng xuất tất cả" : "Confirm sign out everywhere"}
          </button>
        </div>
      </ModalDialog>
    </section>
  );
}
