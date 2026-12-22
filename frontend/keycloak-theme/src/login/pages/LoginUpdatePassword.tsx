import { useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function LoginUpdatePassword({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const [submitting, setSubmitting] = useState(false);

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
          <label htmlFor="password-new" className="block text-sm font-medium text-slate-700 mb-1">
            {t.newPasswordLabel}
          </label>
          <input
            id="password-new"
            name="password-new"
            type="password"
            autoComplete="new-password"
            autoFocus
            required
            className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
          />
        </div>

        <div>
          <label
            htmlFor="password-confirm"
            className="block text-sm font-medium text-slate-700 mb-1"
          >
            {t.confirmPasswordLabel}
          </label>
          <input
            id="password-confirm"
            name="password-confirm"
            type="password"
            autoComplete="new-password"
            required
            className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
          />
        </div>

        <label className="flex items-center gap-2 text-sm text-slate-700 cursor-pointer">
          <input
            id="logout-sessions"
            name="logout-sessions"
            type="checkbox"
            value="on"
            defaultChecked
          />
          <span>{t.logoutOtherSessions}</span>
        </label>

        <button
          type="submit"
          disabled={submitting}
          className="w-full rounded-lg bg-[#0f4c81] px-4 py-2.5 text-sm font-semibold text-white hover:bg-[#0a3860] disabled:opacity-60 cursor-pointer"
        >
          {t.updatePasswordButton}
        </button>
      </form>
    </Template>
  );
}
