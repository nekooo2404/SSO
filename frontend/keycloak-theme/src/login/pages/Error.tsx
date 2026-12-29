import { Template } from "../Template";
import { classifySafeErrorReason, getMessages } from "../i18n";

function isSafeRedirectUrl(raw: unknown): raw is string {
  if (typeof raw !== "string") return false;
  const trimmed = raw.trim();
  if (!trimmed) return false;
  if (trimmed.startsWith("/") && !trimmed.startsWith("//") && !trimmed.startsWith("/\\")) {
    return true;
  }
  try {
    const parsed = new URL(trimmed);
    return parsed.protocol === "https:" || parsed.protocol === "http:";
  } catch {
    return false;
  }
}

/**
 * Computes a guaranteed fresh-start sign-in URL that NEVER reuses Keycloak's stale
 * /login-actions/authenticate or /login-actions/restart URLs (which loop back to error.ftl
 * once the browser auth session or cookies expire).
 */
export function resolveFreshSignInHref(kcContext: any): string {
  const realmName = typeof kcContext?.realm?.name === "string" ? kcContext.realm.name.trim() : "";
  const isPortalRealm = realmName.length > 0 && realmName.toLowerCase() !== "master";
  const clientId =
    typeof kcContext?.client?.clientId === "string" ? kcContext.client.clientId.trim() : "";
  const clientBaseUrl = isSafeRedirectUrl(kcContext?.client?.baseUrl)
    ? kcContext.client.baseUrl.trim()
    : "";

  if (clientId === "admin-portal") {
    return isPortalRealm ? `/oauth2/authorization/${encodeURIComponent(realmName)}` : "/";
  }
  if (clientId === "tenant-broker") {
    return "/";
  }
  if (clientBaseUrl) {
    return clientBaseUrl;
  }
  return isPortalRealm ? `/oauth2/authorization/${encodeURIComponent(realmName)}` : "/";
}

export function ErrorPage({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const category = classifySafeErrorReason(kcContext.message?.summary);
  const errorBody =
    category === "account_disabled"
      ? t.errorAccountDisabledBody
      : category === "cookie_not_found"
      ? t.errorCookieNotFoundBody
      : category === "session_expired"
      ? t.errorSessionExpiredBody
      : t.errorDefaultBody;

  const backHref = resolveFreshSignInHref(kcContext);
  const pageTitle = category === "session_expired" ? t.errorExpiredTitle : t.errorTitle;
  const timestamp = new Date().toISOString();

  return (
    <Template kcContext={kcContext} title={pageTitle} hideGlobalAlert>
      <div role="alert" className="mb-5 sso-alert-error space-y-2">
        <p className="m-0 font-medium">{errorBody}</p>
        <p className="m-0 text-xs opacity-90">{t.errorSupportHint}</p>
        <p className="m-0 font-mono text-[11px] opacity-75">{timestamp}</p>
      </div>

      <div className="space-y-3">
        <a id="backToApplication" href={backHref} className="sso-btn-primary">
          {t.startNewSignIn}
        </a>

        {backHref !== "/" && (
          <a id="backToPortalHome" href="/" className="sso-btn-secondary w-full text-sm no-underline">
            {t.backToHomeLink}
          </a>
        )}
      </div>
    </Template>
  );
}
