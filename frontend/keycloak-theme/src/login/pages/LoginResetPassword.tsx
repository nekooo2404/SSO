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
      <div className="mb-5 sso-alert-info text-xs leading-relaxed space-y-2">
        <p className="m-0 font-medium">{t.resetNeutralNotice}</p>
        <details className="pt-1">
          <summary className="cursor-pointer font-medium text-[var(--text-secondary)]">
            {t.resetAdSummary}
          </summary>
          <p className="mt-1.5 mb-0 text-[var(--text-body)]">{t.resetAdNotice}</p>
        </details>
      </div>

      <form
        id="kc-reset-password-form"
        action={kcContext.url.loginAction}
        method="post"
        onSubmit={() => setSubmitting(true)}
        className="space-y-4"
      >
        <div>
          <label
            htmlFor="username"
            className="block text-sm font-medium text-[var(--text-primary)] mb-1.5"
          >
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

        {(kcContext.client?.clientId === "admin-portal" || kcContext.url?.loginUrl) && (
          <div className="pt-2 text-center">
            <a
              id="backToLoginLink"
              href={kcContext.client?.clientId === "admin-portal" ? "/" : kcContext.url.loginUrl}
              className="text-sm font-medium sso-link"
            >
              {t.backToLogin}
            </a>
          </div>
        )}
      </form>
    </Template>
  );
}
