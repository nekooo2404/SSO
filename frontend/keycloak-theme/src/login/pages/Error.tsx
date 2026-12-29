import { Template } from "../Template";
import { getMessages } from "../i18n";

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

export function ErrorPage({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const realmName = typeof kcContext.realm?.name === "string" ? kcContext.realm.name.trim() : "";
  const clientId =
    typeof kcContext.client?.clientId === "string" ? kcContext.client.clientId.trim() : "";
  const clientBaseUrl = isSafeRedirectUrl(kcContext.client?.baseUrl)
    ? kcContext.client.baseUrl.trim()
    : "";

  // Never reuse kcContext.url.loginUrl on error.ftl: after session timeout it points to a stale
  // /login-actions/authenticate?... URL and loops back to the exact same error screen.
  // Always start a fresh OIDC authorization request or return to the client application's baseUrl.
  const backHref =
    clientId === "admin-portal" && realmName
      ? `/oauth2/authorization/${encodeURIComponent(realmName)}`
      : clientBaseUrl || (realmName ? `/oauth2/authorization/${encodeURIComponent(realmName)}` : "/");

  return (
    <Template kcContext={kcContext} title={t.errorTitle} hideGlobalAlert>
      <div role="alert" className="mb-5 sso-alert-error space-y-2">
        <p className="m-0 font-medium">{t.errorDefaultBody}</p>
        <p className="m-0 text-xs opacity-90">{t.errorSupportHint}</p>
      </div>

      {!kcContext.skipLink && (
        <a id="backToApplication" href={backHref} className="sso-btn-primary">
          {t.backToLogin}
        </a>
      )}
    </Template>
  );
}
