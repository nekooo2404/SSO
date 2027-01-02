import { useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function LoginUpdatePassword({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const [submitting, setSubmitting] = useState(false);
  const [showNew, setShowNew] = useState(false);
  const [showConfirm, setShowConfirm] = useState(false);

  const newPassError = kcContext.messagesPerField?.existsError?.("password")
    ? String(kcContext.messagesPerField?.get?.("password") ?? "")
    : "";
  const confirmPassError = kcContext.messagesPerField?.existsError?.("password-confirm")
    ? String(kcContext.messagesPerField?.get?.("password-confirm") ?? "")
    : "";

  return (
    <Template
      kcContext={kcContext}
      title={t.updatePasswordTitle}
      subtitle={t.updatePasswordSubtitle}
    >
      <form
        id="kc-passwd-update-form"
        action={kcContext.url.loginAction}
        method="post"
        onSubmit={() => setSubmitting(true)}
        className="space-y-4"
      >
        <div>
          <label
            htmlFor="password-new"
            className="block text-sm font-medium text-[var(--text-primary)] mb-1.5"
          >
            {t.newPasswordLabel}
          </label>
          <div className="relative">
            <input
              id="password-new"
              name="password-new"
              type={showNew ? "text" : "password"}
              autoComplete="new-password"
              enterKeyHint="next"
              aria-invalid={newPassError ? "true" : undefined}
              aria-describedby={newPassError ? "password-new-error" : undefined}
              autoFocus
              required
              className="sso-input pr-28"
            />
            <button
              type="button"
              onClick={() => setShowNew((prev) => !prev)}
              aria-label={showNew ? t.hidePassword : t.showPassword}
              aria-pressed={showNew}
              className="absolute inset-y-0 right-0 px-3 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text-primary)] bg-transparent border-0 cursor-pointer"
            >
              {showNew ? t.hidePassword : t.showPassword}
            </button>
          </div>
          {newPassError && (
            <p
              id="password-new-error"
              role="alert"
              className="mt-1.5 text-xs text-[var(--danger-text)]"
            >
              {newPassError}
            </p>
          )}
        </div>

        <div>
          <label
            htmlFor="password-confirm"
            className="block text-sm font-medium text-[var(--text-primary)] mb-1.5"
          >
            {t.confirmPasswordLabel}
          </label>
          <div className="relative">
            <input
              id="password-confirm"
              name="password-confirm"
              type={showConfirm ? "text" : "password"}
              autoComplete="new-password"
              enterKeyHint="done"
              aria-invalid={confirmPassError ? "true" : undefined}
              aria-describedby={confirmPassError ? "password-confirm-error" : undefined}
              required
              className="sso-input pr-28"
            />
            <button
              type="button"
              onClick={() => setShowConfirm((prev) => !prev)}
              aria-label={showConfirm ? t.hidePassword : t.showPassword}
              aria-pressed={showConfirm}
              className="absolute inset-y-0 right-0 px-3 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text-primary)] bg-transparent border-0 cursor-pointer"
            >
              {showConfirm ? t.hidePassword : t.showPassword}
            </button>
          </div>
          {confirmPassError && (
            <p
              id="password-confirm-error"
              role="alert"
              className="mt-1.5 text-xs text-[var(--danger-text)]"
            >
              {confirmPassError}
            </p>
          )}
        </div>

        <label className="flex items-center gap-2.5 text-sm text-[var(--text-body)] cursor-pointer pt-1">
          <input
            id="logout-sessions"
            name="logout-sessions"
            type="checkbox"
            value="on"
            defaultChecked
            className="h-4 w-4 rounded border-[var(--border-strong)]"
          />
          <span>{t.logoutOtherSessions}</span>
        </label>

        <button type="submit" disabled={submitting} className="sso-btn-primary">
          {t.updatePasswordButton}
        </button>
      </form>

      {kcContext.isAppInitiatedAction && (
        <form action={kcContext.url.loginAction} method="post" className="mt-3">
          <button
            id="cancelUpdatePasswordBtn"
            type="submit"
            name="cancel-aia"
            value="true"
            className="sso-btn-secondary w-full"
          >
            {t.cancelAction}
          </button>
        </form>
      )}
    </Template>
  );
}
