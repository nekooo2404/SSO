import { useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function LoginConfigTotp({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const [submitting, setSubmitting] = useState(false);
  const totp = kcContext.totp;

  return (
    <Template kcContext={kcContext} title={t.totpSetupTitle} subtitle={t.totpSetupSubtitle}>
      <div className="space-y-4">
        <p className="text-sm text-slate-700 font-medium">{t.totpStep1}</p>

        {totp?.totpSecretQrCode && (
          <div className="flex justify-center p-4 bg-white border border-slate-200 rounded-lg">
            <img
              id="kc-totp-secret-qr-code"
              src={`data:image/png;base64,${totp.totpSecretQrCode}`}
              alt="TOTP QR Code"
              className="w-44 h-44"
            />
          </div>
        )}

        {totp?.totpSecretEncoded && (
          <div className="rounded-lg bg-slate-50 border border-slate-200 p-3 text-xs">
            <div className="text-slate-600 mb-1">{t.totpManualKey}</div>
            <code
              id="kc-totp-secret-key"
              className="block font-mono text-sm font-semibold text-slate-900 break-all select-all"
            >
              {totp.totpSecretEncoded}
            </code>
          </div>
        )}

        <form
          id="kc-totp-settings-form"
          action={kcContext.url.loginAction}
          method="post"
          onSubmit={() => setSubmitting(true)}
          className="space-y-4 pt-2"
        >
          <p className="text-sm text-slate-700 font-medium">{t.totpStep2}</p>

          <div>
            <label htmlFor="totp" className="block text-sm font-medium text-slate-700 mb-1">
              {t.otpLabel}
            </label>
            <input
              id="totp"
              name="totp"
              type="text"
              inputMode="numeric"
              autoComplete="one-time-code"
              required
              placeholder={t.otpPlaceholder}
              className="w-full rounded-lg border border-slate-300 px-3 py-2 text-center text-lg tracking-widest font-mono focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
            />
          </div>

          <div>
            <label htmlFor="userLabel" className="block text-sm font-medium text-slate-700 mb-1">
              {t.totpDeviceNameLabel}
            </label>
            <input
              id="userLabel"
              name="userLabel"
              type="text"
              placeholder={t.totpDeviceNamePlaceholder}
              className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
            />
          </div>

          <input type="hidden" id="totpSecret" name="totpSecret" value={totp?.totpSecret ?? ""} />
          {kcContext.mode && <input type="hidden" id="mode" name="mode" value={kcContext.mode} />}
          <input type="hidden" id="logout-sessions" name="logout-sessions" value="on" />

          <button
            id="saveTOTPBtn"
            type="submit"
            disabled={submitting}
            className="w-full rounded-lg bg-[#0f4c81] px-4 py-2.5 text-sm font-semibold text-white hover:bg-[#0a3860] disabled:opacity-60 cursor-pointer"
          >
            {t.totpSubmitButton}
          </button>
        </form>
      </div>
    </Template>
  );
}
