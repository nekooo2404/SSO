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
      <div className="mb-5 rounded-lg border border-sky-500/30 bg-sky-500/10 px-4 py-3 text-xs leading-relaxed text-sky-200 space-y-1.5">
        <p className="m-0">{t.resetNeutralNotice}</p>
        <p className="m-0 text-[#9fb0c9]">{t.resetAdNotice}</p>
      </div>

      <form
        id="kc-reset-password-form"
        action={kcContext.url.loginAction}
        method="post"
        onSubmit={() => setSubmitting(true)}
        className="space-y-4"
      >
        <div>
          <label htmlFor="username" className="block text-sm font-medium text-[#dbe4f3] mb-1.5">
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
            className="sso-input"
          />
        </div>

        <button type="submit" disabled={submitting} className="sso-btn-primary">
          {t.resetSubmitButton}
        </button>

        {kcContext.url?.loginUrl && (
          <div className="pt-2 text-center">
            <a
              href={kcContext.url.loginUrl}
              className="text-sm font-medium text-[#60a5fa] hover:text-[#93c5fd] hover:underline no-underline"
            >
              {t.backToLogin}
            </a>
          </div>
        )}
      </form>
    </Template>
  );
}
