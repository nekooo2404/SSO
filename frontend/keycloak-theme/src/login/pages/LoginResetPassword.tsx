import { useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function LoginResetPassword({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const [submitting, setSubmitting] = useState(false);

  // Proposal v2.3 H12 Step 01-03: never display raw backend SMTP or account-existence errors verbatim
  const hasBackendError = kcContext.message?.type === "error";

  return (
    <Template
      kcContext={kcContext}
      title={t.resetTitle}
      subtitle={t.resetSubtitle}
      hideGlobalAlert={hasBackendError}
    >
      <div className="mb-4 rounded-lg border border-sky-200 bg-sky-50 px-4 py-3 text-xs text-sky-900 space-y-1.5">
        <p className="m-0">{t.resetNeutralNotice}</p>
        <p className="m-0 text-slate-600">{t.resetAdNotice}</p>
      </div>

      <form
        id="kc-reset-password-form"
        action={kcContext.url.loginAction}
        method="post"
        onSubmit={() => setSubmitting(true)}
        className="space-y-4"
      >
        <div>
          <label htmlFor="username" className="block text-sm font-medium text-slate-700 mb-1">
            {t.usernameLabel}
          </label>
          <input
            id="username"
            name="username"
            type="text"
            defaultValue={kcContext.auth?.attemptedUsername ?? ""}
            autoFocus
            required
            placeholder={t.usernamePlaceholder}
            className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
          />
        </div>

        <button
          type="submit"
          disabled={submitting}
          className="w-full rounded-lg bg-[#0f4c81] px-4 py-2.5 text-sm font-semibold text-white hover:bg-[#0a3860] disabled:opacity-60 cursor-pointer"
        >
          {t.resetSubmitButton}
        </button>

        {kcContext.url?.loginUrl && (
          <div className="text-center pt-1">
            <a href={kcContext.url.loginUrl} className="text-sm text-[#0f4c81] hover:underline">
              {t.backToLogin}
            </a>
          </div>
        )}
      </form>
    </Template>
  );
}
