import { useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function LoginUpdatePassword({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const [submitting, setSubmitting] = useState(false);
  const [showNew, setShowNew] = useState(false);
  const [showConfirm, setShowConfirm] = useState(false);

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
          <label htmlFor="password-new" className="block text-sm font-medium text-[#dbe4f3] mb-1.5">
            {t.newPasswordLabel}
          </label>
          <div className="relative">
            <input
              id="password-new"
              name="password-new"
              type={showNew ? "text" : "password"}
              autoComplete="new-password"
              autoFocus
              required
              className="sso-input pr-16"
            />
            <button
              type="button"
              onClick={() => setShowNew((prev) => !prev)}
              aria-label={showNew ? t.hidePassword : t.showPassword}
              className="absolute inset-y-0 right-0 px-3 text-xs font-medium text-[#9fb0c9] hover:text-[#eef2f8] bg-transparent border-0 cursor-pointer"
            >
              {showNew ? t.hidePassword : t.showPassword}
            </button>
          </div>
        </div>

        <div>
          <label
            htmlFor="password-confirm"
            className="block text-sm font-medium text-[#dbe4f3] mb-1.5"
          >
            {t.confirmPasswordLabel}
          </label>
          <div className="relative">
            <input
              id="password-confirm"
              name="password-confirm"
              type={showConfirm ? "text" : "password"}
              autoComplete="new-password"
              required
              className="sso-input pr-16"
            />
            <button
              type="button"
              onClick={() => setShowConfirm((prev) => !prev)}
              aria-label={showConfirm ? t.hidePassword : t.showPassword}
              className="absolute inset-y-0 right-0 px-3 text-xs font-medium text-[#9fb0c9] hover:text-[#eef2f8] bg-transparent border-0 cursor-pointer"
            >
              {showConfirm ? t.hidePassword : t.showPassword}
            </button>
          </div>
        </div>

        <label className="flex items-center gap-2.5 text-sm text-[#dbe4f3] cursor-pointer pt-1">
          <input
            id="logout-sessions"
            name="logout-sessions"
            type="checkbox"
            value="on"
            defaultChecked
            className="h-4 w-4 rounded border-[#2d4061] bg-[#0b101b] accent-[#3b82f6]"
          />
          <span>{t.logoutOtherSessions}</span>
        </label>

        <button type="submit" disabled={submitting} className="sso-btn-primary">
          {t.updatePasswordButton}
        </button>
      </form>
    </Template>
  );
}
