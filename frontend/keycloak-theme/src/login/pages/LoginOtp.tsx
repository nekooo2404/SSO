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
          <fieldset className="space-y-2 border-0 p-0 m-0">
            {credentials.map((cred, idx) => (
              <label
                key={cred.id}
                className="flex items-center gap-2.5 rounded-lg border border-[#1e2b42] bg-[#0b101b] px-3.5 py-2.5 text-sm text-[#eef2f8] hover:border-[#2d4061] cursor-pointer transition-colors"
              >
                <input
                  type="radio"
                  name="selectedCredentialId"
                  value={cred.id}
                  defaultChecked={
                    cred.id === kcContext.otpLogin?.selectedCredentialId || idx === 0
                  }
                  className="accent-[#3b82f6]"
                />
                <span>{cred.userLabel || `Authenticator #${idx + 1}`}</span>
              </label>
            ))}
          </fieldset>
        )}

        <div>
          <label htmlFor="otp" className="block text-sm font-medium text-[#dbe4f3] mb-1.5">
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
            className="sso-input text-center text-lg tracking-[0.35em] font-mono tabular-nums"
          />
        </div>

        <button id="kc-login" name="login" type="submit" disabled={submitting} className="sso-btn-primary">
          {t.otpVerifyButton}
        </button>
      </form>

      {kcContext.auth?.showTryAnotherWayLink && (
        <form
          id="kc-select-try-another-way-form"
          action={kcContext.url.loginAction}
          method="post"
          className="mt-5 border-t border-[#1e2b42] pt-4 text-center"
        >
          <input type="hidden" name="tryAnotherWay" value="on" />
          <button
            id="try-another-way"
            type="submit"
            className="text-sm font-medium text-[#60a5fa] hover:text-[#93c5fd] hover:underline bg-transparent border-0 cursor-pointer"
          >
            {t.tryAnotherWay}
          </button>
        </form>
      )}
    </Template>
  );
}
