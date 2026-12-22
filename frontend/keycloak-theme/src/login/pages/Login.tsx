import { useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function Login({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const [submitting, setSubmitting] = useState(false);

  // Proposal v2.3 H11 Step 03: never leak whether an account exists on auth error
  const hasAuthError =
    kcContext.message?.type === "error" ||
    Boolean(kcContext.messagesPerField?.existsError?.("username", "password"));

  return (
    <Template
      kcContext={kcContext}
      title={t.signInTitle}
      subtitle={t.signInSubtitle}
      hideGlobalAlert={hasAuthError}
    >
      {hasAuthError && (
        <div
          role="alert"
          className="mb-4 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
        >
          {t.genericAuthError}
        </div>
      )}

      <form
        id="kc-form-login"
        action={kcContext.url.loginAction}
        method="post"
        onSubmit={() => setSubmitting(true)}
        className="space-y-4"
      >
        {!kcContext.usernameHidden && (
          <div>
            <label htmlFor="username" className="block text-sm font-medium text-slate-700 mb-1">
              {t.usernameLabel}
            </label>
            <input
              id="username"
              name="username"
              type="text"
              defaultValue={kcContext.login?.username ?? ""}
              autoFocus
              autoComplete="username"
              required
              placeholder={t.usernamePlaceholder}
              className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
            />
          </div>
        )}

        <div>
          <div className="flex items-center justify-between mb-1">
            <label htmlFor="password" className="block text-sm font-medium text-slate-700">
              {t.passwordLabel}
            </label>
            {kcContext.realm?.resetPasswordAllowed && kcContext.url?.loginResetCredentialsUrl && (
              <a
                href={kcContext.url.loginResetCredentialsUrl}
                className="text-xs font-medium text-[#0f4c81] hover:underline"
              >
                {t.forgotPassword}
              </a>
            )}
          </div>
          <input
            id="password"
            name="password"
            type="password"
            autoComplete="current-password"
            required
            placeholder={t.passwordPlaceholder}
            className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
          />
        </div>

        <input
          type="hidden"
          id="id-hidden-input"
          name="credentialId"
          value={kcContext.auth?.selectedCredential ?? ""}
        />

        <button
          id="kc-login"
          name="login"
          type="submit"
          disabled={submitting}
          className="w-full rounded-lg bg-[#0f4c81] px-4 py-2.5 text-sm font-semibold text-white hover:bg-[#0a3860] disabled:opacity-60 cursor-pointer"
        >
          {submitting ? t.signingIn : t.signInButton}
        </button>
      </form>
    </Template>
  );
}
