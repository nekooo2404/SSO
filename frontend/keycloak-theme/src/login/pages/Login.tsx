import { useEffect, useRef, useState } from "react";
import { Template } from "../Template";
import { classifySafeErrorReason, getMessages } from "../i18n";

function EyeIcon({ open }: { open: boolean }) {
  return open ? (
    <svg
      width="16"
      height="16"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.6"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z" />
      <circle cx="12" cy="12" r="3" />
    </svg>
  ) : (
    <svg
      width="16"
      height="16"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.6"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M9.88 9.88a3 3 0 1 0 4.24 4.24" />
      <path d="M10.73 5.08A10.43 10.43 0 0 1 12 5c6.5 0 10 7 10 7a13.16 13.16 0 0 1-1.67 2.68" />
      <path d="M6.61 6.61A13.526 13.526 0 0 0 2 12s3.5 7 10 7a9.74 9.74 0 0 0 5.39-1.61" />
      <line x1="2" x2="22" y1="2" y2="22" />
    </svg>
  );
}

export function Login({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const [submitting, setSubmitting] = useState(false);
  const [showPassword, setShowPassword] = useState(false);
  const [tabMayBeStale, setTabMayBeStale] = useState(false);
  const mountedAtRef = useRef<number>(Date.now());

  // Proactively warn if this login tab sat idle for >= 20 minutes before Keycloak's 30-minute code expires
  useEffect(() => {
    const STALE_MS = 20 * 60 * 1000;
    const checkStale = () => {
      if (Date.now() - mountedAtRef.current >= STALE_MS) {
        setTabMayBeStale(true);
      }
    };
    const onVisibility = () => {
      if (document.visibilityState === "visible") checkStale();
    };
    window.addEventListener("focus", checkStale);
    document.addEventListener("visibilitychange", onVisibility);
    return () => {
      window.removeEventListener("focus", checkStale);
      document.removeEventListener("visibilitychange", onVisibility);
    };
  }, []);

  const realmName = typeof kcContext.realm?.name === "string" ? kcContext.realm.name.trim() : "";
  const isPlatformRealm = realmName.toLowerCase() === "platform";
  const unitDisplayName =
    (typeof kcContext.realm?.displayName === "string" && kcContext.realm.displayName.trim()) ||
    realmName;

  const pageTitle = isPlatformRealm
    ? t.signInPlatformTitle
    : unitDisplayName
      ? `${t.signInIntoUnitTitle} ${unitDisplayName}`
      : t.signInTitle;
  const pageSubtitle = isPlatformRealm ? t.signInPlatformSubtitle : t.signInSubtitle;

  const messageCategory = classifySafeErrorReason(kcContext.message?.summary);
  const isSessionRefreshed =
    Boolean(kcContext.message?.summary) &&
    messageCategory === "session_expired" &&
    !kcContext.messagesPerField?.existsError?.("username", "password");

  // Proposal v2.3 H11 Step 03: never leak whether an account exists on auth error,
  // but NEVER falsely tell users their password is wrong when Keycloak only refreshed a timed-out login form.
  const hasAuthError =
    !isSessionRefreshed &&
    (kcContext.message?.type === "error" ||
      Boolean(kcContext.messagesPerField?.existsError?.("username", "password")));

  return (
    <Template
      kcContext={kcContext}
      title={pageTitle}
      subtitle={pageSubtitle}
      hideGlobalAlert={hasAuthError || isSessionRefreshed}
    >
      {tabMayBeStale && !isSessionRefreshed && (
        <div role="status" className="mb-5 sso-alert-warning flex flex-wrap items-center justify-between gap-2">
          <span>{t.sessionRefreshedNotice}</span>
          <a href="/" className="font-semibold underline">
            {t.backToUnitLoginLink}
          </a>
        </div>
      )}

      {isSessionRefreshed && (
        <div role="status" className="mb-5 sso-alert-warning">
          {t.sessionRefreshedNotice}
        </div>
      )}

      {hasAuthError && (
        <div role="alert" className="mb-5 sso-alert-error">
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
        {/* Hàng 1: Đơn vị */}
        <div>
          <div className="flex items-center justify-between gap-2 mb-1.5">
            <label
              htmlFor="kc-unit-display"
              className="block text-sm font-medium text-[var(--text-primary)]"
            >
              {t.realmLabel}
            </label>
            {kcContext.client?.clientId === "admin-portal" && (
              <a href="/" className="text-xs font-medium sso-link">
                {t.switchUnitShort}
              </a>
            )}
          </div>
          <input
            id="kc-unit-display"
            type="text"
            readOnly
            value={
              isPlatformRealm
                ? `${t.platformWorkspaceLabel} (${realmName || "platform"})`
                : unitDisplayName && realmName && unitDisplayName.toLowerCase() !== realmName.toLowerCase()
                  ? `${unitDisplayName} (${realmName})`
                  : unitDisplayName || realmName
            }
            aria-readonly="true"
            className="sso-input h-11 text-[0.9375rem] font-medium bg-[var(--surface-inset)] text-[var(--text-secondary)] cursor-default"
          />
        </div>

        {/* Hàng 2: Email hoặc tên đăng nhập */}
        {!kcContext.usernameHidden && (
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
              defaultValue={kcContext.login?.username ?? ""}
              autoFocus
              autoComplete="username webauthn"
              autoCorrect="off"
              autoCapitalize="none"
              spellCheck={false}
              enterKeyHint="next"
              required
              placeholder={isPlatformRealm ? t.platformUsernamePlaceholder : t.usernamePlaceholder}
              className="sso-input h-11 text-[0.9375rem]"
            />
          </div>
        )}

        {/* Hàng 3: Mật khẩu */}
        <div>
          <div className="flex items-center justify-between gap-2 mb-1.5">
            <label
              htmlFor="password"
              className="block text-sm font-medium text-[var(--text-primary)]"
            >
              {t.passwordLabel}
            </label>
            {kcContext.realm?.resetPasswordAllowed && kcContext.url?.loginResetCredentialsUrl && (
              <a href={kcContext.url.loginResetCredentialsUrl} className="text-xs font-medium sso-link">
                {t.forgotPassword}
              </a>
            )}
          </div>
          <div className="relative">
            <input
              id="password"
              name="password"
              type={showPassword ? "text" : "password"}
              autoComplete="current-password"
              enterKeyHint="done"
              required
              placeholder={t.passwordPlaceholder}
              className="sso-input h-11 pr-10 text-[0.9375rem]"
            />
            <button
              type="button"
              onClick={() => setShowPassword((prev) => !prev)}
              aria-label={showPassword ? t.hidePassword : t.showPassword}
              aria-pressed={showPassword}
              className="absolute inset-y-0 right-0 flex items-center px-3 text-[var(--text-secondary)] hover:text-[var(--text-primary)] bg-transparent border-0 cursor-pointer"
            >
              <EyeIcon open={showPassword} />
            </button>
          </div>
        </div>

        <input
          type="hidden"
          id="id-hidden-input"
          name="credentialId"
          value={kcContext.auth?.selectedCredential ?? ""}
        />

        <div className="pt-1">
          <button
            id="kc-login"
            name="login"
            type="submit"
            disabled={submitting}
            className="sso-btn-primary h-11 text-[0.9375rem]"
          >
            {submitting ? t.signingIn : t.signInButton}
          </button>
        </div>
      </form>

      {kcContext.auth?.showTryAnotherWayLink && (
        <form
          id="kc-select-try-another-way-form"
          action={kcContext.url.loginAction}
          method="post"
          className="mt-4"
        >
          <input type="hidden" name="tryAnotherWay" value="on" />
          <button
            id="try-another-way"
            type="submit"
            className="sso-btn-secondary h-11 w-full text-sm"
          >
            <svg
              width="15"
              height="15"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="1.6"
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden="true"
            >
              <circle cx="8" cy="14.5" r="3.5" />
              <path d="m10.7 12 8.3-8.3M16.5 6.2l2 2M14 8.7l2 2" />
            </svg>
            <span>{t.signInWithPasskeyOrOther}</span>
          </button>
          <p className="mt-1.5 mb-0 text-center text-[11px] text-[var(--text-muted)]">
            {t.passkeyHelperHint}
          </p>
        </form>
      )}

      {Array.isArray(kcContext.social?.providers) && kcContext.social.providers.length > 0 && (
        <div id="kc-social-providers" className="mt-5">
          <div className="my-4 flex items-center gap-3 text-xs text-[var(--text-muted)]">
            <div className="h-px flex-1 bg-[var(--border-subtle)]" />
            <span>{t.idpDivider}</span>
            <div className="h-px flex-1 bg-[var(--border-subtle)]" />
          </div>
          <div className="space-y-2.5">
            {kcContext.social.providers.map(
              (p: { alias: string; displayName: string; loginUrl: string }) => {
                const label =
                  p.alias === "platform-sso" ? t.platformAdminSsoLabel : p.displayName;
                // When logging into admin-portal on a tenant realm, jump directly to the platform
                // realm OIDC login so Global Admins land in the central admin portal cleanly.
                // For external tenant apps (e.g. QSystem), preserve Keycloak's broker loginUrl so
                // Global Admins can SSO seamlessly into every tenant application.
                const href =
                  p.alias === "platform-sso" && kcContext.client?.clientId === "admin-portal"
                    ? "/oauth2/authorization/platform"
                    : p.loginUrl;
                return (
                  <a
                    key={p.alias}
                    id={`social-${p.alias}`}
                    href={href}
                    className="sso-btn-secondary w-full py-2.5 text-sm"
                  >
                    <svg
                      width="15"
                      height="15"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      strokeWidth="1.6"
                      strokeLinecap="round"
                      strokeLinejoin="round"
                      aria-hidden="true"
                    >
                      <path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
                      <path d="m9 12 2 2 4-4" />
                    </svg>
                    <span>{label}</span>
                  </a>
                );
              }
            )}
          </div>
        </div>
      )}

      {kcContext.client?.clientId === "admin-portal" && (
        <div className="mt-5 pt-4 border-t border-[var(--border-subtle)] text-center">
          <a id="switchCompanyHome" href="/" className="text-xs font-medium sso-link">
            {isPlatformRealm ? t.backToUnitLoginLink : t.backToHomeLink}
          </a>
        </div>
      )}
    </Template>
  );
}
