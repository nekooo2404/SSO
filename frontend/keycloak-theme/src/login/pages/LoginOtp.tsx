import { useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function LoginOtp({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const [submitting, setSubmitting] = useState(false);
  const credentials: Array<{ id: string; userLabel: string }> =
    kcContext.otpLogin?.userOtpCredentials ?? [];

  return (
    <Template kcContext={kcContext} title={t.otpTitle} subtitle={t.otpSubtitle}>
      <form
        id="kc-otp-login-form"
        action={kcContext.url.loginAction}
        method="post"
        onSubmit={() => setSubmitting(true)}
        className="space-y-4"
      >
        {credentials.length > 1 && (
          <fieldset className="space-y-2">
            {credentials.map((cred, idx) => (
              <label
                key={cred.id}
                className="flex items-center gap-2 rounded-lg border border-slate-200 px-3 py-2 text-sm cursor-pointer"
              >
                <input
                  type="radio"
                  name="selectedCredentialId"
                  value={cred.id}
                  defaultChecked={
                    cred.id === kcContext.otpLogin?.selectedCredentialId || idx === 0
                  }
                />
                <span>{cred.userLabel || `Authenticator #${idx + 1}`}</span>
              </label>
            ))}
          </fieldset>
        )}

        <div>
          <label htmlFor="otp" className="block text-sm font-medium text-slate-700 mb-1">
            {t.otpLabel}
          </label>
          <input
            id="otp"
            name="otp"
            type="text"
            inputMode="numeric"
            autoComplete="one-time-code"
            autoFocus
            required
            placeholder={t.otpPlaceholder}
            className="w-full rounded-lg border border-slate-300 px-3 py-2 text-center text-lg tracking-widest font-mono focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
          />
        </div>

        <button
          id="kc-login"
          name="login"
          type="submit"
          disabled={submitting}
          className="w-full rounded-lg bg-[#0f4c81] px-4 py-2.5 text-sm font-semibold text-white hover:bg-[#0a3860] disabled:opacity-60 cursor-pointer"
        >
          {t.otpVerifyButton}
        </button>
      </form>

      {kcContext.auth?.showTryAnotherWayLink && (
        <form
          id="kc-select-try-another-way-form"
          action={kcContext.url.loginAction}
          method="post"
          className="mt-4 text-center"
        >
          <input type="hidden" name="tryAnotherWay" value="on" />
          <button
            id="try-another-way"
            type="submit"
            className="text-sm font-medium text-[#0f4c81] hover:underline bg-transparent border-0 cursor-pointer"
          >
            {t.tryAnotherWay}
          </button>
        </form>
      )}
    </Template>
  );
}
