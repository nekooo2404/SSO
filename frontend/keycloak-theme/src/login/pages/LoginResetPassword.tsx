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
      <div className="mb-5 rounded-md border border-[#C2E2F7] bg-[#E1F3FE]/70 px-4 py-3 text-xs leading-relaxed text-[#185882] space-y-1.5">
        <p className="m-0 font-medium">{t.resetNeutralNotice}</p>
        <p className="m-0 text-[#2F3437]">{t.resetAdNotice}</p>
      </div>

      <form
        id="kc-reset-password-form"
        action={kcContext.url.loginAction}
        method="post"
        onSubmit={() => setSubmitting(true)}
        className="space-y-4"
      >
        <div>
          <label htmlFor="username" className="block text-sm font-medium text-[#111111] mb-1.5">
            {t.usernameLabel}
          </label>
          <input
            id="username"
            name="username"
            type="text"
            defaultValue={kcContext.auth?.attemptedUsername ?? ""}
            autoFocus
            autoComplete="username"
            autoCorrect="off"
            autoCapitalize="none"
            spellCheck={false}
            enterKeyHint="done"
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
              className="text-sm font-medium text-[#5F5E5B] hover:text-[#111111] underline underline-offset-2"
            >
              {t.backToLogin}
            </a>
          </div>
        )}
      </form>
    </Template>
  );
}
