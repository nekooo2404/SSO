import { useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function LoginConfigTotp({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const [submitting, setSubmitting] = useState(false);
  const [copied, setCopied] = useState(false);
  const totp = kcContext.totp;

  async function handleCopyKey() {
    if (!totp?.totpSecretEncoded) return;
    try {
      await navigator.clipboard?.writeText(String(totp.totpSecretEncoded));
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopied(false);
    }
  }

  return (
    <Template kcContext={kcContext} title={t.totpSetupTitle} subtitle={t.totpSetupSubtitle}>
      <div className="space-y-5">
        <div className="space-y-3">
          <div className="flex items-start gap-2.5 text-sm font-medium text-[#dbe4f3]">
            <span className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded border border-[#2d4061] bg-[#0b101b] font-mono text-[11px] font-semibold text-[#60a5fa] tabular-nums">
              01
            </span>
            <span>{t.totpStep1}</span>
          </div>

          {totp?.totpSecretQrCode && (
            <div className="flex justify-center py-2">
              {/* High-contrast pure white quiet zone ensures reliable mobile camera QR scanning */}
              <div className="rounded-xl bg-white p-3.5 shadow-sm ring-1 ring-[#2d4061]">
                <img
                  id="kc-totp-secret-qr-code"
                  src={`data:image/png;base64,${totp.totpSecretQrCode}`}
                  alt="TOTP QR Code"
                  className="block h-44 w-44"
                />
              </div>
            </div>
          )}

          {totp?.totpSecretEncoded && (
            <div className="rounded-lg border border-[#1e2b42] bg-[#0b101b] p-3">
              <div className="flex items-center justify-between gap-2 mb-1.5">
                <span className="text-xs text-[#9fb0c9]">{t.totpManualKey}</span>
                <button
                  type="button"
                  onClick={() => void handleCopyKey()}
                  className="sso-btn-secondary py-1 px-2.5 text-[11px]"
                >
                  {copied ? t.copiedKey : t.copyKey}
                </button>
              </div>
              <code
                id="kc-totp-secret-key"
                className="block font-mono text-sm font-semibold tracking-wider text-[#eef2f8] break-all select-all tabular-nums"
              >
                {totp.totpSecretEncoded}
              </code>
              <span className="sr-only" aria-live="polite">
                {copied ? t.copiedKey : ""}
              </span>
            </div>
          )}
        </div>

        <form
          id="kc-totp-settings-form"
          action={kcContext.url.loginAction}
          method="post"
          onSubmit={() => setSubmitting(true)}
          className="space-y-4 border-t border-[#1e2b42] pt-5"
        >
          <div className="flex items-start gap-2.5 text-sm font-medium text-[#dbe4f3]">
            <span className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded border border-[#2d4061] bg-[#0b101b] font-mono text-[11px] font-semibold text-[#60a5fa] tabular-nums">
              02
            </span>
            <span>{t.totpStep2}</span>
          </div>

          <div>
            <label htmlFor="totp" className="block text-sm font-medium text-[#dbe4f3] mb-1.5">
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
              className="sso-input text-center text-lg tracking-[0.35em] font-mono tabular-nums"
            />
          </div>

          <div>
            <label htmlFor="userLabel" className="block text-sm font-medium text-[#dbe4f3] mb-1.5">
              {t.totpDeviceNameLabel}
            </label>
            <input
              id="userLabel"
              name="userLabel"
              type="text"
              placeholder={t.totpDeviceNamePlaceholder}
              className="sso-input"
            />
          </div>

          <input type="hidden" id="totpSecret" name="totpSecret" value={totp?.totpSecret ?? ""} />
          {kcContext.mode && <input type="hidden" id="mode" name="mode" value={kcContext.mode} />}
          <input type="hidden" id="logout-sessions" name="logout-sessions" value="on" />

          <button id="saveTOTPBtn" type="submit" disabled={submitting} className="sso-btn-primary">
            {t.totpSubmitButton}
          </button>
        </form>
      </div>
    </Template>
  );
}
