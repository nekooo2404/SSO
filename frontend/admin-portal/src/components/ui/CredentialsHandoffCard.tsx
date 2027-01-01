import { useState } from "react";
import { CheckMarkIcon } from "../Icons";
import {
  formatCredentialsHandoffMessage,
  type IssuedCredentialsInfo
} from "../../domain/onboarding";
import type { Locale } from "../../i18n/messages";

interface CredentialsHandoffCardProps {
  locale: Locale;
  credentials: IssuedCredentialsInfo;
  onDismiss: () => void;
}

export function CredentialsHandoffCard({
  locale,
  credentials,
  onDismiss
}: CredentialsHandoffCardProps) {
  const isVi = locale === "vi";
  const [copied, setCopied] = useState(false);
  const loginOrigin =
    typeof window !== "undefined" ? window.location.origin : "https://sso.qtsgroup.vn";

  function handleCopy() {
    const text = formatCredentialsHandoffMessage(credentials, locale, loginOrigin);
    void navigator.clipboard?.writeText(text);
    setCopied(true);
    window.setTimeout(() => setCopied(false), 2500);
  }

  return (
    <div
      role="status"
      data-testid="issued-temp-credentials-card"
      className="wm-card border-[var(--accent-soft-border)] bg-[var(--accent-soft-bg)] p-4 sm:p-5 space-y-3"
    >
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="space-y-0.5">
          <div className="text-sm font-semibold text-[var(--text-primary)]">
            {isVi
              ? `Thông tin đăng nhập tạm cho ${credentials.fullName}`
              : `Temporary credentials for ${credentials.fullName}`}
          </div>
          <p className="m-0 text-xs text-[var(--text-secondary)]">
            {isVi
              ? "Hiển thị một lần duy nhất. Tài khoản đã sẵn sàng đăng nhập ngay và sẽ yêu cầu đổi mật khẩu lần đầu."
              : "Shown once only. Account is active and ready for immediate first sign-in."}
          </p>
        </div>
        <button
          type="button"
          onClick={onDismiss}
          className="wm-btn-secondary h-7 px-2.5 text-xs"
        >
          {isVi ? "Đóng" : "Dismiss"}
        </button>
      </div>

      <div className="grid gap-2.5 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-card)] p-3 text-xs sm:grid-cols-2 lg:grid-cols-4">
        <div>
          <div className="text-[var(--text-muted)]">{isVi ? "Trang đăng nhập" : "Sign-in URL"}</div>
          <div className="mt-0.5 font-mono font-medium text-[var(--text-primary)] break-all">
            {loginOrigin}
          </div>
        </div>
        <div>
          <div className="text-[var(--text-muted)]">{isVi ? "Mã đơn vị" : "Unit ID"}</div>
          <div className="mt-0.5 font-mono font-semibold text-[var(--text-primary)]">
            {credentials.unitSlug}
          </div>
        </div>
        <div>
          <div className="text-[var(--text-muted)]">{isVi ? "Email đăng nhập" : "Sign-in email"}</div>
          <div className="mt-0.5 font-mono font-semibold text-[var(--text-primary)] break-all">
            {credentials.email}
          </div>
        </div>
        <div>
          <div className="text-[var(--text-muted)]">{isVi ? "Mật khẩu tạm" : "Temporary password"}</div>
          <div className="mt-0.5 font-mono font-semibold text-[var(--text-primary)] select-all">
            {credentials.tempPassword}
          </div>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <button
          type="button"
          data-testid="copy-issued-credentials-btn"
          onClick={handleCopy}
          className="wm-btn-primary h-8 px-3.5 text-xs"
        >
          {copied && <CheckMarkIcon className="h-3.5 w-3.5" />}
          <span>
            {copied
              ? isVi
                ? "Đã sao chép lời mời đăng nhập"
                : "Copied sign-in invite"
              : isVi
                ? "Sao chép lời mời gửi Zalo / Email"
                : "Copy sign-in invite"}
          </span>
        </button>
      </div>
    </div>
  );
}
