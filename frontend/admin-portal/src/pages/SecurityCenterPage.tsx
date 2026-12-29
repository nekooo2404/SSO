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
      await apiClient.revokeOwnSession(sessionId);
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
      } else {
        await apiClient.revokeAllOwnSessions();
        setNotice(
          isVi
            ? "Đã đăng xuất toàn bộ phiên trên mọi thiết bị kể cả trình duyệt này."
            : "Signed out all sessions including this device."
        );
      }
      setConfirmMode(null);
      await load();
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

  const securityCriteriaText = (() => {
    if (!data) return "";
    if (data.hasPasskey && data.hasTotp) {
      return isVi
        ? "Đã bật Passkey và ứng dụng xác thực 2 lớp (OTP)."
        : "Passkey and authenticator app (OTP) are both enabled.";
    }
    if (data.hasPasskey) {
      return isVi
        ? "Đã bật Passkey. Bật thêm ứng dụng xác thực OTP làm dự phòng để tăng điểm bảo vệ."
        : "Passkey enabled. Add an OTP authenticator app as backup.";
    }
    if (data.hasTotp) {
      return isVi
        ? "Đã bật ứng dụng OTP. Bật thêm Passkey (Windows Hello / Touch ID) để đăng nhập nhanh và chống giả mạo."
        : "OTP enabled. Add a Passkey for phishing-resistant sign-in.";
    }
    return isVi
      ? "Chưa thiết lập Passkey hoặc ứng dụng xác thực 2 lớp."
      : "Neither Passkey nor OTP is enrolled yet.";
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
            {isVi ? "Bảo mật cá nhân" : "Personal Security"}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">
            {isVi
              ? "Quản lý phương thức xác thực (Passkey, OTP), thông báo bảo mật và các phiên đang đăng nhập."
              : "Manage Passkey/OTP sign-in methods, security alerts, and active device sessions."}
          </p>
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

          {/* Web Push Notifications — Explicitly Separated Browser Permission vs Device Subscription */}
          <section className="wm-card p-5 space-y-3">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div className="space-y-1.5">
                <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                  {isVi ? "Thông báo đẩy bảo mật (Web Push)" : "Security Push Notifications"}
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
                    ? `Thiết bị và phiên đang đăng nhập (${resolvedSessions.length})`
                    : `Active Devices & Sessions (${resolvedSessions.length})`}
                </h2>
                <p className="mt-0.5 mb-0 text-xs text-[var(--text-secondary)]">
                  {hasIdentifiedCurrent
                    ? isVi
                      ? "Phiên hiện tại được đối chiếu chính xác theo mã phiên đăng nhập (không suy đoán theo địa chỉ IP)."
                      : "Current session is matched by OIDC session ID."
                    : isVi
                      ? "Không xác định được mã phiên hiện tại cho phiên này — hãy kiểm tra kỹ trước khi đăng xuất."
                      : "Current session ID is unavailable for this token."}
                </p>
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
              ? "Mọi phiên trên các trình duyệt/thiết bị khác sẽ bị thu hồi ngay lập tức. Trình duyệt hiện tại của bạn vẫn giữ nguyên đăng nhập."
              : "All other sessions will be terminated immediately. Your current browser remains signed in."
            : isVi
              ? "Toàn bộ phiên đăng nhập bao gồm cả trình duyệt hiện tại sẽ bị thu hồi. Bạn sẽ cần đăng nhập lại."
              : "All sessions including this device will be signed out immediately."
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
    </section>
  );
}
